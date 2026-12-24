package com.jzy.tvbrowser.ui

import android.app.Dialog
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.view.LayoutInflater
import android.view.ViewGroup
import android.view.Window
import android.view.WindowManager
import android.widget.Toast
import com.jzy.tvbrowser.R
import com.jzy.tvbrowser.databinding.DialogPhoneSendBinding
import com.jzy.tvbrowser.send.PhoneSendServer
import com.jzy.tvbrowser.send.QrCodeMatrix

/**
 * Displays a scannable Rainmeter QR code for sending URLs from any phone on the same Wi-Fi network.
 * Starts PhoneSendServer ONLY while open and shuts it down completely upon dismiss.
 */
class PhoneSendDialogController(
    private val context: Context,
    private val onUrlReceived: (String) -> Unit,
    private val onBackupExportRequested: () -> String,
    private val onBackupImportReceived: (String) -> Pair<Boolean, String>,
    private val onDismissed: () -> Unit,
) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private var dialog: Dialog? = null
    private var server: PhoneSendServer? = null

    val isShowing: Boolean
        get() = dialog?.isShowing == true

    fun show() {
        if (isShowing) return
        val binding = DialogPhoneSendBinding.inflate(LayoutInflater.from(context))

        val srv = PhoneSendServer(
            onUrlReceived = { receivedRawUrl ->
                mainHandler.post {
                    dismiss()
                    onUrlReceived(receivedRawUrl)
                }
            },
            onBackupExportRequested = onBackupExportRequested,
            onBackupImportReceived = { rawJson ->
                val result = onBackupImportReceived(rawJson)
                mainHandler.post {
                    Toast.makeText(
                        context,
                        if (result.first) "✓ ${result.second}" else "Restore failed: ${result.second}",
                        Toast.LENGTH_LONG,
                    ).show()
                }
                result
            },
        )
        val listeningUrl = srv.start()
        if (listeningUrl.isNullOrBlank()) {
            srv.stop()
            Toast.makeText(
                context,
                "Connect TV to Wi-Fi or Ethernet to use Send from Phone",
                Toast.LENGTH_LONG,
            ).show()
            return
        }
        server = srv

        runCatching {
            val qrBmp = QrCodeMatrix.renderBitmap(listeningUrl, pixelSize = 360)
            binding.ivQrCode.setImageBitmap(qrBmp)
        }
        binding.tvPhoneSendUrl.text = listeningUrl
        binding.tvPhoneSendStatus.text = context.getString(R.string.phone_send_listening)

        val dlg = Dialog(context, R.style.Theme_GeckoTVBrowser_Dialog).apply {
            requestWindowFeature(Window.FEATURE_NO_TITLE)
            setContentView(binding.root)
            setOnDismissListener {
                stopServer()
                dialog = null
                onDismissed()
            }
        }

        binding.btnClosePhoneSend.setOnClickListener { dlg.dismiss() }

        dlg.show()
        dlg.window?.let { win ->
            val dm = context.resources.displayMetrics
            win.setLayout(
                (dm.widthPixels * 0.44f).toInt().coerceAtLeast((360 * dm.density).toInt()),
                ViewGroup.LayoutParams.WRAP_CONTENT,
            )
            win.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN)
        }
        binding.btnClosePhoneSend.requestFocus()
        dialog = dlg
    }

    fun dismiss() {
        stopServer()
        dialog?.dismiss()
        dialog = null
    }

    private fun stopServer() {
        server?.stop()
        server = null
    }
}
