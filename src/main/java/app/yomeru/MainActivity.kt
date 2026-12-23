package app.yomeru

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
import android.widget.Button
import android.widget.ProgressBar
import android.widget.TextView
import kotlin.concurrent.thread

class MainActivity : Activity() {
    private val status by lazy { findViewById<TextView>(R.id.status) }
    private val progress by lazy { findViewById<ProgressBar>(R.id.progress) }
    private val openButton by lazy { findViewById<Button>(R.id.open) }
    private val pickButton by lazy { findViewById<Button>(R.id.pick) }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        setContentView(R.layout.main)
        pickButton.setOnClickListener {
            startActivityForResult(
                Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("application/pdf"),
                0,
            )
        }
        // "Open with" puts the file in data, "Share" in clipData.
        if (state == null) convert(intent.data ?: intent.clipData?.getItemAt(0)?.uri)
    }

    override fun onActivityResult(request: Int, result: Int, data: Intent?) = convert(data?.data)

    // shortcut: a plain thread, so Android may stop a long book once you leave the app, use a foreground service if it does
    private fun convert(pdf: Uri?) {
        if (pdf?.scheme != "content") return
        pickButton.isEnabled = false
        openButton.visibility = View.GONE
        progress.progress = 0
        progress.visibility = View.VISIBLE
        status.setText(R.string.converting)
        window.addFlags(FLAG_KEEP_SCREEN_ON)
        thread {
            val result = runCatching {
                convertToEpub(pdf) { done, total ->
                    runOnUiThread {
                        progress.max = total
                        progress.progress = done
                    }
                }
            }
            runOnUiThread {
                window.clearFlags(FLAG_KEEP_SCREEN_ON)
                pickButton.isEnabled = true
                progress.visibility = View.GONE
                result.onSuccess { book ->
                    status.setText(R.string.done)
                    openButton.visibility = View.VISIBLE
                    openButton.setOnClickListener { open(book) }
                    // Android stops an app in the background from opening another one.
                    if (hasWindowFocus()) open(book)
                }.onFailure { status.text = getString(R.string.failed, it.message ?: it.toString()) }
            }
        }
    }

    private fun open(book: Uri) = try {
        startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(book, EPUB).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
    } catch (_: ActivityNotFoundException) {
        status.setText(R.string.no_reader)
    }
}
