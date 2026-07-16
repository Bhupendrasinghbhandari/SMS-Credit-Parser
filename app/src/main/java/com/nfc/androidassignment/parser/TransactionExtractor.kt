package com.nfc.androidassignment.parser

import com.nfc.androidassignment.model.TransactionType

object TransactionExtractor {

    data class Extraction(
        val amount: Double?,
        val currency: String?,
        val cardLastFour: String?,
        val merchant: String?,
        val type: TransactionType?,
        val date: String?,
        val fieldConfidence: Double
    )

    fun extract(sms: String): Extraction {
        val amount = extractAmount(sms)
        val currency = extractCurrency(sms, amount?.second)
        val cardLastFour = extractCardLastFour(sms)
        val type = detectType(sms)
        val date = extractDate(sms)
        val merchant = extractMerchant(sms, type)

        val fieldsFound = listOf(amount, currency, cardLastFour, merchant, date)
            .count { it != null }
        val fieldConfidence = (fieldsFound / 5.0).coerceIn(0.3, 1.0)

        return Extraction(amount?.first, currency, cardLastFour, merchant, type, date, fieldConfidence)
    }

    private fun extractAmount(sms: String): Pair<Double, Int>? {
        val config = ParserConfig.get()
        for (cp in config.currencyPatterns) {
            val match = Regex(cp.pattern, RegexOption.IGNORE_CASE).find(sms) ?: continue
            val raw = match.groupValues[1].replace(",", "")
            val value = raw.toDoubleOrNull() ?: continue
            return Pair(value, match.range.first)
        }
        return null
    }

    private fun extractCurrency(sms: String, @Suppress("UNUSED_PARAMETER") amountPosition: Int?): String? {
        if (Regex("USD\\s*[0-9]", RegexOption.IGNORE_CASE).containsMatchIn(sms)) return "USD"
        if (Regex("EUR\\s*[0-9]", RegexOption.IGNORE_CASE).containsMatchIn(sms)) return "EUR"
        if (Regex("AED\\s*[0-9]", RegexOption.IGNORE_CASE).containsMatchIn(sms)) return "AED"
        if (Regex("INR\\s*[0-9,]", RegexOption.IGNORE_CASE).containsMatchIn(sms)) return "INR"
        if (Regex("Rs\\.?\\s*[0-9]", RegexOption.IGNORE_CASE).containsMatchIn(sms)) return "INR"
        if (Regex("₹\\s*[0-9]").containsMatchIn(sms)) return "INR"
        return null
    }

    private fun extractCardLastFour(sms: String): String? {
        // Matches: xx5678, XX5678, *5678, ending 4422, ending in 9907
        val patterns = listOf(
            Regex("[Xx]{2}(\\d{4})"),
            Regex("\\*(\\d{4})"),
            Regex("ending\\s+(?:in\\s+)?(?:XX)?(\\d{4})", RegexOption.IGNORE_CASE)
        )
        for (p in patterns) {
            val match = p.find(sms) ?: continue
            return match.groupValues[1]
        }
        return null
    }

    private fun detectType(sms: String): TransactionType? {
        val refundPattern = Regex("refund|reversal|credited to your .+(card|cc)", RegexOption.IGNORE_CASE)
        if (refundPattern.containsMatchIn(sms)) return TransactionType.REFUND

        val creditPattern = Regex("\\bcredited\\b", RegexOption.IGNORE_CASE)
        val debitPattern = Regex("\\b(spent|spend|debited|debit|purchase|used)\\b", RegexOption.IGNORE_CASE)

        return when {
            debitPattern.containsMatchIn(sms) -> TransactionType.DEBIT
            creditPattern.containsMatchIn(sms) -> TransactionType.CREDIT
            else -> null
        }
    }

    private fun extractDate(sms: String): String? {
        // Formats: 03-04-2026, 03-04-26, 06-APR-26, 02/04/26
        val monthMap = mapOf(
            "JAN" to "01", "FEB" to "02", "MAR" to "03", "APR" to "04",
            "MAY" to "05", "JUN" to "06", "JUL" to "07", "AUG" to "08",
            "SEP" to "09", "OCT" to "10", "NOV" to "11", "DEC" to "12"
        )

        // dd-MMM-yy
        Regex("(\\d{2})-([A-Za-z]{3})-(\\d{2,4})").find(sms)?.let { m ->
            val day = m.groupValues[1]
            val month = monthMap[m.groupValues[2].uppercase()] ?: return@let null
            val year = m.groupValues[3].let { if (it.length == 2) "20$it" else it }
            return "$year-$month-$day"
        }

        // dd-MM-yyyy or dd-MM-yy or dd/MM/yy
        Regex("(\\d{2})[/-](\\d{2})[/-](\\d{2,4})").find(sms)?.let { m ->
            val day = m.groupValues[1]
            val month = m.groupValues[2]
            val year = m.groupValues[3].let { if (it.length == 2) "20$it" else it }
            return "$year-$month-$day"
        }

        return null
    }

    private fun extractMerchant(sms: String, type: TransactionType?): String? {
        val config = ParserConfig.get()

        // Pattern: "at MERCHANT on" or "to MERCHANT on" or "at MERCHANT."
        val atPattern = Regex(
            "(?:at|to)\\s+([A-Z][A-Z0-9 _&'.,\\-\\/]{2,40})(?:\\s+on|\\s*[.,]|\\s+with)",
            RegexOption.IGNORE_CASE
        )
        atPattern.find(sms)?.let { m ->
            val candidate = m.groupValues[1].trim().trimEnd(',', '.')
            if (config.merchantBlacklist.none { candidate.startsWith(it, ignoreCase = true) }) {
                return candidate
            }
        }

        // Pattern for refunds: "from MERCHANT on"
        if (type == TransactionType.REFUND) {
            Regex("from\\s+([A-Z][A-Z0-9 _&'.,\\-]{2,30}?)\\s+on", RegexOption.IGNORE_CASE)
                .find(sms)?.let { m ->
                    return m.groupValues[1].trim()
                }
        }

        return null
    }
}
