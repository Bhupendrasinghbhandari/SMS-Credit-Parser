package com.nfc.androidassignment.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.LiveData
import androidx.lifecycle.MediatorLiveData
import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.viewModelScope
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import com.nfc.androidassignment.model.Decision
import com.nfc.androidassignment.model.ParsedResult
import com.nfc.androidassignment.parser.ParserConfig
import com.nfc.androidassignment.parser.SmsParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class FilterType { ALL, INCLUDED, EXCLUDED }

data class SummaryStats(
    val includedCount: Int,
    val excludedCount: Int,
    val totalCount: Int,
    val totalInrDebit: Double,
    val totalInrCredit: Double,
    val topExclusions: List<Pair<String, Int>>
)

private data class SampleEntry(val id: Int, val text: String)

class SmsViewModel(app: Application) : AndroidViewModel(app) {

    private val _allResults = MutableLiveData<List<ParsedResult>>(emptyList())
    private val _filterType = MutableLiveData(FilterType.ALL)
    val filterType: LiveData<FilterType> = _filterType

    private val _isLoading = MutableLiveData(true)
    val isLoading: LiveData<Boolean> = _isLoading

    private val _error = MutableLiveData<String?>(null)
    val error: LiveData<String?> = _error

    val results: LiveData<List<ParsedResult>> = MediatorLiveData<List<ParsedResult>>().apply {
        addSource(_allResults) { value = applyFilter(it, _filterType.value ?: FilterType.ALL) }
        addSource(_filterType) { value = applyFilter(_allResults.value ?: emptyList(), it) }
    }

    val stats: LiveData<SummaryStats> = MediatorLiveData<SummaryStats>().apply {
        addSource(_allResults) { value = computeStats(it) }
    }

    init {
        loadAndParse()
    }

    private fun applyFilter(results: List<ParsedResult>, filter: FilterType) = when (filter) {
        FilterType.ALL -> results
        FilterType.INCLUDED -> results.filter { it.decision == Decision.INCLUDE }
        FilterType.EXCLUDED -> results.filter { it.decision == Decision.EXCLUDE }
    }

    fun setFilter(filter: FilterType) {
        _filterType.value = filter
    }

    private fun loadAndParse() {
        viewModelScope.launch {
            try {
                val parsed = withContext(Dispatchers.IO) {
                    val ctx = getApplication<Application>()
                    ParserConfig.load(ctx)
                    val json = ctx.assets.open("samples.json").bufferedReader().readText()
                    val type = object : TypeToken<List<SampleEntry>>() {}.type
                    val samples: List<SampleEntry> = Gson().fromJson(json, type)
                    SmsParser.parseSms(samples.map { it.text })
                }
                _allResults.value = parsed
            } catch (e: Exception) {
                _error.value = e.message
            } finally {
                _isLoading.value = false
            }
        }
    }

    private fun computeStats(results: List<ParsedResult>): SummaryStats {
        val included = results.filter { it.decision == Decision.INCLUDE }
        val excluded = results.filter { it.decision == Decision.EXCLUDE }

        val totalDebit = included
            .filter { it.transaction?.currency == "INR" && it.transaction.type.name == "DEBIT" }
            .sumOf { it.transaction!!.amount }

        val totalCredit = included
            .filter { it.transaction?.currency == "INR" && it.transaction.type.name != "DEBIT" }
            .sumOf { it.transaction!!.amount }

        val topExclusions = excluded
            .groupBy { it.excludeReason ?: "UNKNOWN" }
            .map { Pair(it.key, it.value.size) }
            .sortedByDescending { it.second }
            .take(3)

        return SummaryStats(
            includedCount = included.size,
            excludedCount = excluded.size,
            totalCount = results.size,
            totalInrDebit = totalDebit,
            totalInrCredit = totalCredit,
            topExclusions = topExclusions
        )
    }
}
