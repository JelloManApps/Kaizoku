package com.jzy.tvbrowser.ui

import android.app.Dialog
import android.content.Context
import android.view.LayoutInflater
import android.view.ViewGroup
import android.view.Window
import android.view.WindowManager
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import com.jzy.tvbrowser.R
import com.jzy.tvbrowser.databinding.DialogChoicePromptBinding
import org.mozilla.geckoview.GeckoResult
import org.mozilla.geckoview.GeckoSession

/**
 * Zero-overhead GeckoView PromptDelegate enabling native TV-remote selection of HTML <select>
 * dropdowns (e.g. stream server, quality, and league pickers) plus JS alert/confirm/prompt dialogs.
 */
class WebPromptDialogController(
    private val context: Context,
    private val onDialogStateChanged: (showing: Boolean) -> Unit,
) : GeckoSession.PromptDelegate {

    private var activeDialog: Dialog? = null

    val isShowing: Boolean
        get() = activeDialog?.isShowing == true

    fun dismissActive() {
        activeDialog?.dismiss()
        activeDialog = null
    }

    override fun onChoicePrompt(
        session: GeckoSession,
        prompt: GeckoSession.PromptDelegate.ChoicePrompt,
    ): GeckoResult<GeckoSession.PromptDelegate.PromptResponse> {
        val result = GeckoResult<GeckoSession.PromptDelegate.PromptResponse>()
        var completed = false

        fun completeOnce(provider: () -> GeckoSession.PromptDelegate.PromptResponse) {
            if (!completed && !prompt.isComplete) {
                completed = true
                result.complete(provider())
            }
        }

        val binding = DialogChoicePromptBinding.inflate(LayoutInflater.from(context))
        binding.tvPromptTitle.text = (prompt.title ?: prompt.message).orEmpty()
            .trim()
            .ifEmpty { "SELECT OPTION" }
            .uppercase()

        val dlg = Dialog(context, R.style.Theme_GeckoTVBrowser_Dialog).apply {
            requestWindowFeature(Window.FEATURE_NO_TITLE)
            setContentView(binding.root)
            setOnDismissListener {
                activeDialog = null
                onDialogStateChanged(false)
                completeOnce { prompt.dismiss() }
            }
        }

        val density = context.resources.displayMetrics.density
        val padH = (14 * density).toInt()
        val padV = (10 * density).toInt()
        val marginV = (3 * density).toInt()
        var firstFocusable: TextView? = null
        var selectedView: TextView? = null

        fun appendChoices(items: Array<GeckoSession.PromptDelegate.ChoicePrompt.Choice>?, indentPx: Int) {
            if (items == null) return
            for (choice in items) {
                if (choice.separator) continue
                val subItems = choice.items
                if (subItems != null && subItems.isNotEmpty()) {
                    val header = TextView(context).apply {
                        text = choice.label.orEmpty().uppercase()
                        setTextColor(context.getColor(R.color.fx_accent_magenta))
                        textSize = 11f
                        letterSpacing = 0.14f
                        setPadding(padH + indentPx, (10 * density).toInt(), padH, (4 * density).toInt())
                    }
                    binding.promptChoicesContainer.addView(header)
                    appendChoices(subItems, indentPx + (12 * density).toInt())
                    continue
                }

                val label = choice.label.orEmpty().ifBlank { choice.id }
                val row = TextView(context).apply {
                    text = if (choice.selected) "●  $label" else label
                    setTextColor(
                        context.getColor(
                            when {
                                choice.disabled -> R.color.fx_text_muted
                                choice.selected -> R.color.fx_accent
                                else -> R.color.fx_text_primary
                            }
                        )
                    )
                    textSize = 14f
                    setBackgroundResource(R.drawable.bg_card)
                    setPadding(padH + indentPx, padV, padH, padV)
                    isClickable = !choice.disabled
                    isFocusable = !choice.disabled
                    isEnabled = !choice.disabled
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                    ).apply {
                        topMargin = marginV
                        bottomMargin = marginV
                    }
                    setOnClickListener {
                        completeOnce { prompt.confirm(choice) }
                        dlg.dismiss()
                    }
                }
                binding.promptChoicesContainer.addView(row)
                if (!choice.disabled) {
                    if (firstFocusable == null) firstFocusable = row
                    if (choice.selected) selectedView = row
                }
            }
        }

        appendChoices(prompt.choices, 0)
        binding.btnCancelChoicePrompt.setOnClickListener { dlg.dismiss() }

        dismissActive()
        activeDialog = dlg
        onDialogStateChanged(true)
        dlg.show()
        dlg.window?.let { win ->
            val dm = context.resources.displayMetrics
            win.setLayout(
                (dm.widthPixels * 0.48f).toInt().coerceAtLeast((400 * dm.density).toInt()),
                ViewGroup.LayoutParams.WRAP_CONTENT,
            )
            win.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN)
        }
        (selectedView ?: firstFocusable ?: binding.btnCancelChoicePrompt).requestFocus()
        return result
    }

    override fun onAlertPrompt(
        session: GeckoSession,
        prompt: GeckoSession.PromptDelegate.AlertPrompt,
    ): GeckoResult<GeckoSession.PromptDelegate.PromptResponse> {
        val result = GeckoResult<GeckoSession.PromptDelegate.PromptResponse>()
        var completed = false
        fun completeOnce() {
            if (!completed && !prompt.isComplete) {
                completed = true
                result.complete(prompt.dismiss())
            }
        }

        dismissActive()
        val dlg = AlertDialog.Builder(context, androidx.appcompat.R.style.Theme_AppCompat_Dialog_Alert)
            .setTitle(prompt.title?.takeIf { it.isNotBlank() } ?: "Page Notice")
            .setMessage(prompt.message.orEmpty())
            .setPositiveButton("OK") { _, _ -> completeOnce() }
            .setOnDismissListener {
                activeDialog = null
                onDialogStateChanged(false)
                completeOnce()
            }
            .create()
        activeDialog = dlg
        onDialogStateChanged(true)
        dlg.show()
        return result
    }

    override fun onButtonPrompt(
        session: GeckoSession,
        prompt: GeckoSession.PromptDelegate.ButtonPrompt,
    ): GeckoResult<GeckoSession.PromptDelegate.PromptResponse> {
        val result = GeckoResult<GeckoSession.PromptDelegate.PromptResponse>()
        var completed = false
        fun completeOnce(provider: () -> GeckoSession.PromptDelegate.PromptResponse) {
            if (!completed && !prompt.isComplete) {
                completed = true
                result.complete(provider())
            }
        }

        dismissActive()
        val dlg = AlertDialog.Builder(context, androidx.appcompat.R.style.Theme_AppCompat_Dialog_Alert)
            .setTitle(prompt.title?.takeIf { it.isNotBlank() } ?: "Confirm")
            .setMessage(prompt.message.orEmpty())
            .setPositiveButton("OK") { _, _ ->
                completeOnce { prompt.confirm(GeckoSession.PromptDelegate.ButtonPrompt.Type.POSITIVE) }
            }
            .setNegativeButton(R.string.btn_cancel) { _, _ ->
                completeOnce { prompt.confirm(GeckoSession.PromptDelegate.ButtonPrompt.Type.NEGATIVE) }
            }
            .setOnDismissListener {
                activeDialog = null
                onDialogStateChanged(false)
                completeOnce { prompt.dismiss() }
            }
            .create()
        activeDialog = dlg
        onDialogStateChanged(true)
        dlg.show()
        return result
    }

    override fun onTextPrompt(
        session: GeckoSession,
        prompt: GeckoSession.PromptDelegate.TextPrompt,
    ): GeckoResult<GeckoSession.PromptDelegate.PromptResponse> {
        val result = GeckoResult<GeckoSession.PromptDelegate.PromptResponse>()
        var completed = false
        fun completeOnce(provider: () -> GeckoSession.PromptDelegate.PromptResponse) {
            if (!completed && !prompt.isComplete) {
                completed = true
                result.complete(provider())
            }
        }

        val input = EditText(context).apply {
            setText(prompt.defaultValue.orEmpty())
            setSingleLine(true)
        }
        dismissActive()
        val dlg = AlertDialog.Builder(context, androidx.appcompat.R.style.Theme_AppCompat_Dialog_Alert)
            .setTitle(prompt.title?.takeIf { it.isNotBlank() } ?: "Input")
            .setMessage(prompt.message.orEmpty())
            .setView(input)
            .setPositiveButton("OK") { _, _ -> completeOnce { prompt.confirm(input.text?.toString().orEmpty()) } }
            .setNegativeButton(R.string.btn_cancel) { _, _ -> completeOnce { prompt.dismiss() } }
            .setOnDismissListener {
                activeDialog = null
                onDialogStateChanged(false)
                completeOnce { prompt.dismiss() }
            }
            .create()
        activeDialog = dlg
        onDialogStateChanged(true)
        dlg.show()
        return result
    }
}
