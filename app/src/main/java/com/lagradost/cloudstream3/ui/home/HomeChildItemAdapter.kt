package com.lagradost.cloudstream3.ui.home

import android.content.Context
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.cardview.widget.CardView
import androidx.preference.PreferenceManager
import androidx.recyclerview.widget.RecyclerView
import androidx.viewbinding.ViewBinding
import com.lagradost.cloudstream3.R
import com.lagradost.cloudstream3.SearchResponse
import com.lagradost.cloudstream3.databinding.HomeExpandGridBinding
import com.lagradost.cloudstream3.databinding.HomeRemoveGridBinding
import com.lagradost.cloudstream3.databinding.HomeRemoveGridExpandedBinding
import com.lagradost.cloudstream3.databinding.HomeResultGridBinding
import com.lagradost.cloudstream3.databinding.HomeResultGridExpandedBinding
import com.lagradost.cloudstream3.ui.BaseAdapter
import com.lagradost.cloudstream3.ui.BaseDiffCallback
import com.lagradost.cloudstream3.ui.ViewHolderState
import com.lagradost.cloudstream3.ui.newSharedPool
import com.lagradost.cloudstream3.ui.prepareViews
import com.lagradost.cloudstream3.ui.search.SEARCH_ACTION_LOAD
import com.lagradost.cloudstream3.ui.search.SearchClickCallback
import com.lagradost.cloudstream3.ui.search.SearchResultBuilder
import com.lagradost.cloudstream3.ui.settings.Globals.EMULATOR
import com.lagradost.cloudstream3.ui.settings.Globals.TV
import com.lagradost.cloudstream3.ui.settings.Globals.isLayout
import com.lagradost.cloudstream3.utils.UIHelper.isBottomLayout
import com.lagradost.cloudstream3.utils.UIHelper.toPx
import java.lang.ref.WeakReference

class HomeScrollViewHolderState(view: ViewBinding) : ViewHolderState<Boolean>(view) {
    // very shitty that we cant store the state when the view clears,
    // but this is because the focus clears before the view is removed
    // so we have to manually store it
    var wasFocused: Boolean = false
    override fun save(): Boolean = wasFocused
    override fun restore(state: Boolean) {
        if (state) {
            wasFocused = false
            // only refocus if tv
            if (isLayout(TV)) {
                itemView.requestFocus()
            }
        }
    }
}

class ResumeItemAdapter(
    nextFocusUp: Int? = null,
    nextFocusDown: Int? = null,
    clickCallback: (SearchClickCallback) -> Unit,
    private val removeCallback: (View) -> Unit,
) : HomeChildItemAdapter(
    id = "resumeAdapter".hashCode(),
    nextFocusUp = nextFocusUp,
    nextFocusDown = nextFocusDown,
    clickCallback = clickCallback
) {
    // As there is no popup on TV we instead use the footer to clear
    override val footers = if (isLayout(TV or EMULATOR)) 1 else 0

    override fun onCreateFooter(parent: ViewGroup): ViewHolderState<Boolean> {
        val expanded = parent.context.isBottomLayout()
        val inflater = LayoutInflater.from(parent.context)
        val binding = if (expanded) HomeRemoveGridExpandedBinding.inflate(
            inflater,
            parent,
            false
        ) else HomeRemoveGridBinding.inflate(inflater, parent, false)
        return HomeScrollViewHolderState(binding)
    }

    override fun onBindFooter(holder: ViewHolderState<Boolean>) {
        this.applyBinding(holder, false)
        when (val binding = holder.view) {
            is HomeRemoveGridBinding -> {
                updateLayoutParms(binding.backgroundCard, setWidth, setHeight)
            }

            is HomeRemoveGridExpandedBinding -> {
                updateLayoutParms(binding.backgroundCard, setWidth, setHeight)
            }
        }
        holder.itemView.apply {
            if (isLayout(TV)) {
                isFocusableInTouchMode = true
                isFocusable = true
            }
            nextFocusUp?.let {
                nextFocusUpId = it
            }
            nextFocusDown?.let {
                nextFocusDownId = it
            }

            setOnClickListener { v ->
                removeCallback.invoke(v ?: return@setOnClickListener)
            }
        }
    }
}

/** Remember to set `updatePosterSize` to cache the poster size,
 * otherwise the width and height is unset */
open class HomeChildItemAdapter(
    id: Int,
    var nextFocusUp: Int? = null,
    var nextFocusDown: Int? = null,
    /** Adds a "See all" tile at the end of the row on TV, see [expandRowCallback] */
    showExpandTile: Boolean = false,
    // Last, so callers can keep passing it as a trailing lambda
    var clickCallback: (SearchClickCallback) -> Unit,
) :
    BaseAdapter<SearchResponse, Boolean>(
        id, diffCallback = BaseDiffCallback(
            itemSame = { a, b ->
                a.url == b.url && a.name == b.name
            },
            contentSame = { a, b ->
                a == b
            })
    ) {
    var hasNext: Boolean = false

    /**
     * On TV the row title can not be focused, so a "See all" tile is the way to open the whole
     * category as a grid (which also loads the next pages). It is the first tile of the row,
     * because rows that keep loading pages (live channels) never reach an end tile.
     */
    var expandRowCallback: (() -> Unit)? = null

    override val headers = if (showExpandTile && isLayout(TV or EMULATOR)) 1 else 0

    override fun onCreateHeader(parent: ViewGroup): ViewHolderState<Boolean> {
        val binding = HomeExpandGridBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return HomeScrollViewHolderState(binding)
    }

    override fun onBindHeader(holder: ViewHolderState<Boolean>) {
        val binding = holder.view as? HomeExpandGridBinding ?: return
        updateLayoutParms(binding.backgroundCard, setWidth, setHeight)
        holder.itemView.apply {
            // Entering the row focuses the first poster, not this tile, see LinearListLayout
            tag = EXPAND_TILE_TAG
            isFocusableInTouchMode = isLayout(TV)
            isFocusable = true
            nextFocusLeftId = R.id.nav_rail_view
            nextFocusUp?.let { nextFocusUpId = it }
            nextFocusDown?.let { nextFocusDownId = it }
            setOnClickListener { expandRowCallback?.invoke() }
        }
    }

    var isHorizontal: Boolean = false
        set(value) {
            field = value
            updateCachedPosterSize()
        }

    private fun updateCachedPosterSize() {
        setWidth = if (!isHorizontal) {
            minPosterSize
        } else {
            maxPosterSize
        }
        setHeight = if (!isHorizontal) {
            maxPosterSize
        } else {
            minPosterSize
        }
    }

    init {
        updateCachedPosterSize()
    }

    protected var setWidth = 0
    protected var setHeight = 0

    override fun onCreateContent(parent: ViewGroup): ViewHolderState<Boolean> {
        val expanded = parent.context.isBottomLayout()
        val inflater = LayoutInflater.from(parent.context)
        val binding = if (expanded) HomeResultGridExpandedBinding.inflate(
            inflater,
            parent,
            false
        ) else HomeResultGridBinding.inflate(inflater, parent, false)
        // A shadow behind every poster, drawn again in every frame, that can not be seen from a sofa
        if (isLayout(TV)) binding.root.findViewById<CardView>(R.id.background_card)?.cardElevation = 0f
        return HomeScrollViewHolderState(binding)
    }

    companion object {
        /** Tag of the "See all" tile, so focus can skip it when entering a row */
        const val EXPAND_TILE_TAG = "home_expand_tile"

        // The vast majority of the lag comes from creating the view
        // This simply shares the views between all HomeChildItemAdapter
        val sharedPool =
            // A TV screen shows 3-4 rows of about 8 posters, and with the extra layout space of
            // LinearListLayout each row keeps a screen more. With only 20 spare views, moving
            // between rows inflated new posters on every press
            newSharedPool { setMaxRecycledViews(CONTENT, 48) }

        /** Posters of about three rows, see [prepareViews] */
        private const val SPARE_POSTERS = 36

        fun prepareRows(rows: RecyclerView, adapter: ParentItemAdapter) {
            if (!isLayout(TV) || preparedFor.get() === rows.context) return
            preparedFor = WeakReference(rows.context)
            rows.prepareViews(ParentItemAdapter.sharedPool, adapter, CONTENT, 3)
            rows.prepareViews(
                sharedPool, HomeChildItemAdapter(id = 0, clickCallback = {}), CONTENT, SPARE_POSTERS
            )
            // and their "See all" tiles
            rows.prepareViews(
                sharedPool,
                HomeChildItemAdapter(id = 0, showExpandTile = true, clickCallback = {}),
                HEADER,
                4
            )
        }

        private var preparedFor = WeakReference<Context>(null)

        var minPosterSize: Int = 0
        var maxPosterSize: Int = 0

        fun updatePosterSize(context: Context, value: Int? = null) {
            val scale = value ?: PreferenceManager.getDefaultSharedPreferences(context)
                ?.getInt(context.getString(R.string.poster_size_key), 0) ?: 0
            // Scale by +10% per step
            val mul = 1.0f + scale * 0.1f
            minPosterSize = (114.toPx.toFloat() * mul).toInt()
            maxPosterSize = (180.toPx.toFloat() * mul).toInt()
        }

        fun updateLayoutParms(layout: FrameLayout, width: Int, height: Int) {
            val params = layout.layoutParams
            if (params.height == height && params.width == width) return

            params.width = width
            params.height = height

            layout.layoutParams = params
        }
    }

    override fun onClearView(holder: ViewHolderState<Boolean>) {
        clearImage(holder.view.root.findViewById(R.id.imageView))
        // Saved by now. Left on, whatever this view shows next would take the focus later
        (holder as? HomeScrollViewHolderState)?.wasFocused = false
    }

    protected fun applyBinding(holder: ViewHolderState<Boolean>, isFirstItem: Boolean) {
        when (val binding = holder.view) {
            is HomeResultGridBinding -> {
                updateLayoutParms(binding.backgroundCard, setWidth, setHeight)
            }

            is HomeResultGridExpandedBinding -> {
                updateLayoutParms(binding.backgroundCard, setWidth, setHeight)

                if (isFirstItem) { // to fix tv
                    binding.backgroundCard.nextFocusLeftId = R.id.nav_rail_view
                }
            }
        }
    }

    override fun onBindContent(
        holder: ViewHolderState<Boolean>,
        item: SearchResponse,
        position: Int
    ) {
        applyBinding(holder, position == 0)

        SearchResultBuilder.bind(
            clickCallback = { click ->
                // ok, so here we hijack the callback to fix the focus
                when (click.action) {
                    SEARCH_ACTION_LOAD -> (holder as? HomeScrollViewHolderState)?.wasFocused = true
                }
                clickCallback(click)
            },
            item,
            position,
            holder.itemView,
            nextFocusUp,
            nextFocusDown
        )

        holder.itemView.tag = position
    }
}
