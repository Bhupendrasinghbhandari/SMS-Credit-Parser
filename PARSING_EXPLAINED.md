# SMS Parsing Module — Complete Walkthrough

This document explains every step the parser takes, with actual code from the project, so you can answer questions about it confidently.

---

## 1. The Big Picture

When the app loads, it reads 25 SMS samples from `assets/samples.json`. Each SMS goes through a **4-step pipeline**:

```
Raw SMS string
      │
      ▼
[Step 1] ExclusionClassifier.classify(sms)
      │   ── shouldExclude = true? → return EXCLUDE immediately
      │
      ▼
[Step 2] TransactionExtractor.extract(sms)
      │   ── parse amount, currency, card number, merchant, date, type
      │
      ▼
[Step 3] BankDetector.detect(sms)
      │   ── resolve issuer bank (handles co-branded cards like Jupiter)
      │
      ▼
[Step 4] ConfidenceScorer.score(...)
          ── compute 0.0–1.0 confidence for the INCLUDE decision

Final output: ParsedResult(decision, transaction, excludeReason, confidence)
```

The entry point is `SmsParser.parse(sms: String): ParsedResult`.

---

## 2. Data Models

Everything the parser produces ends up in two model classes (`model/Models.kt`):

```kotlin
// The final answer for one SMS
data class ParsedResult(
    val rawSms: String,         // original SMS string
    val decision: Decision,     // INCLUDE or EXCLUDE
    val excludeReason: String?, // e.g. "OTP", "UPI_BANK_ACCOUNT" — null if INCLUDE
    val transaction: Transaction?, // null if EXCLUDE
    val confidence: Double      // 0.0–1.0
)

// The structured transaction data
data class Transaction(
    val amount: Double,          // e.g. 1250.0
    val currency: String,        // "INR", "USD", "EUR", "AED"
    val bank: String,            // e.g. "HDFC Bank", "Federal Bank"
    val cardLastFour: String?,   // e.g. "5678" — null if not found
    val merchant: String?,       // e.g. "SWIGGY" — null if not found
    val type: TransactionType,   // DEBIT, CREDIT, or REFUND
    val date: String?            // ISO format "2026-04-03" — null if not parsed
)

enum class Decision { INCLUDE, EXCLUDE }
enum class TransactionType { DEBIT, CREDIT, REFUND }
```

---

## 3. Step 0 — Malformed SMS Guard (SmsParser.kt)

Before the pipeline even starts, `SmsParser.parse()` rejects obvious garbage:

```kotlin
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
    // ... continue to pipeline
}
```

**Why 20 characters?** Any real bank SMS is at least "Rs 100 Card xx1234" (18 chars). A string shorter than that can't possibly contain a 
parseable transaction. Confidence 0.1 signals near-certainty of uselessness.

---

## 4. Step 1 — ExclusionClassifier

**File:** `parser/ExclusionClassifier.kt`

This is the gatekeeper. It runs every configured exclusion rule against the SMS and returns 
`shouldExclude = true` the moment any rule matches. No extraction happens until this passes.

### 4.1 Rule Evaluation Loop

```kotlin
fun classify(sms: String): ExclusionResult {
    val config = ParserConfig.get()

    for (rule in config.exclusionRules) {
        // Fast path: literal string contains check (case-sensitive)
        val keywordHit = rule.keywords.any { sms.contains(it, ignoreCase = false) }

        // Regex path: full pattern match (case-insensitive)
        val patternHit = rule.patterns.any { pattern ->
            try {
                Regex(pattern, RegexOption.IGNORE_CASE).containsMatchIn(sms)
            } catch (e: Exception) {
                false // malformed regex in config → skip silently
            }
        }

        if (keywordHit || patternHit) {
            val confidence = when {
                keywordHit && patternHit -> 0.97  // both match = very certain
                keywordHit -> 0.90                // keyword only
                else -> 0.85                      // pattern only
            }
            return ExclusionResult(true, rule.reason, confidence)
        }
    }
    // ...
}
```

**Why keywords AND patterns?**
- Keywords are exact literal checks — fast (`String.contains`), no regex overhead.
- Patterns are regexes for structural matches (e.g., "4–8 digit OTP followed by `as your OTP`").
- If both match → highest confidence (0.97). The SMS unmistakably belongs to the excluded category.

### 4.2 All 14 Exclusion Rules (from parser_config.json)

| Reason | What it catches | Example SMS |
|---|---|---|
| `OTP` | One-time passwords | "Use 458219 as your OTP..." |
| `DEBIT_CARD` | Debit card (not credit card) | "...HDFC Bank Debit Card ending 1234..." |
| `UPI_BANK_ACCOUNT` | UPI transfers between accounts | "...via UPI...UPI/P2A/..." |
| `BALANCE_ALERT` | Balance enquiry notifications | "Avl Bal in your A/C XX4521..." |
| `SAVINGS_ACCOUNT` | Salary credits, bank-to-bank transfers | "Rs 50000 credited to your A/c...SALARY-" |
| `BILL_DUE` | Credit card bill due reminders | "bill of Rs 23,450.00 is due on..." |
| `OFFER` | Marketing promotions | "Get flat 50% off...T&C apply" |
| `FUTURE_AUTO_DEBIT` | Scheduled future debit alerts | "Rs 2,500 will be auto debited via E-Mandate..." |
| `DECLINED` | Failed/declined transactions | "Transaction Declined...was declined" |
| `INVESTMENT` | SIP/mutual fund debits | "SIP of Rs 5,000 in Mirae Asset Large Cap Fund..." |
| `EMI_CONVERSION` | EMI restructuring (not a new spend) | "Rs 75,000 spend...converted to EMI..." |
| `FEE_OR_CHARGE` | Finance charges, late fees | "Finance charge of Rs 1,250.45..." |
| `CARD_PAYMENT` | Credit card bill payment received | "Payment of Rs 23,450.00 received towards your HDFC..." |
| `INSURANCE` | Insurance premium debits | "Premium of Rs 12,500 debited from A/c...Life Insurance..." |

### 4.3 The Heuristic Fallback

After all 14 rules pass, there's a final check. If the SMS has **none** of:
- A credit card keyword (e.g., "Credit Card", "Card ending", "Avl Limit")
- A card number pattern (`xx5678`, `**5678`, "ending in 9907")
- A spend signal ("spent", "debited", "purchase")

Then it's likely a non-transaction SMS that somehow slipped through all rules:

```kotlin
val hasCreditCardSignal = config.creditCardKeywords.any { sms.contains(it, ignoreCase = true) }
val hasCardNumber = Regex("[Xx]{2}\\d{4}|\\*{2}\\d{4}|ending\\s*(in\\s*)?\\d{4}", RegexOption.IGNORE_CASE).containsMatchIn(sms)
val hasSpendSignal = Regex("spent|spend|debited|purchase", RegexOption.IGNORE_CASE).containsMatchIn(sms)

if (!hasCreditCardSignal && !hasCardNumber && !hasSpendSignal) {
    return ExclusionResult(true, "LOW_CONFIDENCE", 0.6)
}

return ExclusionResult(false, null, 0.0)  // passes → continue to extraction
```

---

## 5. Step 2 — TransactionExtractor

**File:** `parser/TransactionExtractor.kt`

If the SMS passes exclusion, this extracts 6 fields and returns an `Extraction` object:

```kotlin
data class Extraction(
    val amount: Double?,
    val currency: String?,
    val cardLastFour: String?,
    val merchant: String?,
    val type: TransactionType?,
    val date: String?,
    val fieldConfidence: Double  // fraction of 5 fields successfully found
)
```

### 5.1 Amount Extraction

Tries each currency pattern from config in order. **First match wins:**

```kotlin
private fun extractAmount(sms: String): Pair<Double, Int>? {
    val config = ParserConfig.get()
    for (cp in config.currencyPatterns) {
        val match = Regex(cp.pattern, RegexOption.IGNORE_CASE).find(sms) ?: continue
        val raw = match.groupValues[1].replace(",", "")  // strip thousands commas
        val value = raw.toDoubleOrNull() ?: continue
        return Pair(value, match.range.first)  // (amount, position in string)
    }
    return null
}
```

**The 6 currency patterns (tried in this order):**

| Pattern | Matches |
|---|---|
| `USD\s*([0-9,]+\.?[0-9]*)` | `USD 49.99` |
| `EUR\s*([0-9,]+\.?[0-9]*)` | `EUR 100` |
| `AED\s*([0-9,]+\.?[0-9]*)` | `AED 500` |
| `INR\s*([0-9,]+\.?[0-9]*)` | `INR 1,250.00` |
| `Rs\.?\s*([0-9,]+\.?[0-9]*)` | `Rs. 500.00`, `Rs 320` |
| `Rs([0-9,]+\.?[0-9]*)` | `Rs.450.00` (no space) |

The `replace(",", "")` strips the Indian-number-system comma separators (e.g., `1,45,300.00` → `145300.00`).

### 5.2 Currency Detection

After finding the amount, this separately determines the currency string to store:

```kotlin
private fun extractCurrency(sms: String, amountPosition: Int?): String? {
    if (Regex("USD\\s*[0-9]").containsMatchIn(sms)) return "USD"
    if (Regex("EUR\\s*[0-9]").containsMatchIn(sms)) return "EUR"
    if (Regex("AED\\s*[0-9]").containsMatchIn(sms)) return "AED"
    if (Regex("INR\\s*[0-9,]").containsMatchIn(sms)) return "INR"
    if (Regex("Rs\\.?\\s*[0-9]").containsMatchIn(sms)) return "INR"
    return null
}
```

`Rs` → `"INR"` because "Rs" is the abbreviation for Indian Rupee.

### 5.3 Card Last-Four Extraction

Three regex patterns tried in sequence:

```kotlin
private fun extractCardLastFour(sms: String): String? {
    val patterns = listOf(
        Regex("[Xx]{2}(\\d{4})"),                                           // xx5678 or XX5678
        Regex("\\*(\\d{4})"),                                               // *5678
        Regex("ending\\s+(?:in\\s+)?(?:XX)?(\\d{4})", RegexOption.IGNORE_CASE) // ending 4422, ending in XX9907
    )
    for (p in patterns) {
        val match = p.find(sms) ?: continue
        return match.groupValues[1]  // capture group 1 = the 4 digits
    }
    return null
}
```

**Why `[Xx]{2}` not `[xX]{2}`?** Regex character classes are case-insensitive within `[]`, so `[Xx]` matches both. The pattern captures group 1 (the 4 digits after `xx`), not the `xx` prefix.

### 5.4 Transaction Type Detection

Checked in priority order: REFUND > DEBIT > CREDIT

```kotlin
private fun detectType(sms: String): TransactionType? {
    // Refund must come first — refunds often also contain "credited" which would match CREDIT
    val refundPattern = Regex("refund|reversal|credited to your .+(card|cc)", RegexOption.IGNORE_CASE)
    if (refundPattern.containsMatchIn(sms)) return TransactionType.REFUND

    val creditPattern = Regex("\\bcredited\\b", RegexOption.IGNORE_CASE)
    val debitPattern = Regex("\\b(spent|spend|debited|debit|purchase|used)\\b", RegexOption.IGNORE_CASE)

    return when {
        debitPattern.containsMatchIn(sms) -> TransactionType.DEBIT
        creditPattern.containsMatchIn(sms) -> TransactionType.CREDIT
        else -> null  // fallback to DEBIT in SmsParser.kt
    }
}
```

**The `\b` word boundary matters:** without it, "uncredited" would match "credited". The refund pattern uses `credited to your .+(card|cc)` to distinguish "Refund credited to your HDFC Card" from "Rs credited to your A/c" (savings account — already excluded by then).

### 5.5 Date Extraction

Two formats attempted in order:

```kotlin
private fun extractDate(sms: String): String? {
    // Format 1: dd-MMM-yy (e.g., 06-APR-26, 03-Apr-26)
    Regex("(\\d{2})-([A-Za-z]{3})-(\\d{2,4})").find(sms)?.let { m ->
        val day = m.groupValues[1]
        val month = monthMap[m.groupValues[2].uppercase()] ?: return@let null
        val year = m.groupValues[3].let { if (it.length == 2) "20$it" else it }
        return "$year-$month-$day"  // normalized to ISO: 2026-04-06
    }

    // Format 2: dd-MM-yyyy, dd-MM-yy, dd/MM/yy
    Regex("(\\d{2})[/-](\\d{2})[/-](\\d{2,4})").find(sms)?.let { m ->
        val day = m.groupValues[1]
        val month = m.groupValues[2]
        val year = m.groupValues[3].let { if (it.length == 2) "20$it" else it }
        return "$year-$month-$day"
    }

    return null
}
```

All dates are normalised to `YYYY-MM-DD` for consistent display and sorting. The `monthMap` contains `"JAN" → "01"` through `"DEC" → "12"`.

### 5.6 Merchant Extraction

```kotlin
private fun extractMerchant(sms: String, type: TransactionType?): String? {
    // Pattern: "at MERCHANT on" or "to MERCHANT on" or "at MERCHANT."
    val atPattern = Regex(
        "(?:at|to)\\s+([A-Z][A-Z0-9 _&'.,\\-\\/]{2,40})(?:\\s+on|\\s*[.,]|\\s+with)",
        RegexOption.IGNORE_CASE
    )
    atPattern.find(sms)?.let { m ->
        val candidate = m.groupValues[1].trim().trimEnd(',', '.')
        // Blacklist filters out false positives like "at your A/c", "to UPI/..."
        if (config.merchantBlacklist.none { candidate.startsWith(it, ignoreCase = true) }) {
            return candidate
        }
    }

    // For refunds, also try "from MERCHANT on"
    if (type == TransactionType.REFUND) {
        Regex("from\\s+([A-Z][A-Z0-9 _&'.,\\-]{2,30}?)\\s+on", RegexOption.IGNORE_CASE)
            .find(sms)?.let { m -> return m.groupValues[1].trim() }
    }

    return null
}
```

**Merchant blacklist:** `["UPI", "NEFT", "IMPS", "Ref", "A/c", "Account", "Bank", "your"]`

Without this blacklist, "transferred to UPI/payee@bank on 01-01-26" would extract "UPI/payee@bank" as the merchant.

### 5.7 Field Confidence Score

```kotlin
val fieldsFound = listOf(amount, currency, cardLastFour, merchant, date).count { it != null }
val fieldConfidence = (fieldsFound / 5.0).coerceIn(0.3, 1.0)
```

5 fields found → confidence 1.0. 3 fields → 0.6. Minimum 0.3 even if only amount is found.

---

## 6. Step 3 — BankDetector

**File:** `parser/BankDetector.kt`

Reads the SMS **body** to identify the issuer bank.

### 6.1 Co-branded Card Priority Map

These run first, before any generic keyword scan:

```kotlin
private val cobrandedMap = listOf(
    Pair(Regex("Jupiter|Edge Federal", RegexOption.IGNORE_CASE), "Federal Bank"),
    Pair(Regex("BOBCARD One|BOBCARD", RegexOption.IGNORE_CASE), "Bank of Baroda"),
    Pair(Regex("OneCard", RegexOption.IGNORE_CASE), "Federal Bank"),
    Pair(Regex("Slice", RegexOption.IGNORE_CASE), "North East Small Finance Bank"),
    Pair(Regex("Fi Money|Fi Bank", RegexOption.IGNORE_CASE), "Federal Bank"),
    Pair(Regex("Niyo", RegexOption.IGNORE_CASE), "Equitas Small Finance Bank")
)

fun detect(sms: String): Pair<String, Double> {
    for ((regex, issuer) in cobrandedMap) {
        if (regex.containsMatchIn(sms)) {
            return Pair(issuer, 0.95)  // high confidence for co-branded resolution
        }
    }
    // ... generic scan below
}
```

**Why co-branded first?** SMS 8 (Jupiter) says "Edge Federal Bank Credit Card" — both "Federal Bank" and "Jupiter" appear in the body. If the generic bank scan ran first, it might match "Federal Bank" from the bank keyword list. The co-branded check ensures the result is attributed to `Federal Bank` with the reason being "Jupiter/Edge Federal" product.

### 6.2 Generic Bank Keyword Scan

If no co-branded match, scan body keywords from `parser_config.json`:

```kotlin
val config = ParserConfig.get()
for (bank in config.banks) {
    for (keyword in bank.bodyKeywords) {
        if (sms.contains(keyword, ignoreCase = true)) {
            return Pair(bank.name, 0.9)  // 0.9 for generic keyword match
        }
    }
}

return Pair("Unknown Bank", 0.3)  // no match → low confidence
```

**Confidence levels:**
- 0.95 — co-branded resolution (very certain)
- 0.90 — generic keyword match
- 0.30 — unknown bank (lowers the overall INCLUDE confidence significantly)

---

## 7. Step 4 — ConfidenceScorer

**File:** `parser/ConfidenceScorer.kt`

```kotlin
fun score(decision: Decision, exclusionConfidence: Double, bankConfidence: Double, extraction: Extraction?): Double {
    return when (decision) {
        Decision.EXCLUDE -> exclusionConfidence.coerceIn(0.0, 1.0)
        Decision.INCLUDE -> {
            val fieldScore = extraction?.fieldConfidence ?: 0.3
            val base = (bankConfidence * 0.4 + fieldScore * 0.6)
            base.coerceIn(0.3, 0.98)
        }
    }
}
```

**EXCLUDE confidence** = whatever `ExclusionClassifier` returned (0.85–0.97 based on how many signals matched).

**INCLUDE confidence formula:**
```
confidence = (bankConfidence × 0.4) + (fieldScore × 0.6)
           = min(0.98, max(0.30, result))
```

**Example:** SMS 2 (HDFC Swiggy spend):
- Bank: "HDFC Bank" matched by keyword → bankConfidence = 0.90
- Fields: amount ✓, currency ✓, cardLastFour ✓, merchant ✓ (SWIGGY), date ✓ → fieldScore = 5/5 = 1.0
- `(0.90 × 0.4) + (1.0 × 0.6) = 0.36 + 0.60 = 0.96` ✓

**The 0.98 cap** prevents the system from ever claiming 100% certainty — regex-based parsing can always have edge cases.

---

## 8. Config-Driven Design

**File:** `parser/ParserConfig.kt` + `assets/parser_config.json`

The parser reads all rules from JSON — no hardcoded bank names or exclusion strings:

```kotlin
object ParserConfig {
    private var config: ParserConfigData? = null

    fun load(context: Context): ParserConfigData {
        if (config != null) return config!!  // singleton — load once
        val json = context.assets.open("parser_config.json").bufferedReader().readText()
        config = Gson().fromJson(json, ParserConfigData::class.java)
        return config!!
    }

    fun get(): ParserConfigData = config ?: error("ParserConfig not loaded")

    // For JVM unit tests — bypasses Android assets
    fun loadForTest(data: ParserConfigData) { config = data }
}
```

**Data classes mapped from JSON:**

```kotlin
data class BankConfig(val name: String, val bodyKeywords: List<String>, val senderIds: List<String>)
data class ExclusionRule(val reason: String, val keywords: List<String>, val patterns: List<String>)
data class CurrencyPattern(val symbol: String, val pattern: String)
data class ParserConfigData(
    val banks: List<BankConfig>,
    val exclusionRules: List<ExclusionRule>,
    val currencyPatterns: List<CurrencyPattern>,
    val creditCardKeywords: List<String>,
    val refundKeywords: List<String>,
    val merchantBlacklist: List<String>
)
```

**To add a new bank:** edit `parser_config.json`, no Kotlin change needed.

---

## 9. End-to-End Traces

### SMS 2 → INCLUDE (standard credit card spend)

```
Input: "INR 1,250.00 spent on HDFC Bank Credit Card xx5678 at SWIGGY on 03-04-2026.
        Avl Limit: INR 1,45,300.00."
```

**Step 1 — ExclusionClassifier:**
- OTP? No
- DEBIT_CARD? No ("Debit Card" not in body)
- UPI_BANK_ACCOUNT? No
- BALANCE_ALERT? No ("Avl Bal" not present — "Avl Limit" is different)
- SAVINGS_ACCOUNT? No
- ... all 14 rules pass
- Heuristic: hasCreditCardSignal=true ("Credit Card"), hasCardNumber=true (xx5678), hasSpendSignal=true ("spent")
- → `shouldExclude = false`

**Step 2 — TransactionExtractor:**
- Amount: `INR\s*([0-9,]+)` matches "INR 1,250.00" → `1250.0`
- Currency: "INR" detected → `"INR"`
- CardLastFour: `[Xx]{2}(\d{4})` matches "xx5678" → `"5678"`
- Type: "spent" matches debitPattern → `DEBIT`
- Date: `(\d{2})[/-](\d{2})[/-](\d{2,4})` matches "03-04-2026" → `"2026-04-03"`
- Merchant: "at SWIGGY on" matches atPattern → `"SWIGGY"` (not blacklisted)
- fieldConfidence: 5/5 = 1.0

**Step 3 — BankDetector:**
- Co-branded: no Jupiter/BOBCARD/etc. in body
- Generic: "HDFC Bank" keyword matches → `("HDFC Bank", 0.90)`

**Step 4 — ConfidenceScorer:**
- `(0.90 × 0.4) + (1.0 × 0.6) = 0.96`

**Result:** `ParsedResult(decision=INCLUDE, transaction=Transaction(amount=1250.0, currency="INR", bank="HDFC Bank", cardLastFour="5678", merchant="SWIGGY", type=DEBIT, date="2026-04-03"), confidence=0.96)`

---

### SMS 8 → INCLUDE (Jupiter co-branded)

```
Input: "Hey there, you've spent Rs 1836.00 to HOSPITALITY PVT DELHI IN on your
        Edge Federal Bank Credit Card ending 4422 on 07-04-2026. Tap to view your
        transactions in the Jupiter app."
```

**Step 1:** All exclusion rules pass. hasCreditCardSignal=true ("Credit Card"), hasCardNumber=true ("ending 4422"), hasSpendSignal=true ("spent") → `shouldExclude = false`

**Step 2:**
- Amount: `Rs\.?\s*([0-9,]+)` matches "Rs 1836.00" → `1836.0`
- CardLastFour: `ending\s+(?:in\s+)?(?:XX)?(\d{4})` matches "ending 4422" → `"4422"`
- Type: "spent" → `DEBIT`
- Date: "07-04-2026" → `"2026-04-07"`
- Merchant: "to HOSPITALITY PVT DELHI IN on" → `"HOSPITALITY PVT DELHI IN"`

**Step 3 — BankDetector:**
- Co-branded: `Jupiter|Edge Federal` matches "Edge Federal" → `("Federal Bank", 0.95)` ← resolves to issuer
- Generic scan never runs

**Step 4:** `(0.95 × 0.4) + (1.0 × 0.6) = 0.98` (capped at 0.98)

---

### SMS 10 → EXCLUDE (OTP)

```
Input: "Use 458219 as your OTP for HDFC Bank Net Banking login. Valid for 5 mins."
```

**Step 1:**
- Rule "OTP": keyword check — "OTP" is in body → `keywordHit = true`
- Pattern check — `\bOTP\b` matches → `patternHit = true`
- Both hit → confidence = 0.97
- → `shouldExclude = true, reason = "OTP"`

**Steps 2–4 never run.**

**Result:** `ParsedResult(decision=EXCLUDE, excludeReason="OTP", transaction=null, confidence=0.97)`

---

### SMS 20 → EXCLUDE (UPI savings transfer)

```
Input: "Rs 1,200 debited from A/c XX4521 via UPI on 11-04-26.
        UPI/P2A/MOHAN-SHARMA@OKAXIS/Personal. UPI Ref: 240411887211."
```

**Step 1:**
- Rule "UPI_BANK_ACCOUNT": keyword "via UPI" found → `keywordHit = true`
- Pattern "via UPI" matches → `patternHit = true`
- Both hit → confidence = 0.97
- → `shouldExclude = true, reason = "UPI_BANK_ACCOUNT"`

**Result:** Excluded, no transaction extracted.

---

### SMS 21 → INCLUDE (refund — tricky case)

```
Input: "Refund of Rs 450.00 has been credited to your HDFC Card xx5678 from BIGBASKET
        on 12-04-26 against original txn dated 02-04-26."
```

**Step 1:**
- SAVINGS_ACCOUNT patterns check: "credited to your A/c" — **not** present. Body says "credited to your HDFC **Card**" not "A/c". Pattern does not match.
- All 14 rules pass.
- hasCreditCardSignal=true (no "Credit Card" literal but has "Card"), hasCardNumber=true (xx5678), hasSpendSignal: "credited" not in spend signals… but `hasCardNumber` is true.
- Wait — let me re-check the heuristic: `if (!hasCreditCardSignal && !hasCardNumber && !hasSpendSignal)`. Since `hasCardNumber = true`, the OR condition is false → not excluded by heuristic.
- → `shouldExclude = false`

**Step 2:**
- Amount: `Rs\.?\s*` matches "Rs 450.00" → `450.0`
- Type: "Refund" matches refundPattern → `REFUND`
- CardLastFour: "xx5678" → `"5678"`
- Date: "12-04-26" → `"2026-04-12"` (first date found)
- Merchant (refund path): "from BIGBASKET on" → `"BIGBASKET"`

**Result:** `INCLUDE`, type=`REFUND`, amount=450.0, merchant="BIGBASKET"

---

## 10. The ViewModel Filter Layer

After parsing, the UI in `SmsViewModel` stores all results and exposes a filtered list:

```kotlin
// Full results list
private val _allResults = MutableLiveData<List<ParsedResult>>()

// Current filter
private val _filter = MutableLiveData(FilterType.ALL)

// MediatorLiveData combines both — recomputes whenever either changes
val results = MediatorLiveData<List<ParsedResult>>().apply {
    addSource(_allResults) { value = applyFilter(it, _filter.value ?: FilterType.ALL) }
    addSource(_filter) { value = applyFilter(_allResults.value ?: emptyList(), it) }
}

private fun applyFilter(list: List<ParsedResult>, filter: FilterType) = when (filter) {
    FilterType.ALL      -> list
    FilterType.INCLUDED -> list.filter { it.decision == Decision.INCLUDE }
    FilterType.EXCLUDED -> list.filter { it.decision == Decision.EXCLUDE }
}
```

The three chips in the UI (`All`, `Included`, `Excluded`) call `viewModel.setFilter(FilterType.XXX)`, which triggers the MediatorLiveData recomputation without re-parsing.

---

## 11. Why This Design

| Decision | Reason |
|---|---|
| Exclusion before extraction | Avoids wasting cycles on OTPs and balance alerts; makes exclusion logic independently testable |
| Config-driven rules | Adding a bank or exclusion rule requires only a JSON edit, no recompile |
| Body-based bank detection (not sender ID) | Indian bank SMSes often share sender IDs across products; the body is more reliable |
| Co-branded resolution priority | Fintech cards (Jupiter, OneCard) name the product in the body but are issued by a bank the app needs to know |
| MediatorLiveData for filtering | Filtering is pure UI state — no need to re-parse; triggers instantly on chip tap |
| `loadForTest()` helper | `ParserConfig` uses Android `assets`, which isn't available in JVM unit tests; the helper bypasses this |
