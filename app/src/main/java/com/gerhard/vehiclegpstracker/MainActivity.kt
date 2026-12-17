package com.gerhard.vehiclegpstracker

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.text.InputType
import android.util.Base64
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import java.io.ByteArrayOutputStream
import java.time.Instant
import kotlin.concurrent.thread
import kotlin.math.max

class MainActivity : Activity() {
    private lateinit var keyBox: EditText
    private lateinit var promptBox: EditText
    private lateinit var thinkingBox: CheckBox
    private lateinit var pickButton: Button
    private lateinit var ocrButton: Button
    private lateinit var layoutBox: CheckBox
    private lateinit var chatButton: Button
    private lateinit var rawButton: Button
    private lateinit var scroll: ScrollView
    private lateinit var preview: ImageView
    private lateinit var busy: ProgressBar
    private lateinit var resultTitle: TextView
    private lateinit var resultText: TextView
    private lateinit var costTitle: TextView
    private lateinit var costText: TextView

    private var photo: Bitmap? = null

    private val prefs by lazy { getSharedPreferences("settings", Context.MODE_PRIVATE) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val column = LinearLayout(this)
        column.orientation = LinearLayout.VERTICAL
        column.setPadding(dp(16), dp(16), dp(16), dp(32))

        column.add(title("API key"))
        keyBox = EditText(this)
        keyBox.hint = "sk-..."
        keyBox.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        keyBox.setText(prefs.getString("key", ""))
        column.add(keyBox)

        column.add(title("Photo"))
        pickButton = Button(this)
        pickButton.text = "Choose photo"
        pickButton.setOnClickListener { pickPhoto() }
        column.add(pickButton)
        preview = ImageView(this)
        preview.adjustViewBounds = true
        preview.maxHeight = dp(280)
        preview.contentDescription = "Chosen photo"
        preview.visibility = View.GONE
        column.add(preview)

        column.add(title("1. OCR API"))
        layoutBox = CheckBox(this)
        layoutBox.text = "Rich layout (also marks pictures)"
        column.add(layoutBox)
        ocrButton = Button(this)
        ocrButton.text = "Read with OCR"
        ocrButton.setOnClickListener { readWithOcr() }
        column.add(ocrButton)

        column.add(title("2. Chat model, to compare"))
        promptBox = EditText(this)
        promptBox.inputType = InputType.TYPE_CLASS_TEXT or
            InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
        promptBox.setText(prefs.getString("prompt", DEFAULT_PROMPT))
        column.add(promptBox)
        thinkingBox = CheckBox(this)
        thinkingBox.text = "Thinking (slower, costs more)"
        column.add(thinkingBox)

        chatButton = Button(this)
        chatButton.text = "Ask the chat model"
        chatButton.setOnClickListener { askChat() }
        column.add(chatButton)
        busy = ProgressBar(this)
        busy.visibility = View.GONE
        column.add(busy)

        costTitle = title("Cost")
        costText = body()
        resultTitle = title("Result")
        resultText = body()
        for (v in listOf(costTitle, costText, resultTitle, resultText)) {
            v.visibility = View.GONE
            column.add(v)
        }
        rawButton = Button(this)
        rawButton.visibility = View.GONE
        column.add(rawButton)

        scroll = ScrollView(this)
        scroll.addView(column)
        setContentView(scroll)
    }

    override fun onPause() {
        super.onPause()
        prefs.edit()
            .putString("key", keyBox.text.toString().trim())
            .putString("prompt", promptBox.text.toString())
            .apply()
    }

    private fun pickPhoto() {
        val intent = Intent(Intent.ACTION_GET_CONTENT)
        intent.type = "image/*"
        intent.addCategory(Intent.CATEGORY_OPENABLE)
        startActivityForResult(Intent.createChooser(intent, "Choose photo"), PICK)
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        val uri = data?.data
        if (requestCode != PICK || resultCode != RESULT_OK || uri == null) return
        setBusy(true)
        thread {
            try {
                val bitmap = load(uri)
                runOnUiThread {
                    photo = bitmap
                    preview.setImageBitmap(bitmap)
                    preview.visibility = View.VISIBLE
                    hideResult()
                    setBusy(false)
                }
            } catch (e: Exception) {
                runOnUiThread { fail("Could not open this photo.\n${e.message ?: e}") }
            }
        }
    }

    /** Reads the photo the right way up, at most 3000 px on the long side (enough for small print). */
    private fun load(uri: Uri): Bitmap =
        ImageDecoder.decodeBitmap(ImageDecoder.createSource(contentResolver, uri)) { decoder, info, _ ->
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            val longest = max(info.size.width, info.size.height)
            if (longest > MAX_SIDE) {
                val scale = MAX_SIDE.toDouble() / longest
                decoder.setTargetSize(
                    max(1, (info.size.width * scale).toInt()),
                    max(1, (info.size.height * scale).toInt()),
                )
            }
        }

    private fun readWithOcr() {
        val rich = layoutBox.isChecked
        call { key, jpeg ->
            val started = Instant.now()
            val r = DeepSeek.ocr(key, jpeg, rich)
            val cost = DeepSeek.ocrCostText(r, secondsSince(started))
            val note = if (r.cutOff) "\n\n[The text was too long and is cut off]" else ""
            Shown(DeepSeek.withoutLayout(r.raw) + note, cost, r.raw)
        }
    }

    private fun askChat() {
        val prompt = promptBox.text.toString().trim()
        if (prompt.isEmpty()) return fail("Type a question first.")
        val thinking = thinkingBox.isChecked
        call { key, jpeg ->
            val image = Base64.encodeToString(jpeg, Base64.NO_WRAP)
            val started = Instant.now()
            val r = DeepSeek.send(key, DeepSeek.requestBody(prompt, image, thinking))
            val cost = DeepSeek.costText(r, DeepSeek.cost(r, started), secondsSince(started))
            val note = if (r.finishReason == "stop") "" else "\n\n[Stopped early: ${r.finishReason}]"
            Shown(r.text + note, cost, null)
        }
    }

    private class Shown(val text: String, val cost: String, val raw: String?)

    private fun secondsSince(start: Instant): Double =
        (Instant.now().toEpochMilli() - start.toEpochMilli()) / 1000.0

    /** Checks the key and photo, runs the request in the background and shows the answer or the error. */
    private fun call(request: (key: String, jpeg: ByteArray) -> Shown) {
        val key = keyBox.text.toString().trim()
        val bitmap = photo
        if (key.isEmpty()) return fail("Type your DeepSeek API key first.")
        if (bitmap == null) return fail("Choose a photo first.")
        hideResult()
        setBusy(true)
        thread {
            try {
                val jpeg = ByteArrayOutputStream()
                bitmap.compress(Bitmap.CompressFormat.JPEG, 92, jpeg)
                val shown = request(key, jpeg.toByteArray())
                runOnUiThread { show(shown) }
            } catch (e: ApiError) {
                runOnUiThread { fail(e.message ?: "DeepSeek returned an error.") }
            } catch (e: Exception) {
                runOnUiThread { fail("The request failed.\n${e.javaClass.simpleName}: ${e.message}") }
            }
        }
    }

    private fun show(shown: Shown) {
        setBusy(false)
        costTitle.visibility = View.VISIBLE
        costText.visibility = View.VISIBLE
        costText.text = shown.cost
        resultTitle.text = "Result"
        resultTitle.visibility = View.VISIBLE
        resultText.visibility = View.VISIBLE
        val clean = shown.text.ifBlank { "(no text found)" }
        resultText.text = clean
        if (shown.raw != null) {
            var raw = false
            rawButton.text = "Show raw answer"
            rawButton.visibility = View.VISIBLE
            rawButton.setOnClickListener {
                raw = !raw
                resultText.text = if (raw) shown.raw else clean
                rawButton.text = if (raw) "Show clean text" else "Show raw answer"
            }
        }
        scroll.post { scroll.smoothScrollTo(0, costTitle.top) }
    }

    private fun fail(message: String) {
        setBusy(false)
        hideResult()
        resultTitle.text = "Error"
        resultTitle.visibility = View.VISIBLE
        resultText.visibility = View.VISIBLE
        resultText.text = message
        scroll.post { scroll.smoothScrollTo(0, resultTitle.top) }
    }

    private fun hideResult() {
        for (v in listOf(costTitle, costText, resultTitle, resultText, rawButton)) v.visibility = View.GONE
    }

    private fun setBusy(on: Boolean) {
        busy.visibility = if (on) View.VISIBLE else View.GONE
        ocrButton.isEnabled = !on
        chatButton.isEnabled = !on
        pickButton.isEnabled = !on
    }

    private fun title(text: String): TextView {
        val v = TextView(this)
        v.text = text
        v.textSize = 18f
        v.setTypeface(Typeface.DEFAULT_BOLD)
        v.setPadding(0, dp(16), 0, dp(4))
        return v
    }

    private fun body(): TextView {
        val v = TextView(this)
        v.textSize = 16f
        v.setTextIsSelectable(true)
        return v
    }

    private fun LinearLayout.add(view: View) {
        addView(
            view,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT),
        )
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private companion object {
        const val PICK = 1
        const val MAX_SIDE = 3000
        const val DEFAULT_PROMPT = "Read this photo. List all the text and numbers you can see, then say in one line what it is."
    }
}
