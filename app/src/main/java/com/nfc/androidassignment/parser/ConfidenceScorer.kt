package com.nfc.androidassignment.parser

import com.nfc.androidassignment.model.Decision
import com.nfc.androidassignment.parser.TransactionExtractor.Extraction

object ConfidenceScorer {

    fun score(
        decision: Decision,
        exclusionConfidence: Double,
        bankConfidence: Double,
        extraction: Extraction?
    ): Double {
        return when (decision) {
            Decision.EXCLUDE -> exclusionConfidence.coerceIn(0.0, 1.0)
            Decision.INCLUDE -> {
                val fieldScore = extraction?.fieldConfidence ?: 0.3
                val base = (bankConfidence * 0.4 + fieldScore * 0.6)
                base.coerceIn(0.3, 0.98)
            }
        }
    }
}
