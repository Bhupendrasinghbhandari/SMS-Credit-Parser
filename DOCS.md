# Project Documentation Index

All documents for the Bank SMS Parser — Android Native Kotlin project.

---

## In This Repository

| Document | Purpose | Audience |
|---|---|---|
| [README.md](README.md) | How to run, architecture overview, confidence model, trade-offs, production design, AI usage | Evaluator / anyone running the project |
| [PARSING_EXPLAINED.md](PARSING_EXPLAINED.md) | Deep dive into every parser step — data models, regex logic, end-to-end SMS traces, design rationale | Personal reference / interview prep |
| [EVALUATION_ANSWERS.md](EVALUATION_ANSWERS.md) | Maps each of the 7 evaluation criteria to a direct answer + code file:line evidence | Interview preparation / self-audit |
| [DOCS.md](DOCS.md) | This file — index of all project documents | Navigation |

---

## Key Source Files

| File | What it does |
|---|---|
| `app/src/main/java/.../parser/SmsParser.kt` | Entry point — 4-step pipeline orchestrator |
| `app/src/main/java/.../parser/ExclusionClassifier.kt` | Gate 1 — 14-rule config-driven exclusion engine |
| `app/src/main/java/.../parser/TransactionExtractor.kt` | Gate 2 — amount, currency, card, date, merchant, type |
| `app/src/main/java/.../parser/BankDetector.kt` | Gate 3 — co-branded + generic bank resolution |
| `app/src/main/java/.../parser/ConfidenceScorer.kt` | Gate 4 — weighted confidence formula |
| `app/src/main/java/.../parser/ParserConfig.kt` | Singleton config loader + `loadForTest()` for JVM tests |
| `app/src/main/assets/parser_config.json` | Banks, exclusion rules, currency patterns, blacklists |
| `app/src/main/assets/samples.json` | 25 SMS samples (INCLUDE/EXCLUDE mix) |
| `app/src/test/.../SmsParserTest.kt` | 10 unit tests covering all 8 required scenarios + 2 bonus |
| `app/src/main/java/.../ui/SmsViewModel.kt` | Parses samples on load, exposes LiveData + filter |
| `app/src/main/java/.../ui/SmsAdapter.kt` | RecyclerView adapter — included/excluded row rendering |
| `app/src/main/java/.../ui/DetailBottomSheet.kt` | Tap-to-expand detail modal |
| `app/src/main/java/.../MainActivity.kt` | Host activity — edge-to-edge, stats header, filter chips |

---

## External References

| Resource | URL |
|---|---|
| GitHub Repository | https://github.com/Bhupendrasinghbhandari/SMS-Credit-Parser |
| Assignment Brief | (shared by recruiter) |

---

## Quick Command Reference

```bash
# Build
./gradlew assembleDebug

# Install on device
./gradlew installDebug

# Run all unit tests
./gradlew test

# Run only parser tests
./gradlew test --tests "com.nfc.androidassignment.SmsParserTest"

# Open HTML test report
start app/build/reports/tests/testDebugUnitTest/index.html
```
