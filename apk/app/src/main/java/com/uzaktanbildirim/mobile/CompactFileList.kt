package com.uzaktanbildirim.mobile

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.CheckBox
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView

data class CompactFileItem(val path: String, val name: String, val detail: String,
                           val directory: Boolean, val icon: Drawable?)

/** ListView recycles rows; filenames always get the remaining full width, never button columns. */
class CompactFileList(private val context: Context, private val open: (String) -> Unit,
    private val select: (String) -> Unit, private val actions: (String) -> Unit) : BaseAdapter() {
    private var items = emptyList<CompactFileItem>()
    private var selected = emptySet<String>()
    fun submit(items: List<CompactFileItem>, selected: Set<String>) {
        this.items = items; this.selected = selected.toSet(); notifyDataSetChanged()
    }
    override fun getCount() = items.size
    override fun getItem(position: Int) = items[position]
    override fun getItemId(position: Int) = items[position].path.hashCode().toLong()
    private fun dp(n: Int) = (context.resources.displayMetrics.density * n).toInt()
    private data class Holder(val check: CheckBox, val icon: ImageView, val title: TextView,
                              val subtitle: TextView, val menu: TextView)
    override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
        val row = convertView as? LinearLayout ?: LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(68); setPadding(dp(4), dp(8), dp(2), dp(8))
            val check = CheckBox(context).also { addView(it, LinearLayout.LayoutParams(dp(44), dp(48))) }
            val icon = ImageView(context).also { addView(it, LinearLayout.LayoutParams(dp(28), dp(28)).apply { marginEnd = dp(12) }) }
            val words = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
            val title = TextView(context).apply {
                textSize = 14f; maxLines = 2; ellipsize = TextUtils.TruncateAt.END
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            }
            val subtitle = TextView(context).apply { textSize = 11f; maxLines = 1; ellipsize = TextUtils.TruncateAt.END; alpha = .65f }
            words.addView(title); words.addView(subtitle)
            addView(words, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            val menu = TextView(context).apply { text = "⋮"; textSize = 24f; gravity = Gravity.CENTER }
            addView(menu, LinearLayout.LayoutParams(dp(44), dp(48)))
            tag = Holder(check, icon, title, subtitle, menu)
        }
        val item = items[position]; val h = row.tag as Holder
        h.title.text = item.name; h.subtitle.text = item.detail; h.icon.setImageDrawable(item.icon)
        h.check.setOnCheckedChangeListener(null); h.check.isChecked = item.path in selected
        h.check.contentDescription = "${item.name} sec"
        h.check.setOnCheckedChangeListener { _, _ -> select(item.path) }
        h.menu.contentDescription = "${item.name} islemleri"; h.menu.setOnClickListener { actions(item.path) }
        row.setBackgroundColor(if (item.path in selected) 0x203D8FA8 else Color.TRANSPARENT)
        row.setOnClickListener { open(item.path) }
        row.setOnLongClickListener { select(item.path); true }
        return row
    }
}
