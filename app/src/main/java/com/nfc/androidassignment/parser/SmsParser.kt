package com.nfc.androidassignment.parser

import com.nfc.androidassignment.model.Decision
import com.nfc.androidassignment.model.ParsedResult
import com.nfc.androidassignment.model.Transaction
import com.nfc.androidassignment.model.TransactionType

object SmsParser {

    fun parseSms(samples: List<String>): List<ParsedResult> = samples.map { parse(it) }

    fun parse(sms: String): ParsedResult {
        if (sms.isBlank() || sms.length < 20) {
            return ParsedResult(
                rawSms = sms,
                decision = Decision.EXCLUDE,
                excludeReason = "MALFORMED_SMS",
                transaction = null,
                confidence = 0.1
            )
        }

        // Step 1: check exclusion rules
        val exclusion = ExclusionClassifier.classify(sms)
        if (exclusion.shouldExclude) {
            return ParsedResult(
                rawSms = sms,
                decision = Decision.EXCLUDE,
                excludeReason = exclusion.reason,
                transaction = null,
                confidence = ConfidenceScorer.score(Decision.EXCLUDE, exclusion.confidence, 0.0, null)
            )
        }

        // Step 2: extract transaction fields
        val extraction = TransactionExtractor.extract(sms)

        // Step 3: detect bank from SMS body
        val (bank, bankConf) = BankDetector.detect(sms)

        // Step 4: require at least amount to include
        if (extraction.amount == null) {
            return ParsedResult(
                rawSms = sms,
                decision = Decision.EXCLUDE,
                excludeReason = "LOW_CONFIDENCE",
                transaction = null,
                confidence = 0.4
            )
        }

        val transaction = Transaction(
            amount = extraction.amount,
            currency = extraction.currency ?: "INR",
            bank = bank,
            cardLastFour = extraction.cardLastFour,
            merchant = extraction.merchant,
            type = extraction.type ?: TransactionType.DEBIT,
            date = extraction.date
        )

        val confidence = ConfidenceScorer.score(Decision.INCLUDE, 0.0, bankConf, extraction)

        return ParsedResult(
            rawSms = sms,
            decision = Decision.INCLUDE,
            excludeReason = null,
            transaction = transaction,
            confidence = confidence
        )
    }
}
