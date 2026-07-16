package com.nfc.androidassignment.ui

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import com.google.android.material.bottomsheet.BottomSheetDialogFragment
import com.google.gson.Gson
import com.nfc.androidassignment.R
import com.nfc.androidassignment.databinding.BottomSheetDetailBinding
import com.nfc.androidassignment.model.Decision
import com.nfc.androidassignment.model.ParsedResult
import com.nfc.androidassignment.model.TransactionType

class DetailBottomSheet : BottomSheetDialogFragment() {

    private var _binding: BottomSheetDetailBinding? = null
    private val binding get() = _binding!!

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, state: Bundle?): View {
        _binding = BottomSheetDetailBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val json = requireArguments().getString(ARG_JSON) ?: return
        val result = Gson().fromJson(json, ParsedResult::class.java)
        bindResult(result)
    }

    private fun bindResult(result: ParsedResult) {
        val ctx = requireContext()
        val isIncluded = result.decision == Decision.INCLUDE

        // Decision badge
        binding.tvDecisionBadge.text = result.decision.name
        if (isIncluded) {
            binding.tvDecisionBadge.setBackgroundResource(R.drawable.bg_decision_include)
        } else {
            binding.tvDecisionBadge.setBackgroundResource(R.drawable.bg_decision_exclude)
        }

        // Confidence
        val pct = (result.confidence * 100).toInt()
        binding.tvDetailConfidence.text = "$pct%"
        binding.tvDetailConfidence.setTextColor(
            when {
                result.confidence >= 0.8 -> ctx.getColor(R.color.confidence_high)
                result.confidence >= 0.6 -> ctx.getColor(R.color.confidence_medium)
                else -> ctx.getColor(R.color.confidence_low)
            }
        )

        // Raw SMS
        binding.tvRawSms.text = result.rawSms

        // Exclude reason
        if (!isIncluded && result.excludeReason != null) {
            binding.labelExcludeReason.visibility = View.VISIBLE
            binding.excludeReasonContainer.visibility = View.VISIBLE
            binding.tvExcludeReason.text = result.excludeReason
        }

        // Transaction fields
        result.transaction?.let { txn ->
            binding.labelTransaction.visibility = View.VISIBLE
            binding.txnContainer.visibility = View.VISIBLE

            binding.tvBank.text = txn.bank
            binding.tvAmount.text = "${txn.currency} ${"%.2f".format(txn.amount)}"
            val typeColor = when (txn.type) {
                TransactionType.DEBIT -> ctx.getColor(R.color.debit_red)
                TransactionType.CREDIT -> ctx.getColor(R.color.credit_green)
                TransactionType.REFUND -> ctx.getColor(R.color.refund_blue)
            }
            binding.tvType.text = txn.type.name
            binding.tvType.setTextColor(typeColor)
            binding.tvAmount.setTextColor(typeColor)

            if (txn.merchant != null) {
                binding.rowMerchant.visibility = View.VISIBLE
                binding.tvMerchant.text = txn.merchant
            } else {
                binding.rowMerchant.visibility = View.GONE
            }

            if (txn.cardLastFour != null) {
                binding.rowCard.visibility = View.VISIBLE
                binding.tvCard.text = "•••• •••• •••• ${txn.cardLastFour}"
            } else {
                binding.rowCard.visibility = View.GONE
            }

            binding.tvDate.text = txn.date ?: "—"
        }
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }

    companion object {
        private const val ARG_JSON = "result_json"
        const val TAG = "DetailBottomSheet"

        fun newInstance(result: ParsedResult) = DetailBottomSheet().apply {
            arguments = Bundle().apply {
                putString(ARG_JSON, Gson().toJson(result))
            }
        }
    }
}
