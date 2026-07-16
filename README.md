# Bank SMS Parser — Android Native Kotlin

A native Android app that parses Indian bank SMS messages into structured credit-card transaction data.

---

## How to Run

### Prerequisites
- Android Studio (Hedgehog or newer) or command-line Gradle
- Android SDK 34
- Java 8+
- A device or emulator running Android API 24+

### Build and install
```bash
# Build debug APK
./gradlew assembleDebug

# Install on connected device/emulator
./gradlew installDebug
```

### Run unit tests

**Option A — Command line (all tests)**
```bash
./gradlew test
```

**Option B — Specific test class only**
```bash
./gradlew test --tests "com.nfc.androidassignment.SmsParserTest"
```

**Option C — Single test method**
```bash
./gradlew test --tests "com.nfc.androidassignment.SmsParserTest.credit card spend is included"
```

**Option D — Android Studio GUI**
1. Open `app/src/test/java/com/nfc/androidassignment/SmsParserTest.kt`
2. Click the green ▶ gutter icon next to a `@Test` method to run just that test
3. Click the green ▶ next to the class declaration to run all tests in the file
4. Use the **Run** tab at the bottom to see pass/fail and assertion messages

**Test report (HTML)**
```
app/build/reports/tests/testDebugUnitTest/index.html
```
Open this in a browser for a full visual report with pass/fail counts and failure stack traces.

**What the tests cover**

| Test | SMS | Expected |
|---|---|---|
| `credit card spend is included` | HDFC Swiggy INR 1,250 | INCLUDE, DEBIT, amount=1250, card=5678 |
| `debit card transaction is excluded` | HDFC Debit Card | EXCLUDE, reason=DEBIT_CARD |
| `otp message is excluded` | 458219 as your OTP | EXCLUDE, reason=OTP, confidence>0.85 |
| `upi savings account debit is excluded` | via UPI / UPI Ref | EXCLUDE, reason=UPI_BANK_ACCOUNT |
| `jupiter edge card resolves to federal bank` | Edge Federal Bank / Jupiter app | INCLUDE, bank=Federal Bank, card=4422 |
| `refund is included with refund type` | Refund...BIGBASKET | INCLUDE, REFUND, amount=450 |
| `foreign currency transaction has correct currency` | USD 49.99 NETFLIX | INCLUDE, currency=USD, amount=49.99 |
| `malformed sms is excluded with low confidence` | "Txn" (3 chars) | EXCLUDE, reason=MALFORMED_SMS, confidence<0.3 |
| `bobcard one resolves to bank of baroda` | BOBCARD One | bank=Bank of Baroda |
| `bill due alert is excluded` | bill of Rs 23,450.00 is due | EXCLUDE, reason=BILL_DUE |

**How the tests work without Android (JVM-only)**

`ParserConfig` normally loads `parser_config.json` from Android `assets/`, which requires a device or emulator. For JVM unit tests, a `loadForTest(data)` method lets you inject the config directly:

```kotlin
@Before
fun setup() {
    ParserConfig.loadForTest(
        ParserConfigData(
            banks = listOf(...),
            exclusionRules = listOf(...),
            // ...
        )
    )
}
```

This means the tests run in milliseconds on any machine with a JDK — no emulator needed.

**How to add a new test**

```kotlin
@Test
fun `your scenario description here`() {
    // 1. paste the SMS string
    val sms = "Your SMS text here..."

    // 2. parse it
    val result = SmsParser.parse(sms)

    // 3. assert the expected outcome
    assertEquals(Decision.INCLUDE, result.decision)          // or EXCLUDE
    assertEquals("REASON_CODE", result.excludeReason)       // if EXCLUDE
    assertEquals(1234.0, result.transaction?.amount)        // if INCLUDE
    assertEquals("1234", result.transaction?.cardLastFour)
    assertEquals("Merchant Name", result.transaction?.merchant)
    assertTrue(result.confidence > 0.8)
}
```

The test class is at:
```
app/src/test/java/com/nfc/androidassignment/SmsParserTest.kt
```

---

## Parsing Architecture

### Where the Kotlin parser lives
All parsing logic is in `app/src/main/java/com/nfc/androidassignment/parser/`:

| File | Responsibility |
|---|---|
| `ParserConfig.kt` | Loads `parser_config.json` from assets; singleton cache |
| `BankDetector.kt` | Resolves issuer bank from SMS **body** (handles co-branded cards) |
| `ExclusionClassifier.kt` | Iterates config exclusion rules; returns reason + confidence |
| `TransactionExtractor.kt` | Extracts amount, currency, merchant, date, card last-four, type |
| `ConfidenceScorer.kt` | Combines bank confidence + field completeness into 0.0–1.0 score |
| `SmsParser.kt` | Top-level orchestrator: `parseSms(List<String>): List<ParsedResult>` |

### Exclusion vs extraction separation
`ExclusionClassifier` runs first. If it returns `shouldExclude = true`, the pipeline stops immediately and no field extraction happens. Only after passing exclusion does `TransactionExtractor` run. This makes exclusion logic easy to audit independently.

### Bank detection
`BankDetector` reads the SMS **body**, not the sender ID. Co-branded/fintech cards are resolved via a priority map before generic bank keyword matching:

- `Jupiter` / `Edge Federal` → **Federal Bank**
- `BOBCARD One` → **Bank of Baroda**
- `OneCard` → **Federal Bank**
- `Slice` → North East Small Finance Bank

The generic bank keyword scan (HDFC Bank, ICICI Bank, Axis Bank, etc.) runs only if no co-branded pattern matches.

### Config lives in `assets/parser_config.json`
Adding a new bank requires only a new entry in the `banks` array — no code change:
```json
{
  "name": "New Bank",
  "bodyKeywords": ["New Bank", "NEWBANK"],
  "senderIds": ["NEWBNK"]
}
```

Adding a new exclusion rule:
```json
{
  "reason": "GIFT_CARD",
  "keywords": ["Gift Card", "gift card"],
  "patterns": ["Gift Card balance", "Gift card recharge"]
}
```

---

## Confidence Scoring

**EXCLUDE decisions**: confidence comes directly from `ExclusionClassifier`. If both a keyword and a pattern match, confidence = 0.97. Keyword-only match = 0.90. Pattern-only = 0.85.

**INCLUDE decisions**: confidence is a weighted blend:
- Bank detection confidence (0.4 weight): 0.95 if co-branded resolved, 0.90 if keyword matched, 0.30 if unknown
- Field completeness (0.6 weight): fraction of the 5 extractable fields (amount, currency, cardLastFour, merchant, date) successfully parsed

**What lowers confidence**:
- Unknown bank → bank score 0.30
- Missing fields (no date, no merchant, no card number)
- Minimum clamped to 0.30 to avoid false precision

**Malformed SMS handling**:
- SMS shorter than 20 chars → `MALFORMED_SMS`, confidence = 0.10
- Passes all exclusion rules but has no amount → `LOW_CONFIDENCE`, confidence = 0.40

---

## Samples Struggled With

**SMS 1** (`Sent Rs.450.00 From HDFC Bank A/C *4521 To BIGBASKET`): Ambiguous — the body says "From HDFC Bank A/C" (savings account), but "BLOCK CC" in the fraud warning text contains "CC". Added an explicit SAVINGS_ACCOUNT exclusion pattern for `"From .{bank} A/C"` rather than treating "CC" as a credit-card signal.

**SMS 8** (Jupiter/Edge Federal): The sender branding is "Jupiter app" but the card is issued by Federal Bank. Required co-branded resolution to run before the generic bank scan, otherwise HDFC/ICICI/Axis keywords in later SMSes could be confused.

**SMS 9** (BOBCARD One): "BOBCARD" appears before "Bank of Baroda" in the body. The co-branded map correctly routes BOBCARD → Bank of Baroda.

**SMS 17** (EMI conversion): The original spend (₹75,000 at CROMA) is mentioned, but the transaction is an EMI restructure, not a new spend. Excluded as `EMI_CONVERSION`. A false-positive here would double-count the spend.

**SMS 21** (Refund): "credited to your HDFC Card" had to be distinguished from "credited to your A/c" (savings account pattern). The SAVINGS_ACCOUNT pattern uses "A/c" exactly, not "Card".

---

## What I Would Do Differently With a Full Week

1. **Richer merchant normalisation**: strip noise words (PVT, LTD, IN, INDIA), map known merchant aliases (SWIGGY → Swiggy, BIGBASKET → BigBasket).
2. **Date parsing fallback**: handle more regional formats (e.g. `05 Apr 2026`, `Apr 5`).
3. **Confidence calibration**: measure precision/recall against a labelled set rather than estimating heuristically.
4. **Conflict resolution**: when an SMS matches multiple exclusion rules (e.g. UPI + Savings account), pick the most specific reason.
5. **Test coverage**: property-based tests with generated SMS variants to catch regex edge cases.
6. **Hidden-sample hardening**: avoid relying on specific merchant names or exact wording; prefer structural patterns (amount location, card-number format, keyword proximity).

---

## Production Android Design Note

### Runtime SMS permission flow
Use `READ_SMS` permission requested at runtime via `ActivityResultContracts.RequestPermission`. Show a rationale dialog before the system prompt explaining the privacy value ("We read SMS locally — nothing leaves your device"). If denied, fall back gracefully: disable auto-parse, let the user paste SMS manually.

**Google Play policy risk**: Play's SMS & Call Log policy requires a declaration form and restricts approval to specific categories (financial apps, backup apps). A credit-card optimisation app qualifies, but the review process takes weeks. Mitigate with: no server transmission of raw SMS, prominently disclosed local-only processing, and a privacy-first permissions request flow.

### Incremental parsing (avoiding full re-scan)
Persist the timestamp of the last parsed SMS in `SharedPreferences`. On each trigger, query `content://sms/inbox` with a `WHERE date > lastParsedTimestamp` clause. After processing, update the timestamp. This prevents re-parsing the entire inbox on every wake.

**Duplicate prevention**: store a set of `(date + amount + last4 + merchant)` hashes in a local Room database. Before inserting a parsed result, check for the hash. This catches duplicates that arrive via both SMS and notification.

### Background execution approach
For real-time notification within 30 seconds of SMS arrival:

**BroadcastReceiver on `SMS_RECEIVED`** is the only approach that can meet 30 seconds. It fires before the app process may be killed, gives roughly 10 seconds of synchronous execution in `onReceive`, and can launch a `JobIntentService` or coroutine for the remaining work. The parser is fast enough (< 5 ms per SMS) to run inline in `onReceive`.

**ContentObserver** on `content://sms` fires after the SMS is written to the provider. Latency is higher (1–5 seconds after arrival) and it does not fire when the app is not running.

**WorkManager** cannot guarantee 30-second latency. It is appropriate for bulk historical parsing (triggered once at install) but not for real-time alerting.

**Execution path for 30-second budget**:
1. `BroadcastReceiver.onReceive()` parses the SMS synchronously (< 5 ms)
2. Fires a `NotificationManagerCompat` notification immediately
3. Enqueues a `WorkManager` task for database write and deduplication

### OEM-specific background restrictions

**Xiaomi / MIUI / HyperOS**: MIUI restricts `BroadcastReceiver` for SMS in battery saver. Users must enable "Autostart" in Security → Manage apps, and grant "Background running" permission. In HyperOS, this is under "Battery → No restrictions". Without this, the receiver fires only when the app is in the foreground.

**Realme / ColorOS / OPPO**: Similar autostart mechanism. Also require the app to be excluded from the "Battery Optimisation" list. The `Intent` for the battery settings screen differs by OEM and must be handled with a try-catch fallback to the generic `ACTION_BATTERY_SAVER_MODE_SETTINGS`.

**Vivo / FuntouchOS**: `BroadcastReceiver` for SMS requires "Allow Background Activities" enabled in the App Manager. FuntouchOS 3+ also has an "i Manager" that aggressively kills receivers.

**OnePlus / OxygenOS**: Closer to AOSP. The SMS receiver fires reliably. Still affected by Android's standard Doze mode and App Standby bucket restrictions for apps unused for days.

**User experience for restricted devices**: At first launch, detect the device manufacturer and show a one-time prompt: "To get instant spending alerts, please allow this app to run in the background." Deep-link directly to the correct OEM settings screen where possible. Show a persistent notification when background access is restricted, so the user knows alerts may be delayed.

### Privacy and local processing
The parser runs entirely on-device. No SMS content is transmitted to any server. The Room database storing parsed transactions is private to the app (not accessible to other apps). Users should be shown an in-app privacy disclosure explaining exactly what is stored and how to delete it.

---

## AI Tool Usage

**Tools used**: Claude Code (Anthropic), used throughout.

**What worked well**:
- Generating the initial parser skeleton and exclusion rule structure
- Drafting regex patterns for amount, date, and card-number extraction
- Structuring the config-driven design with JSON externally

**What failed or needed correction**:
- Initial regex used `{2,40?}` (invalid syntax) — fixed to `{2,40}`
- First SAVINGS_ACCOUNT exclusion rules were too aggressive, incorrectly excluding refund SMS 21 — restructured rule ordering and patterns
- Co-branded card detection initially used body keywords only, missing the priority-over-generic-scan requirement

**What AI wrote**: parser skeleton, config JSON structure, all layout XML, ViewModel/adapter boilerplate

**What I verified/rewrote manually**:
- All 25 SMS samples traced through the parser logic to verify INCLUDE/EXCLUDE decisions
- Confidence scoring weights validated against expected behaviour
- Co-branded bank map verified against real fintech card issuer relationships
- Regex patterns tested individually for edge cases (amounts with commas, date formats, foreign currency symbols)
