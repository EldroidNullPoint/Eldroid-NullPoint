package com.example.eldroid_nullpoint.ui.activity

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.RecyclerView
import com.example.eldroid_nullpoint.R
import com.example.eldroid_nullpoint.databinding.ItemTransactionBinding
import com.example.eldroid_nullpoint.databinding.ItemTransactionGroupBinding
import com.example.eldroid_nullpoint.model.Transaction
import com.example.eldroid_nullpoint.util.EquipmentImages
import com.example.eldroid_nullpoint.util.TimeFormat

/**
 * Renders the borrower's own SmartDock activity, newest first.
 *
 * Rows sit inside one bordered card per group, separated by thin dividers:
 *  - groupConsecutive = true (My Activity): each run of consecutive alert rows
 *    shares a card, and each run of consecutive borrow/return rows shares another;
 *  - groupConsecutive = false (Home Recent Activity): all rows share one card.
 */
class TransactionAdapter(
    private val onItemClick: (Transaction) -> Unit = {},
    private val groupConsecutive: Boolean = true
) : RecyclerView.Adapter<TransactionAdapter.TransactionGroupViewHolder>() {

    private val items = mutableListOf<Transaction>()
    private val groups = mutableListOf<List<Transaction>>()

    fun submit(newItems: List<Transaction>) {
        items.clear()
        items.addAll(newItems)
        groups.clear()
        if (!groupConsecutive) {
            if (items.isNotEmpty()) groups.add(items.toList())
        } else {
            var current = mutableListOf<Transaction>()
            var currentAlert: Boolean? = null
            items.forEach { txn ->
                val alert = isWarning(txn)
                if (currentAlert != null && alert != currentAlert) {
                    groups.add(current)
                    current = mutableListOf()
                }
                current.add(txn)
                currentAlert = alert
            }
            if (current.isNotEmpty()) groups.add(current)
        }
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): TransactionGroupViewHolder {
        val binding = ItemTransactionGroupBinding.inflate(
            LayoutInflater.from(parent.context), parent, false
        )
        return TransactionGroupViewHolder(binding)
    }

    override fun onBindViewHolder(holder: TransactionGroupViewHolder, position: Int) {
        holder.bind(groups[position])
    }

    override fun getItemCount(): Int = groups.size

    inner class TransactionGroupViewHolder(
        private val binding: ItemTransactionGroupBinding
    ) : RecyclerView.ViewHolder(binding.root) {

        fun bind(group: List<Transaction>) {
            val context = binding.root.context
            val inflater = LayoutInflater.from(context)
            binding.groupContainer.removeAllViews()
            group.forEachIndexed { index, transaction ->
                if (index > 0) {
                    val divider = View(context)
                    val density = context.resources.displayMetrics.density
                    val height = (1 * density).toInt().coerceAtLeast(1)
                    val margin = (14 * density).toInt()
                    divider.layoutParams = android.widget.LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, height
                    ).apply {
                        marginStart = margin
                        marginEnd = margin
                    }
                    divider.setBackgroundColor(ContextCompat.getColor(context, R.color.sd_divider))
                    binding.groupContainer.addView(divider)
                }
                val rowBinding = ItemTransactionBinding.inflate(inflater, binding.groupContainer, false)
                bindRow(rowBinding, transaction)
                binding.groupContainer.addView(rowBinding.root)
            }
        }
    }

    private fun bindRow(binding: ItemTransactionBinding, transaction: Transaction) {
        val context = binding.root.context
        val equipmentName = transaction.equipmentName.ifBlank { "item" }

        binding.root.setOnClickListener { onItemClick(transaction) }

        val titleRes = when (transaction.type) {
            Transaction.TYPE_BORROW -> R.string.activity_borrowed
            Transaction.TYPE_RETURN -> R.string.activity_returned
            Transaction.TYPE_OVERDUE -> R.string.activity_overdue
            else -> R.string.activity_alert
        }
        binding.tvActivityTitle.text = context.getString(titleRes, equipmentName)

        val boxPrefix = if (transaction.boxNumber > 0) {
            context.getString(R.string.box_label, transaction.boxNumber) + " · "
        } else {
            ""
        }
        val sourceSuffix = transaction.source.takeIf { it.isNotBlank() }?.let { " · $it" }.orEmpty()
        binding.tvActivityMeta.text =
            "$boxPrefix${TimeFormat.dateTime(transaction.timestamp)}$sourceSuffix"

        val isWarning = isWarning(transaction)
        if (isWarning) {
            binding.ivActivityIcon.setBackgroundResource(R.drawable.bg_tile_alert)
            binding.ivActivityIcon.imageTintList = ContextCompat.getColorStateList(context, R.color.sd_red_icon)
            binding.ivActivityIcon.setImageResource(R.drawable.ic_alert)
            binding.ivActivityIcon.scaleType = ImageView.ScaleType.FIT_CENTER
            val padding = (11 * context.resources.displayMetrics.density).toInt()
            binding.ivActivityIcon.setPadding(padding, padding, padding, padding)
        } else {
            binding.ivActivityIcon.imageTintList = null
            binding.ivActivityIcon.setBackgroundResource(R.drawable.bg_tile_item)
            EquipmentImages.bindInto(
                binding.ivActivityIcon,
                transaction.equipmentName,
                category = "",
                fallbackPaddingDp = 11
            )
        }
        binding.tvActivityTitle.setTextColor(
            ContextCompat.getColor(
                context,
                if (isWarning) R.color.sd_red_text else R.color.sd_dark_green
            )
        )
    }

    private fun isWarning(transaction: Transaction): Boolean =
        transaction.type == Transaction.TYPE_OVERDUE || transaction.type == Transaction.TYPE_ALERT
}
