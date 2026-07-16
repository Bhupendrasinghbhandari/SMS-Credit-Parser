package com.nfc.androidassignment.parser

object ExclusionClassifier {

    data class ExclusionResult(
        val shouldExclude: Boolean,
        val reason: String?,
        val confidence: Double
    )

    fun classify(sms: String): ExclusionResult {
        val config = ParserConfig.get()

        for (rule in config.exclusionRules) {
            // Check keyword matches first (fast path)
            val keywordHit = rule.keywords.any { sms.contains(it, ignoreCase = false) }

            // Check regex patterns
            val patternHit = rule.patterns.any { pattern ->
                try {
                    Regex(pattern, RegexOption.IGNORE_CASE).containsMatchIn(sms)
                } catch (e: Exception) {
                    false
                }
            }

            if (keywordHit || patternHit) {
                val confidence = when {
                    keywordHit && patternHit -> 0.97
                    keywordHit -> 0.90
                    else -> 0.85
                }
                return ExclusionResult(true, rule.reason, confidence)
            }
        }

        // Heuristic: if no credit card keyword found and no card number pattern, likely not a credit card txn
        val hasCreditCardSignal = config.creditCardKeywords.any { sms.contains(it, ignoreCase = true) }
        val hasCardNumber = Regex("[Xx]{2}\\d{4}|\\*{2}\\d{4}|ending\\s*(in\\s*)?\\d{4}", RegexOption.IGNORE_CASE).containsMatchIn(sms)
        val hasSpendSignal = Regex("spent|spend|debited|debit|purchase|used|charged", RegexOption.IGNORE_CASE).containsMatchIn(sms)

        if (!hasCreditCardSignal && !hasCardNumber && !hasSpendSignal) {
            return ExclusionResult(true, "LOW_CONFIDENCE", 0.6)
        }

        return ExclusionResult(false, null, 0.0)
    }
}
