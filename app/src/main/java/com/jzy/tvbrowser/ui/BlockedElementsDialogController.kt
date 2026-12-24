package com.jzy.tvbrowser.ui

import android.app.Dialog
import android.content.Context
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowManager
import android.widget.Toast
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.jzy.tvbrowser.R
import com.jzy.tvbrowser.data.UBlockUserFilterParser
import com.jzy.tvbrowser.databinding.DialogBlockedElementsBinding
import com.jzy.tvbrowser.databinding.ItemBlockedRuleBinding

/**
 * Per-site & global manager for uBlock Origin's native "My filters", allowing 1-click ✕ removal
 * of accidentally blocked elements without opening uBlock's raw text editor on a TV remote.
 */
class BlockedElementsDialogController(
    private val context: Context,
    private val callbacks: Callbacks,
) {

    interface Callbacks {
        fun onLoadFilters(onLoaded: (ok: Boolean, rawContent: String) -> Unit)
        fun onRemoveFilter(
            rawRuleLine: String,
            docUrl: String?,
            onDone: (ok: Boolean, updatedContent: String, error: String) -> Unit,
        )
        fun onOpenUBlockEditor()
        fun onDismissed()
    }

    private var dialog: Dialog? = null
    private var activeUrl: String? = null
    private var activeHost: String = ""
    private var showThisSiteOnly: Boolean = true
    private var allRules: List<UBlockUserFilterParser.UserFilterRule> = emptyList()
    private var busyRuleLine: String? = null

    val isShowing: Boolean
        get() = dialog?.isShowing == true

    fun show(currentUrl: String?) {
        if (isShowing) return
        activeUrl = currentUrl?.takeIf { it.startsWith("http") }
        activeHost = UBlockUserFilterParser.normalizeHost(activeUrl)
        showThisSiteOnly = activeHost.isNotEmpty()
        allRules = emptyList()
        busyRuleLine = null

        val binding = DialogBlockedElementsBinding.inflate(LayoutInflater.from(context))
        val adapter = RulesAdapter(
            isBusy = { rule -> busyRuleLine == rule.rawLine },
            onRemoveClick = { rule -> handleRemoveRule(rule, binding) },
        )

        binding.rvBlockedRules.layoutManager = LinearLayoutManager(context)
        binding.rvBlockedRules.adapter = adapter
        binding.rvBlockedRules.itemAnimator = null

        binding.tvBlockedSiteSubtitle.text = if (activeHost.isNotEmpty()) {
            "Synced with uBlock My filters  ·  $activeHost"
        } else {
            "Synced with uBlock My filters  ·  All Sites"
        }

        val dlg = Dialog(context, R.style.Theme_GeckoTVBrowser_Dialog).apply {
            requestWindowFeature(Window.FEATURE_NO_TITLE)
            setContentView(binding.root)
            setOnDismissListener {
                dialog = null
                callbacks.onDismissed()
            }
        }

        binding.chipBlockedThisSite.visibility = if (activeHost.isNotEmpty()) View.VISIBLE else View.GONE
        binding.chipBlockedThisSite.setOnClickListener {
            if (!showThisSiteOnly) {
                showThisSiteOnly = true
                renderList(binding, adapter)
            }
        }
        binding.chipBlockedAllSites.setOnClickListener {
            if (showThisSiteOnly) {
                showThisSiteOnly = false
                renderList(binding, adapter)
            }
        }
        binding.btnOpenUblockEditor.setOnClickListener {
            dlg.dismiss()
            callbacks.onOpenUBlockEditor()
        }
        binding.btnCloseBlockedDialog.setOnClickListener { dlg.dismiss() }

        updateChipStyles(binding, thisSiteCount = 0, allCount = 0)
        binding.tvBlockedEmpty.visibility = View.VISIBLE
        binding.tvBlockedEmpty.text = context.getString(R.string.blocked_elements_loading)
        binding.rvBlockedRules.visibility = View.GONE

        dlg.show()
        dlg.window?.let { win ->
            val dm = context.resources.displayMetrics
            win.setLayout(
                (dm.widthPixels * 0.64f).toInt().coerceAtLeast((520 * dm.density).toInt()),
                (dm.heightPixels * 0.80f).toInt(),
            )
            win.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN)
        }
        binding.btnCloseBlockedDialog.requestFocus()
        dialog = dlg

        callbacks.onLoadFilters { ok, rawContent ->
            if (dialog !== dlg || !dlg.isShowing) return@onLoadFilters
            if (!ok) {
                binding.tvBlockedEmpty.visibility = View.VISIBLE
                binding.tvBlockedEmpty.text = context.getString(R.string.blocked_elements_load_failed)
                binding.rvBlockedRules.visibility = View.GONE
                return@onLoadFilters
            }
            allRules = UBlockUserFilterParser.parse(rawContent)
            renderList(binding, adapter)
            if (binding.rvBlockedRules.visibility == View.VISIBLE) {
                binding.rvBlockedRules.post {
                    binding.rvBlockedRules.getChildAt(0)
                        ?.findViewById<View>(R.id.btnRemoveRule)
                        ?.requestFocus()
                }
            }
        }
    }

    fun dismiss() {
        dialog?.dismiss()
        dialog = null
    }

    private fun handleRemoveRule(
        rule: UBlockUserFilterParser.UserFilterRule,
        binding: DialogBlockedElementsBinding,
    ) {
        if (busyRuleLine != null) return
        busyRuleLine = rule.rawLine
        val adapter = binding.rvBlockedRules.adapter as? RulesAdapter ?: return
        adapter.notifyDataSetChanged()

        callbacks.onRemoveFilter(rule.rawLine, activeUrl) { ok, updatedContent, error ->
            busyRuleLine = null
            val dlg = dialog
            if (dlg == null || !dlg.isShowing) return@onRemoveFilter
            if (ok) {
                allRules = UBlockUserFilterParser.parse(updatedContent)
                renderList(binding, adapter)
                Toast.makeText(
                    context,
                    "✓ Unblocked — removed from uBlock My filters",
                    Toast.LENGTH_SHORT,
                ).show()
            } else {
                adapter.notifyDataSetChanged()
                Toast.makeText(
                    context,
                    "Could not remove rule ($error)",
                    Toast.LENGTH_SHORT,
                ).show()
            }
        }
    }

    private fun renderList(binding: DialogBlockedElementsBinding, adapter: RulesAdapter) {
        val siteRules = if (activeHost.isNotEmpty()) {
            UBlockUserFilterParser.filterForSite(allRules, activeHost)
        } else {
            emptyList()
        }
        val visibleRules = if (showThisSiteOnly && activeHost.isNotEmpty()) siteRules else allRules

        updateChipStyles(binding, thisSiteCount = siteRules.size, allCount = allRules.size)
        adapter.submitList(visibleRules)

        if (visibleRules.isEmpty()) {
            binding.rvBlockedRules.visibility = View.GONE
            binding.tvBlockedEmpty.visibility = View.VISIBLE
            binding.tvBlockedEmpty.text = if (showThisSiteOnly && activeHost.isNotEmpty()) {
                if (allRules.isNotEmpty()) {
                    "No blocked elements for $activeHost.\nSwitch to ALL SITES (${allRules.size}) to view rules for other websites."
                } else {
                    context.getString(R.string.blocked_elements_empty_site)
                }
            } else {
                context.getString(R.string.blocked_elements_empty_all)
            }
        } else {
            binding.tvBlockedEmpty.visibility = View.GONE
            binding.rvBlockedRules.visibility = View.VISIBLE
        }
    }

    private fun updateChipStyles(
        binding: DialogBlockedElementsBinding,
        thisSiteCount: Int,
        allCount: Int,
    ) {
        val activeColor = context.getColor(R.color.fx_text_primary)
        val inactiveColor = context.getColor(R.color.fx_text_secondary)

        binding.chipBlockedThisSite.text = "THIS SITE ($thisSiteCount)"
        binding.chipBlockedAllSites.text = "ALL SITES ($allCount)"

        val siteActive = showThisSiteOnly && activeHost.isNotEmpty()
        binding.chipBlockedThisSite.setBackgroundResource(
            if (siteActive) R.drawable.bg_chip_active else R.drawable.bg_chip_inactive
        )
        binding.chipBlockedThisSite.setTextColor(if (siteActive) activeColor else inactiveColor)

        binding.chipBlockedAllSites.setBackgroundResource(
            if (!siteActive) R.drawable.bg_chip_active else R.drawable.bg_chip_inactive
        )
        binding.chipBlockedAllSites.setTextColor(if (!siteActive) activeColor else inactiveColor)
    }

    private class RulesAdapter(
        private val isBusy: (UBlockUserFilterParser.UserFilterRule) -> Boolean,
        private val onRemoveClick: (UBlockUserFilterParser.UserFilterRule) -> Unit,
    ) : RecyclerView.Adapter<RulesAdapter.Holder>() {

        private var items: List<UBlockUserFilterParser.UserFilterRule> = emptyList()

        fun submitList(newItems: List<UBlockUserFilterParser.UserFilterRule>) {
            items = newItems
            notifyDataSetChanged()
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
            val b = ItemBlockedRuleBinding.inflate(LayoutInflater.from(parent.context), parent, false)
            return Holder(b)
        }

        override fun getItemCount(): Int = items.size

        override fun onBindViewHolder(holder: Holder, position: Int) {
            val rule = items[position]
            val busy = isBusy(rule)
            holder.binding.root.alpha = if (busy) 0.45f else 1.0f
            holder.binding.tvRuleTarget.text = rule.displayTarget
            holder.binding.tvRuleMeta.text = "${rule.domainSummary}  ·  ${rule.kindLabel}"
            holder.binding.btnRemoveRule.isEnabled = !busy
            holder.binding.btnRemoveRule.setOnClickListener { onRemoveClick(rule) }
        }

        class Holder(val binding: ItemBlockedRuleBinding) : RecyclerView.ViewHolder(binding.root)
    }
}
