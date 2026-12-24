package com.jzy.tvbrowser.ui

import android.app.Dialog
import android.content.Context
import android.view.LayoutInflater
import android.view.View
import android.view.Window
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.LinearLayout
import android.widget.TextView
import com.jzy.tvbrowser.R
import com.jzy.tvbrowser.browser.BrowserEngine
import com.jzy.tvbrowser.browser.UrlFormatter
import com.jzy.tvbrowser.databinding.DialogExtensionsBinding
import com.jzy.tvbrowser.databinding.ItemExtensionRowBinding

class ExtensionsDialogController(
    private val context: Context,
    private val callbacks: Callbacks,
) {

    interface Callbacks {
        fun getExtensions(): List<BrowserEngine.ExtensionInfo>
        fun onOpenPopup(extId: String)
        fun onOpenOptions(extId: String)
        fun onToggleEnabled(extId: String, enabled: Boolean)
        fun onUninstall(extId: String)
        fun onInstallFromUrl(urlOrSlug: String)
        fun onBrowseAmo()
        fun onDismissed()
    }

    private var dialog: Dialog? = null
    private var binding: DialogExtensionsBinding? = null

    val isShowing: Boolean
        get() = dialog?.isShowing == true

    fun show() {
        if (isShowing) return
        val b = DialogExtensionsBinding.inflate(LayoutInflater.from(context))
        binding = b

        val dlg = Dialog(context, R.style.Theme_GeckoTVBrowser_Dialog).apply {
            requestWindowFeature(Window.FEATURE_NO_TITLE)
            setContentView(b.root)
            setOnDismissListener {
                dialog = null
                binding = null
                callbacks.onDismissed()
            }
        }

        b.btnBrowseAmo.setOnClickListener {
            dlg.dismiss()
            callbacks.onBrowseAmo()
        }

        val submitInstall = {
            val raw = b.etAddonUrl.text?.toString().orEmpty().trim()
            if (raw.isNotEmpty()) {
                callbacks.onInstallFromUrl(raw)
                b.etAddonUrl.setText("")
            }
        }
        b.btnInstallAddonUrl.setOnClickListener { submitInstall() }
        b.etAddonUrl.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_DONE) {
                submitInstall()
                true
            } else {
                false
            }
        }

        b.btnCloseExtensions.setOnClickListener { dlg.dismiss() }

        populateLists(b, dlg)

        dlg.show()
        dlg.window?.let { win ->
            val dm = context.resources.displayMetrics
            win.setLayout(
                (dm.widthPixels * 0.74f).toInt(),
                (dm.heightPixels * 0.86f).toInt(),
            )
            win.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN)
        }
        dialog = dlg
    }

    fun refresh() {
        val b = binding ?: return
        val dlg = dialog ?: return
        if (dlg.isShowing) {
            populateLists(b, dlg)
        }
    }

    fun dismiss() {
        dialog?.dismiss()
        dialog = null
        binding = null
    }

    private fun populateLists(b: DialogExtensionsBinding, dlg: Dialog) {
        val inflater = LayoutInflater.from(context)
        b.installedExtensionsList.removeAllViews()
        val installed = callbacks.getExtensions()

        if (installed.isEmpty()) {
            val empty = TextView(context).apply {
                text = "Loading uBlock Origin…"
                setTextColor(context.getColor(R.color.fx_text_secondary))
                textSize = 14f
                setPadding(8, 12, 8, 12)
            }
            b.installedExtensionsList.addView(empty)
        } else {
            for (ext in installed) {
                val row = ItemExtensionRowBinding.inflate(inflater, b.installedExtensionsList, false)
                row.tvExtName.text = ext.name
                row.tvExtVersion.text = if (ext.version.isNotBlank()) "v${ext.version}" else ""
                row.tvExtDesc.text = ext.description.ifBlank { ext.id }

                row.btnExtPopup.visibility = if (ext.enabled && ext.hasPopupAction) View.VISIBLE else View.GONE
                row.btnExtPopup.setOnClickListener {
                    dlg.dismiss()
                    callbacks.onOpenPopup(ext.id)
                }

                row.btnExtOptions.visibility = if (ext.enabled && ext.hasOptionsPage) View.VISIBLE else View.GONE
                row.btnExtOptions.setOnClickListener {
                    dlg.dismiss()
                    callbacks.onOpenOptions(ext.id)
                }

                row.btnExtToggle.text = if (ext.enabled) "● ON" else "○ OFF"
                row.btnExtToggle.setTextColor(
                    context.getColor(if (ext.enabled) R.color.fx_success else R.color.fx_danger)
                )
                row.btnExtToggle.setOnClickListener {
                    callbacks.onToggleEnabled(ext.id, !ext.enabled)
                }

                row.btnExtRemove.visibility = if (ext.isBuiltIn) View.GONE else View.VISIBLE
                row.btnExtRemove.setOnClickListener {
                    callbacks.onUninstall(ext.id)
                }

                b.installedExtensionsList.addView(row.root)
            }
        }

        b.curatedAddonsList.removeAllViews()
        val installedNames = installed.map { it.name.lowercase() }
        for (addon in UrlFormatter.CURATED_ADDONS) {
            val row = ItemExtensionRowBinding.inflate(inflater, b.curatedAddonsList, false)
            row.tvExtName.text = addon.name
            row.tvExtVersion.text = "AMO"
            row.tvExtDesc.text = addon.description
            row.btnExtPopup.visibility = View.GONE
            row.btnExtOptions.visibility = View.GONE
            row.btnExtRemove.visibility = View.GONE

            val alreadyInstalled = installedNames.any { it.contains(addon.slug.take(8)) }
            row.btnExtToggle.text = if (alreadyInstalled) "Installed" else "+ Install"
            row.btnExtToggle.setTextColor(
                context.getColor(if (alreadyInstalled) R.color.fx_text_muted else R.color.fx_accent)
            )
            row.btnExtToggle.isEnabled = !alreadyInstalled
            row.btnExtToggle.setOnClickListener {
                callbacks.onInstallFromUrl(addon.xpiUrl)
            }
            val lp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            )
            b.curatedAddonsList.addView(row.root, lp)
        }
    }
}
