package com.nfc.androidassignment.parser

object BankDetector {

    // Fintech/co-branded card mappings: product name in SMS body -> issuer bank
    private val cobrandedMap = listOf(
        Pair(Regex("Jupiter|Edge Federal", RegexOption.IGNORE_CASE), "Federal Bank"),
        Pair(Regex("BOBCARD One|BOBCARD", RegexOption.IGNORE_CASE), "Bank of Baroda"),
        Pair(Regex("OneCard", RegexOption.IGNORE_CASE), "Federal Bank"),
        Pair(Regex("Slice", RegexOption.IGNORE_CASE), "North East Small Finance Bank"),
        Pair(Regex("Fi Money|Fi Bank", RegexOption.IGNORE_CASE), "Federal Bank"),
        Pair(Regex("Niyo", RegexOption.IGNORE_CASE), "Equitas Small Finance Bank")
    )

    fun detect(sms: String): Pair<String, Double> {
        // Co-branded resolution takes priority — read the body, not just sender
        for ((regex, issuer) in cobrandedMap) {
            if (regex.containsMatchIn(sms)) {
                return Pair(issuer, 0.95)
            }
        }

        val config = ParserConfig.get()
        for (bank in config.banks) {
            for (keyword in bank.bodyKeywords) {
                if (sms.contains(keyword, ignoreCase = true)) {
                    return Pair(bank.name, 0.9)
                }
            }
        }

        return Pair("Unknown Bank", 0.3)
    }
}
