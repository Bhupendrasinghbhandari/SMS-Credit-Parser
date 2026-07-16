package com.nfc.androidassignment

import com.nfc.androidassignment.model.Decision
import com.nfc.androidassignment.model.TransactionType
import com.nfc.androidassignment.parser.BankConfig
import com.nfc.androidassignment.parser.BankDetector
import com.nfc.androidassignment.parser.CurrencyPattern
import com.nfc.androidassignment.parser.ExclusionRule
import com.nfc.androidassignment.parser.ParserConfig
import com.nfc.androidassignment.parser.ParserConfigData
import com.nfc.androidassignment.parser.SmsParser
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

class SmsParserTest {

    @Before
    fun setup() {
        injectTestConfig()
    }

    // 1. Clear credit-card spend — INCLUDE, DEBIT
    @Test
    fun `credit card spend is included`() {
        val sms = "INR 1,250.00 spent on HDFC Bank Credit Card xx5678 at SWIGGY on 03-04-2026. Avl Limit: INR 1,45,300.00."
        val result = SmsParser.parse(sms)
        assertEquals(Decision.INCLUDE, result.decision)
        assertNull(result.excludeReason)
        assertEquals(TransactionType.DEBIT, result.transaction?.type)
        assertEquals(1250.0, result.transaction?.amount)
        assertEquals("5678", result.transaction?.cardLastFour)
        assertTrue(result.confidence > 0.7)
    }

    // 2. Debit card transaction — EXCLUDE
    @Test
    fun `debit card transaction is excluded`() {
        val sms = "Transaction Alert: Rs. 500.00 debited from your HDFC Bank Debit Card ending 1234 at SWIGGY on 06-04-26."
        val result = SmsParser.parse(sms)
        assertEquals(Decision.EXCLUDE, result.decision)
        assertEquals("DEBIT_CARD", result.excludeReason)
        assertNull(result.transaction)
    }

    // 3. OTP — EXCLUDE
    @Test
    fun `otp message is excluded`() {
        val sms = "Use 458219 as your OTP for HDFC Bank Net Banking login. Valid for 5 mins. Do NOT share with anyone."
        val result = SmsParser.parse(sms)
        assertEquals(Decision.EXCLUDE, result.decision)
        assertEquals("OTP", result.excludeReason)
        assertTrue(result.confidence > 0.85)
    }

    // 4. UPI savings-account debit — EXCLUDE
    @Test
    fun `upi savings account debit is excluded`() {
        val sms = "Rs 1,200 debited from A/c XX4521 via UPI on 11-04-26. UPI/P2A/MOHAN-SHARMA@OKAXIS/Personal. UPI Ref: 240411887211."
        val result = SmsParser.parse(sms)
        assertEquals(Decision.EXCLUDE, result.decision)
        assertEquals("UPI_BANK_ACCOUNT", result.excludeReason)
    }

    // 5. Fintech co-branded — issuer must be Federal Bank, not Jupiter
    @Test
    fun `jupiter edge card resolves to federal bank`() {
        val sms = "Hey there, you've spent Rs 1836.00 to HOSPITALITY PVT DELHI IN on your Edge Federal Bank Credit Card ending 4422 on 07-04-2026. Tap to view your transactions in the Jupiter app."
        val result = SmsParser.parse(sms)
        assertEquals(Decision.INCLUDE, result.decision)
        assertEquals("Federal Bank", result.transaction?.bank)
        assertEquals("4422", result.transaction?.cardLastFour)
    }

    // 6. Refund — INCLUDE, REFUND type
    @Test
    fun `refund is included with refund type`() {
        val sms = "Refund of Rs 450.00 has been credited to your HDFC Card xx5678 from BIGBASKET on 12-04-26 against original txn dated 02-04-26."
        val result = SmsParser.parse(sms)
        assertEquals(Decision.INCLUDE, result.decision)
        assertEquals(TransactionType.REFUND, result.transaction?.type)
        assertEquals(450.0, result.transaction?.amount)
    }

    // 7. Foreign currency — INCLUDE, currency=USD
    @Test
    fun `foreign currency transaction has correct currency`() {
        val sms = "USD 49.99 spent on your Axis Bank Card XX9876 at NETFLIX.COM/US on 13-APR-26. Foreign currency markup of 3.5% will be applied."
        val result = SmsParser.parse(sms)
        assertEquals(Decision.INCLUDE, result.decision)
        assertEquals("USD", result.transaction?.currency)
        assertEquals(49.99, result.transaction?.amount ?: 0.0, 0.001)
    }

    // 8. Malformed SMS — EXCLUDE, MALFORMED_SMS, low confidence
    @Test
    fun `malformed sms is excluded with low confidence`() {
        val sms = "Txn"
        val result = SmsParser.parse(sms)
        assertEquals(Decision.EXCLUDE, result.decision)
        assertEquals("MALFORMED_SMS", result.excludeReason)
        assertTrue(result.confidence < 0.3)
    }

    // Bonus: BOBCARD One resolves to Bank of Baroda
    @Test
    fun `bobcard one resolves to bank of baroda`() {
        val sms = "You've spent Rs. 849.00 at Blackwater Coffee, Gurgaon with your BOBCARD One Credit Card ending in XX9907 on 08-04-2026."
        val (bank, _) = BankDetector.detect(sms)
        assertEquals("Bank of Baroda", bank)
    }

    // Bonus: bill due is excluded
    @Test
    fun `bill due alert is excluded`() {
        val sms = "Your HDFC Bank Credit Card xx5678 bill of Rs 23,450.00 is due on 15-04-26. View your bill at hdfcbank.com/billview."
        val result = SmsParser.parse(sms)
        assertEquals(Decision.EXCLUDE, result.decision)
        assertEquals("BILL_DUE", result.excludeReason)
    }
}

private fun injectTestConfig() {
    ParserConfig.loadForTest(
        ParserConfigData(
            banks = listOf(
                BankConfig("HDFC Bank", listOf("HDFC Bank", "HDFC bank", "hdfcbank"), listOf("HDFCBK")),
                BankConfig("ICICI Bank", listOf("ICICI Bank"), listOf("ICICIB")),
                BankConfig("Axis Bank", listOf("Axis Bank", "AXIS BANK"), listOf("AXISBK")),
                BankConfig("SBI", listOf("SBI Credit Card", "State Bank"), listOf("SBIINB")),
                BankConfig("YES Bank", listOf("YES BANK", "Yes Bank"), listOf("YESBNK")),
                BankConfig("Federal Bank", listOf("Federal Bank", "Edge Federal", "Jupiter"), listOf("FEDBK")),
                BankConfig("Bank of Baroda", listOf("BOBCARD", "Bank of Baroda"), listOf("BOBCRD"))
            ),
            exclusionRules = listOf(
                ExclusionRule("OTP", listOf("OTP"), listOf("\\bOTP\\b", "\\d{4,8}\\s+as\\s+your\\s+OTP")),
                ExclusionRule("DEBIT_CARD", listOf("Debit Card", "debit card"), listOf("Debit Card ending")),
                ExclusionRule("UPI_BANK_ACCOUNT", listOf("via UPI", "UPI Ref", "UPI/"), listOf("via UPI", "UPI Ref:", "UPI/P2A", "UPI/P2P")),
                ExclusionRule("BALANCE_ALERT", listOf(), listOf("Avl Bal in your A/C", "Avl Bal in your A/c")),
                ExclusionRule("SAVINGS_ACCOUNT", listOf("SALARY-"), listOf(
                    "credited to your A/c",
                    "credited to your A/C",
                    "SALARY-",
                    "From HDFC Bank A/C",
                    "From ICICI Bank A/C",
                    "Sent .{0,20} From .{0,20} Bank A/C",
                    "debited from A/c (?!.*Credit Card)(?!.*Debit Card)"
                )),
                ExclusionRule("BILL_DUE", listOf(), listOf("bill of .{1,30} is due on", "payment due", "Bill Due")),
                ExclusionRule("OFFER", listOf("T&C apply"), listOf("flat \\d+%", "extra \\d+% cashback", "T&C apply", "Get flat")),
                ExclusionRule("FUTURE_AUTO_DEBIT", listOf("will be auto debited", "E-Mandate"), listOf("will be auto debited")),
                ExclusionRule("DECLINED", listOf("Declined", "declined"), listOf("Transaction Declined", "was declined")),
                ExclusionRule("INVESTMENT", listOf("SIP", "folio"), listOf("SIP of", "Large Cap Fund")),
                ExclusionRule("EMI_CONVERSION", listOf("converted to EMI"), listOf("converted to EMI")),
                ExclusionRule("FEE_OR_CHARGE", listOf("Finance charge"), listOf("Finance charge of")),
                ExclusionRule("CARD_PAYMENT", listOf("received towards"), listOf("received towards your .{1,30} Credit Card")),
                ExclusionRule("INSURANCE", listOf("Life Insurance"), listOf("Insurance Policy", "Life Insurance", "Premium of .{1,30} debited from A/c"))
            ),
            currencyPatterns = listOf(
                CurrencyPattern("USD", "USD\\s*([0-9,]+\\.?[0-9]*)"),
                CurrencyPattern("EUR", "EUR\\s*([0-9,]+\\.?[0-9]*)"),
                CurrencyPattern("AED", "AED\\s*([0-9,]+\\.?[0-9]*)"),
                CurrencyPattern("INR", "INR\\s*([0-9,]+\\.?[0-9]*)"),
                CurrencyPattern("INR", "Rs\\.?\\s*([0-9,]+\\.?[0-9]*)")
            ),
            creditCardKeywords = listOf("Credit Card", "credit card", "Card ending", "Card no.", "Available Limit", "Avl Limit", "Avl Lmt"),
            refundKeywords = listOf("Refund", "refund", "reversal"),
            merchantBlacklist = listOf("UPI", "NEFT", "IMPS", "Ref", "A/c", "your")
        )
    )
}
