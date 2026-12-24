package com.jzy.tvbrowser.ui

import android.app.Dialog
import android.content.Context
import android.view.LayoutInflater
import android.view.View
import android.view.Window
import android.view.WindowManager
import android.widget.Toast
import com.jzy.tvbrowser.R
import com.jzy.tvbrowser.data.HistoryEntry
import com.jzy.tvbrowser.databinding.DialogHistoryBinding
import com.jzy.tvbrowser.databinding.ItemHistoryEntryBinding
import java.text.DateFormat
import java.util.Date

/**
 * Rainmeter Recent History dialog showing the last 20 visited channels/pages with 1-click jump & Clear.
 */
class HistoryDialogController(
    private val context: Context,
    private val callbacks: Callbacks,
) {

    interface Callbacks {
        fun getHistoryEntries(): List<HistoryEntry>
        fun onOpenUrl(url: String)
        fun onClearHistory()
        fun onDismissed()
    }

    private var dialog: Dialog? = null

    val isShowing: Boolean
        get() = dialog?.isShowing == true

    fun show() {
        if (isShowing) return
        val binding = DialogHistoryBinding.inflate(LayoutInflater.from(context))

        val dlg = Dialog(context, R.style.Theme_GeckoTVBrowser_Dialog).apply {
            requestWindowFeature(Window.FEATURE_NO_TITLE)
            setContentView(binding.root)
            setOnDismissListener {
                dialog = null
                callbacks.onDismissed()
            }
        }

        fun renderEntries() {
            val entries = callbacks.getHistoryEntries()
            binding.historyListContainer.removeAllViews()
            if (entries.isEmpty()) {
                binding.tvHistoryEmpty.visibility = View.VISIBLE
                binding.historyScroll.visibility = View.GONE
                binding.btnClearHistory.visibility = View.GONE
                return
            }
            binding.tvHistoryEmpty.visibility = View.GONE
            binding.historyScroll.visibility = View.VISIBLE
            binding.btnClearHistory.visibility = View.VISIBLE

            val inflater = LayoutInflater.from(context)
            val timeFmt = DateFormat.getTimeInstance(DateFormat.SHORT)
            for (entry in entries) {
                val row = ItemHistoryEntryBinding.inflate(inflater, binding.historyListContainer, false)
                row.tvHistoryTitle.text = entry.title
                row.tvHistoryUrl.text = entry.url
                row.tvHistoryTime.text = if (entry.visitedAtMs > 0L) {
                    timeFmt.format(Date(entry.visitedAtMs))
                } else {
                    ""
                }
                row.root.setOnClickListener {
                    dlg.dismiss()
                    callbacks.onOpenUrl(entry.url)
                }
                binding.historyListContainer.addView(row.root)
            }
        }

        renderEntries()

        binding.btnClearHistory.setOnClickListener {
            callbacks.onClearHistory()
            renderEntries()
            Toast.makeText(context, "Recent history cleared", Toast.LENGTH_SHORT).show()
        }
        binding.btnCloseHistory.setOnClickListener { dlg.dismiss() }

        dlg.show()
        dlg.window?.let { win ->
            val dm = context.resources.displayMetrics
            win.setLayout(
                (dm.widthPixels * 0.58f).toInt().coerceAtLeast((480 * dm.density).toInt()),
                (dm.heightPixels * 0.80f).toInt(),
            )
            win.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN)
        }
        if (binding.historyListContainer.childCount > 0) {
            binding.historyListContainer.getChildAt(0).requestFocus()
        } else {
            binding.btnCloseHistory.requestFocus()
        }
        dialog = dlg
    }

    fun dismiss() {
        dialog?.dismiss()
        dialog = null
    }
}
