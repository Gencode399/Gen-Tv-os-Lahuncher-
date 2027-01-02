package tv.gen.os.phone

import android.content.Context
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import tv.gen.os.core.Motion

/**
 * The phone's vertical page body. A factory item is built only when RecyclerView needs it, so a
 * large library or a long season does not become a screen full of detached views and bitmaps.
 *
 * Existing views are kept for forms and other stateful controls. They are detached while recycled
 * and attached again when their row comes back, which preserves text and selection.
 */
class PhoneBody(ctx: Context) {
    private class Item(val view: View?, val factory: (() -> View)?)

    private class Holder(val root: FrameLayout) : RecyclerView.ViewHolder(root)

    private val items = ArrayList<Item>()
    private val list = RecyclerView(ctx).apply {
        layoutManager = LinearLayoutManager(ctx)
        setHasFixedSize(false)
        itemAnimator = null
        isVerticalScrollBarEnabled = false
        overScrollMode = View.OVER_SCROLL_NEVER
        clipToPadding = false
        adapter = object : RecyclerView.Adapter<Holder>() {
            override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
                // A holder root is WRAP_CONTENT by default, and then every row that asks for the
                // full width is measured AT_MOST and shrinks to its content — buttons and cards
                // hugging their labels was exactly that. Rows own the full width; a row that
                // wants less (the hero's Play) still asks for wrap itself.
                val root = FrameLayout(parent.context).apply {
                    layoutParams = RecyclerView.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                }
                return Holder(root)
            }

            override fun onBindViewHolder(holder: Holder, position: Int) {
                holder.root.removeAllViews()
                val item = items.getOrNull(position) ?: return
                val view = item.view ?: item.factory?.invoke() ?: return
                (view.parent as? ViewGroup)?.removeView(view)
                holder.root.addView(view, frameParams(view))
            }

            override fun onViewRecycled(holder: Holder) {
                holder.root.removeAllViews()
                super.onViewRecycled(holder)
            }

            override fun getItemCount() = items.size
        }
    }

    private val frameMonitor: (Float) -> Unit = {}
    private val scrollListener = object : RecyclerView.OnScrollListener() {
        override fun onScrollStateChanged(recyclerView: RecyclerView, newState: Int) {
            if (newState == RecyclerView.SCROLL_STATE_IDLE) Motion.stop(frameMonitor)
            else Motion.loop(frameMonitor)
        }
    }

    init {
        list.addOnScrollListener(scrollListener)
    }

    val view: RecyclerView get() = list

    fun dispose() {
        list.removeOnScrollListener(scrollListener)
        Motion.stop(frameMonitor)
    }

    /** Add a stateful view; its value survives RecyclerView recycling. */
    fun addView(view: View, params: ViewGroup.LayoutParams? = null): View {
        if (params != null) view.layoutParams = params
        items += Item(view, null)
        list.adapter?.notifyItemInserted(items.size - 1)
        return view
    }

    /** Add a view lazily. The factory runs on the main thread only for a visible row. */
    fun add(factory: () -> View) {
        items += Item(null, factory)
        list.adapter?.notifyItemInserted(items.size - 1)
    }

    fun removeAllViews() {
        items.clear()
        // A page switch can clear and refill in the same frame; a full invalidation keeps the
        // adapter's old and new ranges consistent for RecyclerView.
        list.adapter?.notifyDataSetChanged()
    }

    fun post(action: () -> Unit) = list.post(action)

    private fun frameParams(view: View): FrameLayout.LayoutParams {
        val old = view.layoutParams
        val out = FrameLayout.LayoutParams(
            old?.width ?: ViewGroup.LayoutParams.MATCH_PARENT,
            old?.height ?: ViewGroup.LayoutParams.WRAP_CONTENT,
        )
        if (old is ViewGroup.MarginLayoutParams) {
            out.setMargins(old.leftMargin, old.topMargin, old.rightMargin, old.bottomMargin)
        }
        return out
    }
}
