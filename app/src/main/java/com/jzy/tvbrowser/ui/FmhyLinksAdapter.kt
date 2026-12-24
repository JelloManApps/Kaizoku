package com.jzy.tvbrowser.ui

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.jzy.tvbrowser.R
import com.jzy.tvbrowser.browser.UrlFormatter
import com.jzy.tvbrowser.data.FmhyLink
import com.jzy.tvbrowser.databinding.ItemFmhyLinkBinding
import com.jzy.tvbrowser.databinding.ItemFmhyMirrorBinding

class FmhyLinksAdapter(
    private val isFavoriteList: Boolean,
    private val isUrlBookmarked: (String) -> Boolean,
    private val onOpenLink: (FmhyLink) -> Unit,
    private val onToggleFavorite: (FmhyLink) -> Unit,
    private val onEditFavorite: ((FmhyLink) -> Unit)? = null,
) : ListAdapter<FmhyLink, FmhyLinksAdapter.LinkViewHolder>(DiffCallback) {

    private val expandedPrimaryUrls = HashSet<String>()

    inner class LinkViewHolder(val binding: ItemFmhyLinkBinding) :
        RecyclerView.ViewHolder(binding.root) {

        fun bind(item: FmhyLink) {
            val ctx = binding.root.context
            val key = item.url.lowercase()

            binding.tvLinkTitle.text = item.name
            val host = UrlFormatter.extractDisplayHost(item.url)
            val catUpper = item.category.uppercase()
            binding.tvLinkMeta.text = if (host.isNotBlank()) "$catUpper  ·  $host" else catUpper

            val fav = isFavoriteList || item.isFavorite || isUrlBookmarked(item.url)
            binding.btnLinkStar.setImageResource(
                if (fav) R.drawable.ic_star_filled else R.drawable.ic_star_outline
            )

            binding.primaryRow.setOnClickListener { onOpenLink(item) }
            binding.primaryRow.setOnLongClickListener {
                onToggleFavorite(item)
                true
            }
            if (isFavoriteList && onEditFavorite != null) {
                binding.btnLinkEdit.visibility = View.VISIBLE
                binding.btnLinkEdit.setOnClickListener { onEditFavorite.invoke(item) }
            } else {
                binding.btnLinkEdit.visibility = View.GONE
                binding.btnLinkEdit.setOnClickListener(null)
            }
            binding.btnLinkStar.setOnClickListener { onToggleFavorite(item) }

            val mirrors = item.mirrors
            if (mirrors.isEmpty()) {
                binding.btnToggleMirrors.visibility = View.GONE
                binding.mirrorsDrawer.visibility = View.GONE
                binding.mirrorsList.removeAllViews()
                return
            }

            val expanded = expandedPrimaryUrls.contains(key)
            val count = mirrors.size
            binding.btnToggleMirrors.visibility = View.VISIBLE
            binding.tvMirrorsCount.text = if (count == 1) "1 link" else "+$count links"
            binding.tvMirrorsCount.setTextColor(
                ctx.getColor(if (expanded) R.color.fx_accent_magenta else R.color.fx_accent)
            )
            binding.ivMirrorsChevron.setImageResource(
                if (expanded) R.drawable.ic_chevron_up else R.drawable.ic_chevron_down
            )

            binding.btnToggleMirrors.setOnClickListener {
                if (expandedPrimaryUrls.contains(key)) {
                    expandedPrimaryUrls.remove(key)
                } else {
                    expandedPrimaryUrls.add(key)
                }
                val pos = bindingAdapterPosition
                if (pos != RecyclerView.NO_POSITION) {
                    notifyItemChanged(pos)
                }
            }

            if (expanded) {
                binding.mirrorsDrawer.visibility = View.VISIBLE
                binding.mirrorsList.removeAllViews()
                val inflater = LayoutInflater.from(ctx)
                for (mirror in mirrors) {
                    val rowBinding = ItemFmhyMirrorBinding.inflate(inflater, binding.mirrorsList, false)
                    val mirrorHost = UrlFormatter.extractDisplayHost(mirror.url)
                    rowBinding.tvMirrorName.text = mirror.name
                    rowBinding.tvMirrorHost.text = if (mirrorHost.isNotBlank()) "·  $mirrorHost" else ""

                    val mirrorFav = isUrlBookmarked(mirror.url)
                    rowBinding.btnMirrorStar.setImageResource(
                        if (mirrorFav) R.drawable.ic_star_filled else R.drawable.ic_star_outline
                    )

                    val bookmarkTarget = mirror.copy(name = "${item.name} (${mirror.name})")
                    rowBinding.root.setOnClickListener { onOpenLink(mirror) }
                    rowBinding.root.setOnLongClickListener {
                        onToggleFavorite(bookmarkTarget)
                        true
                    }
                    rowBinding.btnMirrorStar.setOnClickListener { onToggleFavorite(bookmarkTarget) }
                    binding.mirrorsList.addView(rowBinding.root)
                }
            } else {
                binding.mirrorsDrawer.visibility = View.GONE
                binding.mirrorsList.removeAllViews()
            }
        }
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): LinkViewHolder {
        val binding = ItemFmhyLinkBinding.inflate(
            LayoutInflater.from(parent.context),
            parent,
            false,
        )
        return LinkViewHolder(binding)
    }

    override fun onBindViewHolder(holder: LinkViewHolder, position: Int) {
        holder.bind(getItem(position))
    }

    private object DiffCallback : DiffUtil.ItemCallback<FmhyLink>() {
        override fun areItemsTheSame(oldItem: FmhyLink, newItem: FmhyLink): Boolean =
            oldItem.url.equals(newItem.url, ignoreCase = true)

        override fun areContentsTheSame(oldItem: FmhyLink, newItem: FmhyLink): Boolean =
            oldItem == newItem
    }
}
