package com.gerhard.vehiclegpstracker

import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.time.DayOfWeek
import java.time.Instant
import java.time.ZoneOffset
import java.util.Locale

/** US dollars per 1M tokens for deepseek-flash, from api-docs.deepseek.com/quick_start/pricing (16 Dec 2026). */
data class Price(val cached: Double, val input: Double, val output: Double)

val OFF_PEAK = Price(cached = 0.003, input = 0.15, output = 0.60)
val PEAK = Price(cached = 0.006, input = 0.30, output = 1.20)

data class Answer(
    val text: String,
    val finishReason: String,
    val model: String,
    val promptTokens: Long,
    val cachedTokens: Long,
    val outputTokens: Long,
    val reasoningTokens: Long,
)

data class Cost(val input: Double, val output: Double, val peak: Boolean) {
    val total get() = input + output
}

/** One answer of the OCR API. Page text keeps DeepSeek's layout tokens. */
data class OcrAnswer(val raw: String, val pages: Int, val cutOff: Boolean, val inputTokens: Long, val outputTokens: Long)

class ApiError(message: String) : Exception(message)

object DeepSeek {
    const val MODEL = "deepseek-flash" // the DeepSeek model that reads images
    private const val ENDPOINT = "https://api.deepseek.com/chat/completions"
    private const val OCR_ENDPOINT = "https://api.deepseek.com/v1/tools/ocr"

    /** US dollars per recognised page ($0.225 per 1,000, no peak price), from the same pricing page. */
    const val OCR_PER_PAGE = 0.225 / 1000

    /** Reads a photo with the OCR API (not a chat model: no question). Blocking. */
    fun ocr(apiKey: String, jpeg: ByteArray, richLayout: Boolean): OcrAnswer {
        val boundary = "----DeepSeekPhotoTest" + System.nanoTime()
        val purpose = if (richLayout) "rich_layout_recognition" else "text_recognition"
        val head = "--$boundary\r\nContent-Disposition: form-data; name=\"purpose\"\r\n\r\n$purpose\r\n" +
            "--$boundary\r\nContent-Disposition: form-data; name=\"file\"; filename=\"photo.jpg\"\r\n" +
            "Content-Type: image/jpeg\r\n\r\n"
        val bytes = head.toByteArray(Charsets.UTF_8) + jpeg + "\r\n--$boundary--\r\n".toByteArray(Charsets.UTF_8)
        return parseOcr(post(OCR_ENDPOINT, apiKey, "multipart/form-data; boundary=$boundary", bytes))
    }

    fun parseOcr(body: String): OcrAnswer {
        val root = JSONObject(body.trim())
        // A failed recognition also comes back as HTTP 200, with an error object.
        root.optJSONObject("error")?.let { throw ApiError("OCR failed: " + it.optString("message")) }
        val pages = root.getJSONArray("pages")
        val texts = (0 until pages.length()).map { pages.getJSONObject(it) }
        val usage = root.optJSONObject("usage")
        return OcrAnswer(
            raw = texts.joinToString("\n\n") { it.optString("text") },
            pages = root.getLong("page_count").toInt(),
            cutOff = texts.any { it.optString("finish_reason") == "length" },
            inputTokens = usage?.optLong("input_tokens") ?: 0L,
            outputTokens = usage?.optLong("output_tokens") ?: 0L,
        )
    }

    private val BOX = Regex("<[|｜]box[|｜]>.*?<[|｜]/box[|｜]>", RegexOption.DOT_MATCHES_ALL)
    private val REF = Regex("<[|｜]/?ref[|｜]>")

    /** Removes the coordinates and the token marks; everything else stays. */
    fun withoutLayout(raw: String): String = raw.replace(BOX, "").replace(REF, "").trim()

    fun ocrCostText(r: OcrAnswer, seconds: Double): String = buildString {
        val total = r.pages * OCR_PER_PAGE
        append("Total: ${usd(total)}\n")
        append(String.format(Locale.US, "1,000 photos like this: about $%.3f\n\n", total * 1000))
        append("Pages: ${r.pages} (OCR is priced per page, same price all day)\n")
        append("Tokens, not billed: ${r.inputTokens} in, ${r.outputTokens} out\n")
        append(String.format(Locale.US, "Time: %.1f s\n", seconds))
        append("API: OCR (/v1/tools/ocr)")
    }

    /** Peak: Mon-Fri 01:00-04:00 and 06:00-10:00 UTC. Chinese public holidays are off-peak but not known here. */
    fun isPeak(at: Instant): Boolean {
        val t = at.atOffset(ZoneOffset.UTC)
        if (t.dayOfWeek == DayOfWeek.SATURDAY || t.dayOfWeek == DayOfWeek.SUNDAY) return false
        return t.hour in 1..3 || t.hour in 6..9
    }

    fun cost(r: Answer, at: Instant): Cost {
        val peak = isPeak(at)
        val p = if (peak) PEAK else OFF_PEAK
        val fresh = r.promptTokens - r.cachedTokens
        return Cost(
            input = (fresh * p.input + r.cachedTokens * p.cached) / 1_000_000,
            output = r.outputTokens * p.output / 1_000_000,
            peak = peak,
        )
    }

    fun requestBody(prompt: String, jpegBase64: String, thinking: Boolean): String {
        val image = JSONObject()
            .put("type", "image_url")
            .put("image_url", JSONObject().put("url", "data:image/jpeg;base64,$jpegBase64"))
        val text = JSONObject().put("type", "text").put("text", prompt)
        val message = JSONObject().put("role", "user").put("content", JSONArray().put(image).put(text))
        return JSONObject()
            .put("model", MODEL)
            .put("messages", JSONArray().put(message))
            .put("thinking", JSONObject().put("type", if (thinking) "enabled" else "disabled"))
            .put("stream", false)
            .toString()
    }

    fun parse(body: String): Answer {
        val root = JSONObject(body.trim())
        val choice = root.getJSONArray("choices").getJSONObject(0)
        val message = choice.getJSONObject("message")
        val usage = root.getJSONObject("usage")
        val details = usage.optJSONObject("prompt_tokens_details")
        val cached = when {
            usage.has("prompt_cache_hit_tokens") -> usage.optLong("prompt_cache_hit_tokens")
            details != null && details.has("prompt_cache_hit_tokens") -> details.optLong("prompt_cache_hit_tokens")
            details != null -> details.optLong("cached_tokens")
            else -> 0L
        }
        return Answer(
            text = if (message.isNull("content")) "" else message.getString("content"),
            finishReason = choice.optString("finish_reason"),
            model = root.optString("model"),
            promptTokens = usage.getLong("prompt_tokens"),
            cachedTokens = cached,
            outputTokens = usage.getLong("completion_tokens"),
            reasoningTokens = usage.optJSONObject("completion_tokens_details")?.optLong("reasoning_tokens") ?: 0L,
        )
    }

    fun errorText(code: Int, body: String): String {
        val hint = when (code) {
            401 -> "The API key was refused."
            402 -> "No balance left on the DeepSeek account."
            429 -> "Too many requests. Wait a moment and try again."
            else -> "DeepSeek returned an error."
        }
        val detail = try {
            JSONObject(body).getJSONObject("error").getString("message")
        } catch (e: Exception) {
            body.take(300)
        }
        return "$hint (HTTP $code)\n$detail".trim()
    }

    /** Blocking: call from a background thread. */
    fun send(apiKey: String, body: String): Answer =
        parse(post(ENDPOINT, apiKey, "application/json", body.toByteArray(Charsets.UTF_8)))

    private fun post(url: String, apiKey: String, contentType: String, bytes: ByteArray): String {
        val http = URL(url).openConnection() as HttpURLConnection
        try {
            http.requestMethod = "POST"
            http.connectTimeout = 20_000
            http.readTimeout = 300_000
            http.doOutput = true
            http.setFixedLengthStreamingMode(bytes.size)
            http.setRequestProperty("Content-Type", contentType)
            http.setRequestProperty("Authorization", "Bearer $apiKey")
            http.outputStream.use { it.write(bytes) }
            val code = http.responseCode
            val stream = if (code in 200..299) http.inputStream else http.errorStream
            val answer = stream?.use { it.readBytes().toString(Charsets.UTF_8) } ?: ""
            if (code !in 200..299) throw ApiError(errorText(code, answer))
            return answer
        } finally {
            http.disconnect()
        }
    }

    fun usd(v: Double): String = String.format(Locale.US, "$%.6f", v)

    fun costText(r: Answer, c: Cost, seconds: Double): String = buildString {
        append("Total: ${usd(c.total)}\n")
        append(String.format(Locale.US, "1,000 photos like this: about $%.2f\n\n", c.total * 1000))
        append("Input: ${r.promptTokens} tokens (${r.cachedTokens} cached) = ${usd(c.input)}\n")
        append("Output: ${r.outputTokens} tokens")
        if (r.reasoningTokens > 0) append(" (${r.reasoningTokens} thinking)")
        append(" = ${usd(c.output)}\n")
        append(if (c.peak) "Rate: peak (double price)\n" else "Rate: off-peak\n")
        append(String.format(Locale.US, "Time: %.1f s\n", seconds))
        append("API: chat (${r.model})")
    }
}
