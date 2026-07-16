package com.nfc.androidassignment.parser

import android.content.Context
import com.google.gson.Gson
import com.google.gson.annotations.SerializedName

data class BankConfig(
    val name: String,
    val bodyKeywords: List<String>,
    val senderIds: List<String>
)

data class ExclusionRule(
    val reason: String,
    val keywords: List<String>,
    val patterns: List<String>
)

data class CurrencyPattern(
    val symbol: String,
    val pattern: String
)

data class ParserConfigData(
    val banks: List<BankConfig>,
    val exclusionRules: List<ExclusionRule>,
    val currencyPatterns: List<CurrencyPattern>,
    val creditCardKeywords: List<String>,
    val refundKeywords: List<String>,
    val merchantBlacklist: List<String>
)

object ParserConfig {
    private var config: ParserConfigData? = null

    fun load(context: Context): ParserConfigData {
        if (config != null) return config!!
        val json = context.assets.open("parser_config.json").bufferedReader().readText()
        config = Gson().fromJson(json, ParserConfigData::class.java)
        return config!!
    }

    fun get(): ParserConfigData = config ?: error("ParserConfig not loaded")

    /** Sets config directly — for JVM unit tests that cannot access Android assets. */
    fun loadForTest(data: ParserConfigData) {
        config = data
    }
}
