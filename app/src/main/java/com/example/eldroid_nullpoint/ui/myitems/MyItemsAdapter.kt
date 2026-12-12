package com.example.eldroid_nullpoint.ui.myitems

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.RecyclerView
import com.example.eldroid_nullpoint.R
import com.example.eldroid_nullpoint.model.IoTTransaction
import com.example.eldroid_nullpoint.util.TimeFormat

/**
 * Renders the current user's active IoT borrows (items not yet returned).
 *
 * Each row shows:
 *   - Box label (e.g. "Box 1")
 *   - Borrow timestamp
 *   - Due time + overdue pill if past due
 */
class MyItemsAdapter : RecyclerView.Adapter<MyItemsAdapter.ItemViewHolder>() {

    private val items = mutableListOf<IoTTransaction>()

    fun submit(newItems: List<IoTTransaction>) {
        items.clear()
        items.addAll(newItems)
        notifyDataSetChanged()
    }

    override fun getItemCount(): Int = items.size

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ItemViewHolder {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_my_borrow, parent, false)
        return ItemViewHolder(view)
    }

    override fun onBindViewHolder(holder: ItemViewHolder, position: Int) {
        holder.bind(items[position])
    }

    inner class ItemViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {

        private val tvBox: TextView      = itemView.findViewById(R.id.tvMyBorrowBox)
        private val tvBorrowed: TextView = itemView.findViewById(R.id.tvMyBorrowedAt)
        private val tvDue: TextView      = itemView.findViewById(R.id.tvMyDueAt)
        private val tvDueLabel: TextView = itemView.findViewById(R.id.tvMyDueLabel)

        fun bind(tx: IoTTransaction) {
            val ctx = itemView.context

            // Derive box number label from boxId ("box1" → "Box 1")
            val boxNum = tx.boxId.removePrefix("box").toIntOrNull() ?: 0
            tvBox.text = ctx.getString(R.string.box_label, boxNum)
            tvBorrowed.text = if (tx.timestamp > 0L) {
                ctx.getString(R.string.label_borrowed_at_time, TimeFormat.dateTime(tx.timestamp))
            } else {
                ""
            }

            if (tx.dueTime > 0L) {
                tvDue.visibility = View.VISIBLE
                tvDue.text = ctx.getString(R.string.label_due_at_time, TimeFormat.dateTime(tx.dueTime))

                val now = System.currentTimeMillis()
                val isOverdue = now > tx.dueTime
                tvDueLabel.visibility = View.VISIBLE
                tvDueLabel.text = TimeFormat.dueLabel(tx.dueTime)
                tvDueLabel.setBackgroundResource(
                    if (isOverdue) R.drawable.bg_pill_overdue else R.drawable.bg_pill_due_soon
                )
                tvDueLabel.setTextColor(
                    ContextCompat.getColor(
                        ctx,
                        if (isOverdue) R.color.error_red else R.color.warning_amber
                    )
                )
            } else {
                tvDue.visibility = View.GONE
                tvDueLabel.visibility = View.GONE
            }
        }
    }
}
