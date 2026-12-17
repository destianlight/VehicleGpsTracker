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
    private lateinit var sendButton: Button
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

        column.add(title("Question"))
        promptBox = EditText(this)
        promptBox.inputType = InputType.TYPE_CLASS_TEXT or
            InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
        promptBox.setText(prefs.getString("prompt", DEFAULT_PROMPT))
        column.add(promptBox)
        thinkingBox = CheckBox(this)
        thinkingBox.text = "Thinking (slower, costs more)"
        column.add(thinkingBox)

        sendButton = Button(this)
        sendButton.text = "Send"
        sendButton.setOnClickListener { send() }
        column.add(sendButton)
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

        val scroll = ScrollView(this)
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

    /** Reads the photo the right way up, at most 2000 px on the long side (DeepSeek shrinks larger ones anyway). */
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

    private fun send() {
        val key = keyBox.text.toString().trim()
        val prompt = promptBox.text.toString().trim()
        val bitmap = photo
        if (key.isEmpty()) return fail("Type your DeepSeek API key first.")
        if (bitmap == null) return fail("Choose a photo first.")
        if (prompt.isEmpty()) return fail("Type a question first.")
        val thinking = thinkingBox.isChecked

        hideResult()
        setBusy(true)
        thread {
            try {
                val jpeg = ByteArrayOutputStream()
                bitmap.compress(Bitmap.CompressFormat.JPEG, 90, jpeg)
                val image = Base64.encodeToString(jpeg.toByteArray(), Base64.NO_WRAP)
                val started = Instant.now()
                val result = DeepSeek.send(key, DeepSeek.requestBody(prompt, image, thinking))
                val seconds = (Instant.now().toEpochMilli() - started.toEpochMilli()) / 1000.0
                val cost = DeepSeek.costText(result, DeepSeek.cost(result, started), seconds)
                runOnUiThread { show(result, cost) }
            } catch (e: ApiError) {
                runOnUiThread { fail(e.message ?: "DeepSeek returned an error.") }
            } catch (e: Exception) {
                runOnUiThread { fail("The request failed.\n${e.javaClass.simpleName}: ${e.message}") }
            }
        }
    }

    private fun show(result: Answer, cost: String) {
        setBusy(false)
        costTitle.visibility = View.VISIBLE
        costText.visibility = View.VISIBLE
        costText.text = cost
        resultTitle.text = "Result"
        resultTitle.visibility = View.VISIBLE
        resultText.visibility = View.VISIBLE
        val answer = result.text.ifBlank { "(empty answer)" }
        resultText.text =
            if (result.finishReason == "stop") answer else "$answer\n\n[Stopped early: ${result.finishReason}]"
    }

    private fun fail(message: String) {
        setBusy(false)
        hideResult()
        resultTitle.text = "Error"
        resultTitle.visibility = View.VISIBLE
        resultText.visibility = View.VISIBLE
        resultText.text = message
    }

    private fun hideResult() {
        for (v in listOf(costTitle, costText, resultTitle, resultText)) v.visibility = View.GONE
    }

    private fun setBusy(on: Boolean) {
        busy.visibility = if (on) View.VISIBLE else View.GONE
        sendButton.isEnabled = !on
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
        const val MAX_SIDE = 2000
        const val DEFAULT_PROMPT = "Read this photo. List all the text and numbers you can see, then say in one line what it is."
    }
}
