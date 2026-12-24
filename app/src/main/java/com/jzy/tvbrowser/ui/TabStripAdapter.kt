package com.jzy.tvbrowser.ui

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.jzy.tvbrowser.R
import com.jzy.tvbrowser.browser.BrowserEngine
import com.jzy.tvbrowser.databinding.ItemTabBinding

class TabStripAdapter(
    private val onSelectTab: (Int) -> Unit,
    private val onCloseTab: (Int) -> Unit,
) : RecyclerView.Adapter<TabStripAdapter.TabViewHolder>() {

    private var items: List<BrowserEngine.TabInfo> = emptyList()

    fun submitList(newTabs: List<BrowserEngine.TabInfo>) {
        if (items == newTabs) return
        items = newTabs
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): TabViewHolder {
        val binding = ItemTabBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return TabViewHolder(binding)
    }

    override fun onBindViewHolder(holder: TabViewHolder, position: Int) {
        holder.bind(items[position])
    }

    override fun getItemCount(): Int = items.size

    inner class TabViewHolder(
        private val binding: ItemTabBinding,
    ) : RecyclerView.ViewHolder(binding.root) {

        fun bind(tab: BrowserEngine.TabInfo) {
            binding.tvTabTitle.text = if (tab.isSleeping) "☾ ${tab.title}" else tab.title
            binding.ivTabAudio.visibility = if (tab.isPlayingAudio) View.VISIBLE else View.GONE

            binding.tabRoot.setBackgroundResource(
                if (tab.isActive) R.drawable.bg_tab_active else R.drawable.bg_tab_inactive
            )
            binding.tabRoot.alpha = when {
                tab.isActive -> 1.0f
                tab.isSleeping -> 0.58f
                else -> 0.90f
            }
            binding.tvTabTitle.setTextColor(
                binding.root.context.getColor(
                    if (tab.isActive) R.color.fx_text_primary else R.color.fx_text_secondary
                )
            )
            binding.btnTabClose.alpha = if (tab.isActive) 0.9f else 0.5f

            binding.tabRoot.setOnClickListener { onSelectTab(tab.id) }
            binding.btnTabClose.setOnClickListener { onCloseTab(tab.id) }
        }
    }
}
