# Evaluation Criteria — Answers & Code Evidence

This document maps each of the 7 evaluation criteria to a direct answer, the design decision behind it, and the exact file/line where it is implemented.

---

## 1. Filter Recall
**What they test:** Did you correctly exclude messages that are not credit-card spends? False positives (including a non-CC SMS) are scored worse than false negatives.

### Answer

The parser is deliberately built exclusion-first. `ExclusionClassifier` runs as **Step 1** and exits the entire pipeline the moment any rule matches — no extraction ever happens on an excluded SMS.

There are **three layers** of exclusion:

**Layer 1 — 14 named rules in config (covers every required category)**

| Rule | Category from requirements |
|---|---|
| `OTP` | OTP |
| `DEBIT_CARD` | debit-card spends |
| `UPI_BANK_ACCOUNT` | UPI spends from savings/current accounts |
| `BALANCE_ALERT` | account balance alerts |
| `SAVINGS_ACCOUNT` | salary credits, bank-to-bank transfers |
| `BILL_DUE` | bill due alerts |
| `CARD_PAYMENT` | card payment receipts |
| `OFFER` | offers |
| `DECLINED` | declined transactions |
| `FUTURE_AUTO_DEBIT` | upcoming/future debits |
| `FEE_OR_CHARGE` | fees / finance charges |
| `INSURANCE` | insurance debits |
| `INVESTMENT` | investment debits (SIP, mutual fund) |
| `EMI_CONVERSION` | not a new spend — EMI restructuring |

Each rule has **keywords** (fast literal check) and **patterns** (regex for structural matching). If both hit, confidence is 0.97. Keyword-only = 0.90. Pattern-only = 0.85.

**Layer 2 — Heuristic fallback** (`ExclusionClassifier.kt:38–44`)

After all 14 rules pass, a final gate checks that the SMS has at least one of:
- A credit-card keyword (`"Credit Card"`, `"Card ending"`, `"Avl Limit"`, etc.)
- A card-number pattern (`xx5678`, `*5678`, `ending in 9907`)
- A spend signal (`spent`, `spend`, `debited`, `debit`, `purchase`, `used`, `charged`)

If **none** of these are present the SMS is excluded as `LOW_CONFIDENCE` (0.6). This catches random non-financial SMSes that don't match any specific rule.

**Layer 3 — No-amount guard** (`SmsParser.kt:42–49`)

Even after passing exclusion, if no amount can be extracted the result is excluded as `LOW_CONFIDENCE` (0.4). A transaction with no amount is not actionable.

### Key code locations

| What | File | Line(s) |
|---|---|---|
| Rule evaluation loop | `parser/ExclusionClassifier.kt` | 14–34 |
| Confidence assignment (0.97/0.90/0.85) | `parser/ExclusionClassifier.kt` | 28–32 |
| Heuristic fallback | `parser/ExclusionClassifier.kt` | 38–44 |
| Exclusion-first pipeline order | `parser/SmsParser.kt` | 24–33 |
| No-amount fallback | `parser/SmsParser.kt` | 42–49 |
| All 14 rules defined | `assets/parser_config.json` | 49–130 |

### Honest gap

The `SAVINGS_ACCOUNT` rule uses a negative lookahead (`debited from A/c (?!.*Credit Card)`). This correctly protects refund SMS 21 ("credited to your HDFC **Card**" vs "credited to your A/c"). SMS 23 (insurance) also matches `debited from A/c` and would be excluded as `SAVINGS_ACCOUNT` rather than `INSURANCE` — the decision (EXCLUDE) is still correct, only the reason code differs.

---

## 2. Bank Attribution Accuracy
**What they test:** Can you correctly identify the issuer bank, especially for fintech/co-branded cards? Sender branding must not override issuer bank.

### Answer

`BankDetector.detect(sms)` reads the **SMS body**, never the sender ID. Two-tier resolution:

**Tier 1 — Co-branded priority map** (`BankDetector.kt:6–20`)

Runs before the generic keyword scan. Maps fintech/product names to their actual issuing banks:

```
Jupiter | Edge Federal  →  Federal Bank        (confidence 0.95)
BOBCARD One | BOBCARD   →  Bank of Baroda      (confidence 0.95)
OneCard                 →  Federal Bank        (confidence 0.95)
Slice                   →  North East Small Finance Bank
Fi Money | Fi Bank      →  Federal Bank        (confidence 0.95)
Niyo                    →  Equitas Small Finance Bank
```

SMS 8 body contains both "Edge Federal" and "Jupiter" — co-branded scan catches "Edge Federal" first and returns `Federal Bank`, skipping the generic scan entirely.

SMS 9 body contains "BOBCARD One" — co-branded scan returns `Bank of Baroda` before the generic bank keyword scan would find "BOBCARD" in the banks config array.

**Tier 2 — Generic body keyword scan** (`BankDetector.kt:22–30`)

Runs only if no co-branded match. Iterates `banks[].bodyKeywords` from config. Returns `(bankName, 0.90)`.

**Why body over sender ID?** Multiple products from the same bank share sender IDs. Federal Bank (Jupiter, OneCard, Fi) would be ambiguous if you matched only on sender. The body contains the product name which maps cleanly to the issuer.

### Key code locations

| What | File | Line(s) |
|---|---|---|
| Co-branded map definition | `parser/BankDetector.kt` | 6–13 |
| Co-branded resolution (runs first) | `parser/BankDetector.kt` | 15–21 |
| Generic keyword scan | `parser/BankDetector.kt` | 23–30 |
| Unknown bank fallback | `parser/BankDetector.kt` | 32 |
| Bank configs in JSON | `assets/parser_config.json` | 2–48 |
| Jupiter test | `SmsParserTest.kt` | 66–73 |
| BOBCARD test | `SmsParserTest.kt` | 106–111 |

---

## 3. Kotlin / Native Android Ability
**What they test:** Can you build native Android logic and expose it cleanly?

### Answer

The entire parser is written in Kotlin with no third-party parsing libraries. Architecture is a chain of single-responsibility Kotlin objects:

```
SmsParser          ← orchestrator, entry point
 ├── ExclusionClassifier   ← gatekeeper
 ├── TransactionExtractor  ← field extraction
 ├── BankDetector          ← bank resolution
 └── ConfidenceScorer      ← scoring
```

Each object has a single public function with a clear input/output type. `SmsParser.parseSms(List<String>): List<ParsedResult>` is the boundary — it accepts any list of strings and returns structured data.

The data models are plain Kotlin `data class`es (`Decision`, `Transaction`, `ParsedResult`, `TransactionType`) — serializable to JSON via Gson without annotation boilerplate, which is the standard bridge format for a native module.

**What's missing: the React Native bridge layer.** The assignment requires a `ReactContextBaseJavaModule` wrapper in Kotlin that:
- Exposes `parseSms(samples: ReadableArray, promise: Promise)` as a `@ReactMethod`
- Calls `SmsParser.parseSms()` on a background thread
- Resolves the promise with the JSON-serialised `List<ParsedResult>`

The parser architecture is already structured to make this a thin wrapper — the bridge would be ~40 lines of Kotlin wrapping the existing entry point.

### Key code locations

| What | File | Line(s) |
|---|---|---|
| Pipeline orchestrator | `parser/SmsParser.kt` | 12–71 |
| Public entry point | `parser/SmsParser.kt` | 10 |
| Data models | `model/Models.kt` | 1–23 |
| Config singleton (bridge-safe) | `parser/ParserConfig.kt` | 33–49 |
| ViewModel (calls parseSms) | `ui/SmsViewModel.kt` | 76 |

---

## 4. Architecture Extensibility
**What they test:** Can a new bank or rule be added without rewriting the parser?

### Answer

**Adding a new bank — zero code changes.** Edit `parser_config.json` only:

```json
{
  "name": "Canara Bank",
  "bodyKeywords": ["Canara Bank", "CANARA"],
  "senderIds": ["CANBNK"]
}
```

**Adding a new exclusion rule — zero code changes.** Edit `parser_config.json` only:

```json
{
  "reason": "GIFT_CARD",
  "keywords": ["Gift Card", "gift card"],
  "patterns": ["Gift Card balance", "Gift card recharge"]
}
```

**Adding a new co-branded card** — one line in `BankDetector.cobrandedMap`:
```kotlin
Pair(Regex("Scapia", RegexOption.IGNORE_CASE), "Federal Bank"),
```

**Adding a new currency** — one line in `parser_config.json`:
```json
{"symbol": "GBP", "pattern": "GBP\\s*([0-9,]+\\.?[0-9]*)"}
```

This works because `ParserConfig.kt` uses Gson to deserialize `parser_config.json` into `ParserConfigData` data classes at runtime. The parser code loops over these lists — it never references any bank name or rule string directly.

### Key code locations

| What | File | Line(s) |
|---|---|---|
| Config deserialization | `parser/ParserConfig.kt` | 36–41 |
| Rule loop (data-driven) | `parser/ExclusionClassifier.kt` | 14–34 |
| Bank keyword loop (data-driven) | `parser/BankDetector.kt` | 23–30 |
| Currency pattern loop (data-driven) | `parser/TransactionExtractor.kt` | 34–39 |
| Adding a bank example in README | `README.md` | ~65 |

---

## 5. Conservative Reasoning
**What they test:** Does your parser behave safely when unsure? Does it fail safe rather than guess?

### Answer

The parser has four explicit "when in doubt, exclude" gates, each with calibrated low confidence:

**Gate 1 — Too short to parse** (`SmsParser.kt:13`)
```kotlin
if (sms.isBlank() || sms.length < 20) → EXCLUDE, reason="MALFORMED_SMS", confidence=0.1
```
Confidence 0.1 = near-certain this is useless.

**Gate 2 — Matches an exclusion rule** (`SmsParser.kt:25–32`)
```kotlin
if (exclusion.shouldExclude) → EXCLUDE, reason=exclusion.reason, confidence=0.85–0.97
```
Confidence range reflects how many signals matched.

**Gate 3 — No spend/credit-card signal (heuristic)** (`ExclusionClassifier.kt:42–44`)
```kotlin
if (!hasCreditCardSignal && !hasCardNumber && !hasSpendSignal) → EXCLUDE, reason="LOW_CONFIDENCE", confidence=0.6
```
Lower confidence (0.6) because this is a structural guess, not a matched rule.

**Gate 4 — Passes exclusion but no amount extracted** (`SmsParser.kt:42–49`)
```kotlin
if (extraction.amount == null) → EXCLUDE, reason="LOW_CONFIDENCE", confidence=0.4
```
A transaction without an amount is not useful, but the SMS might have been a valid one with an unusual format — hence 0.4, not 0.1.

**Additional conservative choices:**
- INCLUDE confidence is capped at 0.98 (`ConfidenceScorer.kt:19`) — the parser never claims certainty
- Unknown bank → `bankConfidence=0.30`, which drags the INCLUDE confidence down significantly
- Type defaults to `DEBIT` when ambiguous (`SmsParser.kt:58`) — safer than guessing CREDIT

### Key code locations

| What | File | Line(s) |
|---|---|---|
| Malformed guard | `parser/SmsParser.kt` | 13–21 |
| Exclusion-first exit | `parser/SmsParser.kt` | 24–33 |
| No-amount exit | `parser/SmsParser.kt` | 42–49 |
| INCLUDE confidence cap | `parser/ConfidenceScorer.kt` | 19 |
| Heuristic fallback | `parser/ExclusionClassifier.kt` | 42–44 |
| Unknown bank penalty | `parser/BankDetector.kt` | 32 |

---

## 6. Testing Discipline
**What they test:** Are the core parser behaviours covered by unit tests?

### Answer

10 test cases in `SmsParserTest.kt`, covering all 8 required scenarios plus 2 bonus cases:

| # | Test name | Covers |
|---|---|---|
| 1 | `credit card spend is included` | INCLUDE decision, amount, card extraction, confidence threshold |
| 2 | `debit card transaction is excluded` | DEBIT_CARD exclusion rule, null transaction |
| 3 | `otp message is excluded` | OTP rule, confidence > 0.85 |
| 4 | `upi savings account debit is excluded` | UPI_BANK_ACCOUNT rule |
| 5 | `jupiter edge card resolves to federal bank` | Co-branded bank attribution, card extraction |
| 6 | `refund is included with refund type` | REFUND type detection, amount |
| 7 | `foreign currency transaction has correct currency` | USD detection, amount with decimal |
| 8 | `malformed sms is excluded with low confidence` | Length guard, confidence < 0.3 |
| B1 | `bobcard one resolves to bank of baroda` | Co-branded map (second co-branded case) |
| B2 | `bill due alert is excluded` | BILL_DUE rule |

**How JVM tests work without Android:**

`ParserConfig` normally reads from Android `assets/`. The `loadForTest(data: ParserConfigData)` method (`ParserConfig.kt:46–48`) accepts the config directly, bypassing `Context`. The `@Before` `setup()` method calls this before every test.

```kotlin
@Before
fun setup() {
    ParserConfig.loadForTest(ParserConfigData(...))  // no Android context needed
}
```

Tests run on any JDK in milliseconds — no emulator, no device.

**How to run:**
```bash
# All parser tests
./gradlew test --tests "com.nfc.androidassignment.SmsParserTest"

# Single test
./gradlew test --tests "com.nfc.androidassignment.SmsParserTest.credit card spend is included"

# HTML report
open app/build/reports/tests/testDebugUnitTest/index.html
```

### Key code locations

| What | File | Line(s) |
|---|---|---|
| All 10 test cases | `test/.../SmsParserTest.kt` | 24–121 |
| Config injection helper | `test/.../SmsParserTest.kt` | 123–171 |
| `loadForTest` method | `parser/ParserConfig.kt` | 46–48 |
| Test run instructions | `README.md` | "Run unit tests" section |

---

## 7. Communication and Ownership
**What they test:** Can you explain your trade-offs, gaps, and design decisions clearly?

### Answer

**Design decisions I can defend:**

1. **Exclusion before extraction** — Extraction has a cost (6+ regex operations). If the SMS is an OTP, there's no point running them. More importantly, it means exclusion logic can be tested and audited independently of extraction. A false positive in extraction doesn't matter if exclusion already caught the SMS.

2. **Config-driven rules over code** — A bank SMS parser that has 9 banks hardcoded in Kotlin is fragile. When IndusInd updates their SMS template, you open Kotlin, edit a regex, rebuild, and redeploy. With JSON config, you update a file and ship a hotfix. The parser logic (loop over rules, apply, score) stays unchanged.

3. **Body-based bank detection** — Indian banks share sender IDs across products. `-HDFCBK-` is used for HDFC Bank, HDFC Credit Card, HDFC Millennia, HDFC Regalia, and partner-branded products. Sender ID alone cannot distinguish them. The SMS body always contains the product name.

4. **Co-branded map runs before generic scan** — If you run generic scan first, "Jupiter" would match the generic "Federal Bank" keyword anyway (it's in `bodyKeywords`). But BOBCARD would not match any `bodyKeywords` string because "BOBCARD" appears in `bodyKeywords` but "BOBCARD One" needs to be mapped specifically. The priority map makes the attribution intent explicit and auditable.

5. **`loadForTest()` instead of reflection** — An earlier implementation used `field.isAccessible = true` reflection to inject config in tests. This breaks with ProGuard/R8 obfuscation and is fragile across JDK versions. The explicit `loadForTest()` method is documented, intentional, and survives any build configuration.

**Gaps I acknowledge:**

| Gap | Impact | Status |
|---|---|---|
| No React Native bridge | Critical — evaluator may run `yarn android` and fail | Not implemented |
| ₹ Unicode rupee symbol was missing | Hidden samples may use ₹ instead of Rs | Fixed in this session |
| `"used"` / `"charged"` missing from spend heuristic | SMS like "Card used for Rs X" might be excluded | Fixed in this session |
| Date formats beyond dd-MMM-yy and dd-MM-yyyy | Some banks use `05 Apr 2026` or `Apr 5` | Known, not fixed |
| Merchant normalisation | "SWIGGY", "SWIGGY INSTAMAR", "Swiggy" are treated as different | Noted in README |

**Documents for reference:**
- `README.md` — architecture, confidence scoring, struggled samples, production design, AI usage
- `PARSING_EXPLAINED.md` — line-by-line walkthrough of every parser step with traced examples
- `EVALUATION_ANSWERS.md` — this document
