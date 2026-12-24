package com.jzy.tvbrowser.ui

import android.app.Dialog
import android.content.Context
import android.view.Gravity
import android.view.LayoutInflater
import android.view.Window
import android.view.WindowManager
import android.widget.Toast
import com.jzy.tvbrowser.R
import com.jzy.tvbrowser.browser.BrowserEngine
import com.jzy.tvbrowser.databinding.DialogElementBlockerBinding

class ElementBlockerDialogController(
    private val context: Context,
    private val callbacks: Callbacks,
) {

    interface Callbacks {
        fun onHighlightCandidate(index: Int)
        fun onOpenLinkInNewTab(url: String)
        fun onBlockPermanently(index: Int, ublockRule: String)
        fun onHideOnce(index: Int)
        fun onCancel()
    }

    private var dialog: Dialog? = null
    private var completedAction = false

    val isShowing: Boolean
        get() = dialog?.isShowing == true

    fun show(
        candidates: List<BrowserEngine.ElementPickCandidate>,
        defaultIndex: Int,
        linkUrl: String? = null,
        linkLabel: String? = null,
    ) {
        dismiss()
        if (candidates.isEmpty()) {
            Toast.makeText(context, "No blockable element under cursor", Toast.LENGTH_SHORT).show()
            return
        }

        val binding = DialogElementBlockerBinding.inflate(LayoutInflater.from(context))
        var selectedIdx = defaultIndex.coerceIn(0, candidates.lastIndex)
        completedAction = false

        fun updateUi() {
            val c = candidates[selectedIdx]
            binding.tvPickerLevel.text = "${c.label} (${selectedIdx + 1}/${candidates.size}) • ${c.sizeLabel}"
            binding.tvPickerRule.text = c.ublockRule
            binding.btnPickerNarrow.isEnabled = selectedIdx > 0
            binding.btnPickerNarrow.alpha = if (selectedIdx > 0) 1.0f else 0.4f
            binding.btnPickerExpand.isEnabled = selectedIdx < candidates.lastIndex
            binding.btnPickerExpand.alpha = if (selectedIdx < candidates.lastIndex) 1.0f else 0.4f
            callbacks.onHighlightCandidate(selectedIdx)
        }

        val dlg = Dialog(context, R.style.Theme_GeckoTVBrowser_Dialog).apply {
            requestWindowFeature(Window.FEATURE_NO_TITLE)
            setContentView(binding.root)
            setOnDismissListener {
                dialog = null
                if (!completedAction) {
                    callbacks.onCancel()
                }
            }
        }

        if (!linkUrl.isNullOrBlank()) {
            binding.rowPickerOpenLink.visibility = android.view.View.VISIBLE
            binding.tvPickerLinkTitle.text = if (!linkLabel.isNullOrBlank()) {
                "Open \"$linkLabel\" in New Tab"
            } else {
                "Open Link in New Tab"
            }
            binding.tvPickerLinkUrl.text = linkUrl
            binding.rowPickerOpenLink.setOnClickListener {
                completedAction = true
                callbacks.onCancel()
                callbacks.onOpenLinkInNewTab(linkUrl)
                dlg.dismiss()
            }
        } else {
            binding.rowPickerOpenLink.visibility = android.view.View.GONE
        }

        binding.btnPickerNarrow.setOnClickListener {
            if (selectedIdx > 0) {
                selectedIdx--
                updateUi()
            }
        }

        binding.btnPickerExpand.setOnClickListener {
            if (selectedIdx < candidates.lastIndex) {
                selectedIdx++
                updateUi()
            }
        }

        binding.btnPickerBlockPerm.setOnClickListener {
            completedAction = true
            val chosen = candidates[selectedIdx]
            callbacks.onBlockPermanently(selectedIdx, chosen.ublockRule)
            dlg.dismiss()
        }

        binding.btnPickerHideOnce.setOnClickListener {
            completedAction = true
            callbacks.onHideOnce(selectedIdx)
            dlg.dismiss()
        }

        binding.btnPickerCancel.setOnClickListener {
            dlg.dismiss()
        }

        updateUi()
        dlg.show()
        dlg.window?.let { win ->
            val dm = context.resources.displayMetrics
            // Dock cleanly at the bottom with light dim so user can see the red highlight on the page above!
            win.setDimAmount(0.18f)
            win.setGravity(Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL)
            val lp = win.attributes
            lp.width = (dm.widthPixels * 0.80f).toInt()
            lp.height = WindowManager.LayoutParams.WRAP_CONTENT
            lp.y = (16 * dm.density).toInt()
            win.attributes = lp
        }

        if (!linkUrl.isNullOrBlank()) {
            binding.rowPickerOpenLink.requestFocus()
        } else {
            binding.btnPickerBlockPerm.requestFocus()
        }
        dialog = dlg
    }

    fun dismiss() {
        dialog?.dismiss()
        dialog = null
    }
}
