package com.nfc.androidassignment.ui

import android.app.Dialog
import android.content.Context
import android.os.Bundle
import android.view.View
import android.view.Window
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import com.nfc.androidassignment.R
import com.nfc.androidassignment.model.Decision
import com.nfc.androidassignment.model.ParsedResult

class DetailDialog(ctx: Context, private val result: ParsedResult) : Dialog(ctx) {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        requestWindowFeature(Window.FEATURE_NO_TITLE)
        setContentView(R.layout.dialog_detail)

        window?.setLayout(
            (context.resources.displayMetrics.widthPixels * 0.92).toInt(),
            android.view.ViewGroup.LayoutParams.WRAP_CONTENT
        )
        window?.setBackgroundDrawableResource(android.R.color.white)

        bindData()
        findViewById<Button>(R.id.btnClose).setOnClickListener { dismiss() }
    }

    private fun bindData() {
        val isIncluded = result.decision == Decision.INCLUDE

        // Decision badge
        val tvBadge = findViewById<TextView>(R.id.tvDecisionBadge)
        tvBadge.text = result.decision.name
        tvBadge.setBackgroundResource(
            if (isIncluded) R.drawable.bg_decision_include else R.drawable.bg_decision_exclude
        )

        findViewById<TextView>(R.id.tvDetailConfidence).text =
            "Confidence: ${"%.0f".format(result.confidence * 100)}%"
        findViewById<TextView>(R.id.tvRawSms).text = result.rawSms

        if (!isIncluded) {
            findViewById<TextView>(R.id.labelExcludeReason).visibility = View.VISIBLE
            val tvReason = findViewById<TextView>(R.id.tvExcludeReason)
            tvReason.visibility = View.VISIBLE
            tvReason.text = result.excludeReason ?: "UNKNOWN"
        }

        result.transaction?.let { txn ->
            findViewById<TextView>(R.id.labelTransaction).visibility = View.VISIBLE
            val txnLayout = findViewById<LinearLayout>(R.id.txnFieldsLayout)
            txnLayout.visibility = View.VISIBLE
            txnLayout.removeAllViews()

            addField(txnLayout, "Bank", txn.bank)
            addField(txnLayout, "Amount", "${txn.currency} ${"%.2f".format(txn.amount)}")
            addField(txnLayout, "Type", txn.type.name)
            addField(txnLayout, "Merchant", txn.merchant ?: "-")
            addField(txnLayout, "Card", if (txn.cardLastFour != null) "••••${txn.cardLastFour}" else "-")
            addField(txnLayout, "Date", txn.date ?: "-")
        }
    }

    private fun addField(parent: LinearLayout, label: String, value: String) {
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, 4, 0, 4)
        }
        val tvLabel = TextView(context).apply {
            text = label
            textSize = 12f
            setTextColor(0xFF757575.toInt())
            layoutParams = LinearLayout.LayoutParams(
                dpToPx(80), LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }
        val tvValue = TextView(context).apply {
            text = value
            textSize = 12f
            setTextColor(0xFF212121.toInt())
            layoutParams = LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f
            )
        }
        row.addView(tvLabel)
        row.addView(tvValue)
        parent.addView(row)
    }

    private fun dpToPx(dp: Int): Int =
        (dp * context.resources.displayMetrics.density).toInt()
}
