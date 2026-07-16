package com.nfc.androidassignment.ui

import android.graphics.drawable.GradientDrawable
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.nfc.androidassignment.R
import com.nfc.androidassignment.databinding.ItemSmsBinding
import com.nfc.androidassignment.model.Decision
import com.nfc.androidassignment.model.ParsedResult
import com.nfc.androidassignment.model.TransactionType

class SmsAdapter(
    private val onClick: (ParsedResult) -> Unit
) : ListAdapter<ParsedResult, SmsAdapter.SmsViewHolder>(DIFF_CALLBACK) {

    inner class SmsViewHolder(val binding: ItemSmsBinding) : RecyclerView.ViewHolder(binding.root)

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): SmsViewHolder {
        val binding = ItemSmsBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return SmsViewHolder(binding)
    }

    override fun onBindViewHolder(holder: SmsViewHolder, position: Int) {
        val result = getItem(position) ?: return
        val b = holder.binding
        val ctx = b.root.context
        val txn = result.transaction
        val isIncluded = result.decision == Decision.INCLUDE

        // Avatar
        val bank = txn?.bank?.takeIf { it.isNotBlank() } ?: "?"
        val initials = bank.split(" ")
            .mapNotNull { it.firstOrNull()?.uppercaseChar() }
            .take(2)
            .joinToString("")
            .ifEmpty { "?" }
        b.tvAvatar.text = initials
        val ovalBg = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(avatarColor(bank, isIncluded, ctx))
        }
        b.tvAvatar.background = ovalBg

        if (isIncluded && txn != null) {
            b.cardRoot.cardElevation = 3f
            b.tvPrimary.alpha = 1f

            // Title: merchant name, or bank if blank
            b.tvPrimary.text = txn.merchant?.takeIf { it.isNotBlank() } ?: txn.bank.ifBlank { "Unknown" }

            // Account tag: hidden for included (secondary line used instead)
            b.tvAccountTag.visibility = View.GONE

            // Secondary: bank • type • date
            b.tvSecondary.text = buildString {
                append(txn.bank.ifBlank { "Unknown" })
                append("  •  ")
                append(txn.type.name)
                txn.date?.takeIf { it.isNotBlank() }?.let { append("  •  $it") }
            }
            b.tvSecondary.visibility = View.VISIBLE

            // Amount
            b.tvAmount.text = "${txn.currency.ifBlank { "INR" }} ${"%.2f".format(txn.amount)}"
            b.tvAmount.visibility = View.VISIBLE
            b.tvAmount.setTextColor(
                when (txn.type) {
                    TransactionType.DEBIT -> ctx.getColor(R.color.debit_red)
                    TransactionType.CREDIT -> ctx.getColor(R.color.credit_green)
                    TransactionType.REFUND -> ctx.getColor(R.color.refund_blue)
                }
            )

            // Decision badge — green
            b.tvDecisionBadge.text = "✓ Included"
            b.tvDecisionBadge.setTextColor(ctx.getColor(R.color.chip_include_text))
            b.tvDecisionBadge.setBackgroundResource(R.drawable.bg_badge_included)

        } else {
            b.cardRoot.cardElevation = 1f
            b.tvPrimary.alpha = 0.65f

            // Title: raw SMS preview
            b.tvPrimary.text = result.rawSms.trim().take(65).ifBlank { "SMS" }

            // Account tag: exclusion reason
            val reason = result.excludeReason?.takeIf { it.isNotBlank() } ?: "EXCLUDED"
            b.tvAccountTag.text = reason
            b.tvAccountTag.visibility = View.VISIBLE

            b.tvSecondary.visibility = View.GONE
            b.tvAmount.visibility = View.GONE

            // Decision badge — red
            b.tvDecisionBadge.text = "✗ Excluded"
            b.tvDecisionBadge.setTextColor(ctx.getColor(R.color.chip_exclude_text))
            b.tvDecisionBadge.setBackgroundResource(R.drawable.bg_badge_excluded)
        }

        // Confidence percentage
        val pct = (result.confidence * 100).toInt().coerceIn(0, 100)
        b.tvConfidence.text = "$pct%"
        b.tvConfidence.setTextColor(
            when {
                result.confidence >= 0.8 -> ctx.getColor(R.color.confidence_high)
                result.confidence >= 0.6 -> ctx.getColor(R.color.confidence_medium)
                else -> ctx.getColor(R.color.confidence_low)
            }
        )

        b.root.setOnClickListener { onClick(result) }
    }

    private fun avatarColor(bank: String, isIncluded: Boolean, ctx: android.content.Context): Int {
        if (!isIncluded) return ctx.getColor(R.color.excluded_grey)
        return when {
            bank.contains("HDFC", ignoreCase = true) -> ctx.getColor(R.color.bank_hdfc)
            bank.contains("ICICI", ignoreCase = true) -> ctx.getColor(R.color.bank_icici)
            bank.contains("Axis", ignoreCase = true) -> ctx.getColor(R.color.bank_axis)
            bank.contains("SBI", ignoreCase = true) || bank.contains("State Bank", ignoreCase = true) -> ctx.getColor(R.color.bank_sbi)
            bank.contains("YES", ignoreCase = true) -> ctx.getColor(R.color.bank_yes)
            bank.contains("Federal", ignoreCase = true) -> ctx.getColor(R.color.bank_federal)
            bank.contains("Baroda", ignoreCase = true) || bank.contains("BOB", ignoreCase = true) -> ctx.getColor(R.color.bank_bob)
            bank.contains("Kotak", ignoreCase = true) -> ctx.getColor(R.color.bank_kotak)
            else -> ctx.getColor(R.color.bank_default)
        }
    }

    companion object {
        private val DIFF_CALLBACK = object : DiffUtil.ItemCallback<ParsedResult>() {
            override fun areItemsTheSame(a: ParsedResult, b: ParsedResult) = a.rawSms == b.rawSms
            override fun areContentsTheSame(a: ParsedResult, b: ParsedResult) = a == b
        }
    }
}
