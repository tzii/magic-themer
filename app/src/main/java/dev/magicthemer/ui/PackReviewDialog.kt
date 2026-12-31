package dev.magicthemer.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Typeface
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatDialog
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.recyclerview.widget.ConcatAdapter
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.button.MaterialButton
import com.google.android.material.color.MaterialColors
import com.google.android.material.materialswitch.MaterialSwitch
import dev.magicthemer.ApplicationTarget
import dev.magicthemer.PackReview
import dev.magicthemer.R
import dev.magicthemer.theme.PackUpdate.Change
import dev.magicthemer.theme.PackUpdate.Row
import dev.magicthemer.theme.ThemeEditor
import com.google.android.material.R.attr as Attr

internal enum class ReviewAction { CANCEL, COPY, SAVE, TOGGLE }

/** Only visible pairs are decoded. The retained review owns both read-only ZIPs across recreation. */
internal class PackReviewDialog(
    private val context: Context,
    private val review: PackReview,
    apps: List<ApplicationTarget>,
    private val warning: String,
    private val conflict: Boolean,
    decode: (ByteArray, Int) -> Bitmap?,
    private val onAction: (ReviewAction) -> Unit,
) {
    private val labels = apps.associate { it.packageName to it.label }
    private val dialog = AppCompatDialog(context, R.style.Theme_MagicThemer_Picker)
    private val loader = ThumbnailLoader { key, size ->
        val document = if (key.startsWith("old:")) review.before else review.after
        ThemeEditor.readIcon(document, key.substringAfter(':'))?.let { decode(it, size) }
    }

    private fun dp(value: Int) = (value * context.resources.displayMetrics.density + 0.5f).toInt()
    private fun color(attr: Int) = MaterialColors.getColor(context, attr, Color.GRAY)
    private fun label(size: Float, bold: Boolean = false, attr: Int = Attr.colorOnSurface) = TextView(context).apply {
        textSize = size
        setTextColor(color(attr))
        if (bold) setTypeface(typeface, Typeface.BOLD)
    }

    private fun button(res: Int, action: ReviewAction, primary: Boolean = false) =
        MaterialButton(context, null, if (primary) Attr.materialButtonStyle else Attr.materialButtonOutlinedStyle).apply {
            setText(res)
            isAllCaps = false
            minHeight = dp(48)
            setOnClickListener { dialog.dismiss(); onAction(action) }
        }

    fun show(): AppCompatDialog {
        val prompt = review.request.prompt
        val updating = review.request.replacing.isNotEmpty()
        val panel = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(color(Attr.colorSurface))
        }
        val header = LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(label(20f, bold = true).apply {
                text = if (updating) context.getString(R.string.name_prompt_update_title, prompt.title)
                    else context.getString(R.string.review_title)
                maxLines = 2
                ellipsize = android.text.TextUtils.TruncateAt.END
            }, LinearLayout.LayoutParams(0, -2, 1f))
            addView(button(R.string.action_cancel, ReviewAction.CANCEL))
        }
        panel.addView(header)
        val sections = ConcatAdapter()
        sections.addAdapter(single(summary()))
        val groups = review.rows.groupBy { row ->
            when {
                row.missingSource -> R.string.review_missing
                row.atRisk && !row.kept -> R.string.review_risk
                row.kept -> R.string.review_kept
                else -> changeLabel(row.change)
            }
        }
        val order = listOf(R.string.review_missing, R.string.review_risk, R.string.review_removed,
            R.string.review_changed, R.string.review_added, R.string.review_uncovered, R.string.review_kept, R.string.review_unchanged)
        for (res in order) {
            val rows = groups[res] ?: continue
            sections.addAdapter(single(label(15f, true, androidx.appcompat.R.attr.colorPrimary).apply {
                text = context.getString(R.string.review_group, context.getString(res), rows.size)
                setPadding(0, dp(18), 0, dp(6))
                ViewCompat.setAccessibilityHeading(this, true)
            }))
            sections.addAdapter(Icons(rows))
        }
        val list = RecyclerView(context).apply {
            layoutManager = LinearLayoutManager(context)
            adapter = sections
        }
        panel.addView(list, LinearLayout.LayoutParams(-1, 0, 1f))
        val footer = LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            if (updating || conflict) addView(button(R.string.action_save_separately, ReviewAction.COPY, true),
                LinearLayout.LayoutParams(0, -2, 1f))
            if (!conflict) addView(button(if (updating) R.string.action_update_theme else R.string.review_save_copy,
                ReviewAction.SAVE, !updating), LinearLayout.LayoutParams(if (updating) -2 else 0, -2, if (updating) 0f else 1f)
                    .apply { if (updating) marginStart = dp(8) })
        }
        panel.addView(footer)
        ViewCompat.setOnApplyWindowInsetsListener(panel) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            view.setPadding(bars.left + dp(16), bars.top + dp(8), bars.right + dp(16), bars.bottom + dp(8))
            WindowInsetsCompat.CONSUMED
        }
        dialog.setContentView(panel)
        dialog.window?.let {
            it.setLayout(-1, -1)
            WindowCompat.setDecorFitsSystemWindows(it, false)
        }
        dialog.setOnCancelListener { onAction(ReviewAction.CANCEL) }
        dialog.setOnDismissListener { list.adapter = null; loader.close() }
        dialog.show()
        return dialog
    }

    private fun summary() = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        val rows = review.rows
        val counts = rows.groupingBy { it.change }.eachCount()
        addView(label(14f, attr = Attr.colorOnSurfaceVariant).apply {
            text = context.getString(R.string.review_scope, review.request.source.file?.label ?: review.before.title)
        })
        addView(label(16f, bold = true).apply {
            setPadding(0, dp(10), 0, dp(6))
            text = context.getString(R.string.review_counts, counts[Change.ADDED] ?: 0, counts[Change.CHANGED] ?: 0,
                counts[Change.REMOVED] ?: 0, counts[Change.UNCHANGED] ?: 0)
        })
        if (rows.none { it.change == Change.ADDED || it.change == Change.CHANGED || it.change == Change.REMOVED }) {
            addView(label(14f).apply { setText(R.string.review_no_changes) })
        }
        if (review.canToggle) addView(MaterialSwitch(context).apply {
            setText(R.string.review_keep)
            isChecked = review.request.keepPicks
            setOnCheckedChangeListener { _, _ -> dialog.dismiss(); onAction(ReviewAction.TOGGLE) }
        })
        if (warning.isNotBlank()) addView(label(13f, attr = Attr.colorOnSurfaceVariant).apply {
            setPadding(0, dp(8), 0, dp(8))
            text = warning
        })
    }

    private fun changeLabel(change: Change) = when (change) {
        Change.ADDED -> R.string.review_added
        Change.CHANGED -> R.string.review_changed
        Change.REMOVED -> R.string.review_removed
        Change.UNCHANGED -> R.string.review_unchanged
        Change.UNCOVERED -> R.string.review_uncovered
    }

    private fun single(view: View) = object : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
        override fun getItemCount() = 1
        override fun onCreateViewHolder(parent: ViewGroup, type: Int) = object : RecyclerView.ViewHolder(view) {}
        override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) = Unit
    }

    private inner class PairHolder(body: LinearLayout) : RecyclerView.ViewHolder(body) {
        val old = ImageView(context)
        val new = ImageView(context)
        val title = label(15f, true)
        val detail = label(12f)
        val status = label(13f)
        init {
            body.gravity = Gravity.CENTER_VERTICAL
            body.setPadding(0, dp(8), 0, dp(8))
            body.addView(old, dp(44), dp(44))
            body.addView(label(16f).apply { setText(R.string.review_arrow); gravity = Gravity.CENTER }, dp(28), -2)
            body.addView(new, dp(44), dp(44))
            body.addView(LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                addView(title)
                addView(detail)
                addView(status)
            }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(12) })
        }
    }

    private inner class Icons(private val rows: List<Row>) : RecyclerView.Adapter<PairHolder>() {
        override fun getItemCount() = rows.size
        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) = PairHolder(LinearLayout(context).apply {
            layoutParams = RecyclerView.LayoutParams(-1, -2)
        })

        override fun onBindViewHolder(holder: PairHolder, position: Int) {
            val row = rows[position]
            val pkg = row.packageName
            holder.title.text = labels[pkg] ?: pkg
            holder.detail.text = pkg
            holder.detail.visibility = if (pkg in labels) View.VISIBLE else View.GONE
            holder.status.text = buildList {
                add(context.getString(changeLabel(row.change)))
                if (row.kept) add(context.getString(R.string.review_pick_kept))
                else if (row.custom) add(context.getString(R.string.review_custom))
                if (row.installedSinceSave) add(context.getString(R.string.review_recent))
            }.joinToString(" · ")
            holder.status.setTextColor(color(if (row.atRisk && !row.kept) androidx.appcompat.R.attr.colorError else Attr.colorOnSurfaceVariant))
            fun icon(view: ImageView, before: Boolean, present: Boolean) {
                val description = if (before) R.string.review_before else R.string.review_after
                view.contentDescription = context.getString(description, if (present) holder.title.text else context.getString(R.string.review_uncovered))
                if (present) loader.bind(view, (if (before) "old:" else "new:") + pkg, 112)
                else {
                    loader.unbind(view)
                    view.background = null
                    view.setImageDrawable(null)
                }
            }
            icon(holder.old, true, row.hasBefore)
            icon(holder.new, false, row.hasAfter)
        }

        override fun onViewRecycled(holder: PairHolder) {
            loader.unbind(holder.old)
            loader.unbind(holder.new)
        }
    }
}
