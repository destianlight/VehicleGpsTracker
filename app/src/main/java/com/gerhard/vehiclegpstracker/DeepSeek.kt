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

class ApiError(message: String) : Exception(message)

object DeepSeek {
    const val MODEL = "deepseek-flash" // the DeepSeek model that reads images
    private const val ENDPOINT = "https://api.deepseek.com/chat/completions"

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
    fun send(apiKey: String, body: String): Answer {
        val bytes = body.toByteArray(Charsets.UTF_8)
        val http = URL(ENDPOINT).openConnection() as HttpURLConnection
        try {
            http.requestMethod = "POST"
            http.connectTimeout = 20_000
            http.readTimeout = 300_000
            http.doOutput = true
            http.setFixedLengthStreamingMode(bytes.size)
            http.setRequestProperty("Content-Type", "application/json")
            http.setRequestProperty("Authorization", "Bearer $apiKey")
            http.outputStream.use { it.write(bytes) }
            val code = http.responseCode
            val stream = if (code in 200..299) http.inputStream else http.errorStream
            val answer = stream?.use { it.readBytes().toString(Charsets.UTF_8) } ?: ""
            if (code !in 200..299) throw ApiError(errorText(code, answer))
            return parse(answer)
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
        append("Model: ${r.model}")
    }
}
