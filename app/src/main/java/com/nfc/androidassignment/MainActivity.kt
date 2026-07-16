package com.nfc.androidassignment

import android.os.Bundle
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.viewModels
import androidx.appcompat.app.AppCompatActivity
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updateLayoutParams
import androidx.core.view.updatePadding
import androidx.recyclerview.widget.LinearLayoutManager
import com.nfc.androidassignment.databinding.ActivityMainBinding
import com.nfc.androidassignment.ui.DetailBottomSheet
import com.nfc.androidassignment.ui.FilterType
import com.nfc.androidassignment.ui.SmsAdapter
import com.nfc.androidassignment.ui.SmsViewModel
import java.util.Calendar

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private val viewModel: SmsViewModel by viewModels()
    private lateinit var adapter: SmsAdapter

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)
        setupEdgeToEdge()
        setupGreeting()
        setupRecyclerView()
        setupFilterChips()
        observeViewModel()
    }

    private fun setupEdgeToEdge() {
        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { _, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            // Push header content below the status bar
            binding.statusBarSpacer.updateLayoutParams { height = bars.top }
            // Ensure list items are not hidden under gesture nav bar
            val basePx = (16 * resources.displayMetrics.density).toInt()
            binding.recyclerView.updatePadding(bottom = bars.bottom + basePx)
            insets
        }
    }

    private fun setupGreeting() {
        val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        binding.tvGreeting.text = when {
            hour < 12 -> "Good morning,"
            hour < 17 -> "Good afternoon,"
            else -> "Good evening,"
        }
    }

    private fun setupRecyclerView() {
        adapter = SmsAdapter { result ->
            if (!supportFragmentManager.isStateSaved) {
                DetailBottomSheet.newInstance(result)
                    .show(supportFragmentManager, DetailBottomSheet.TAG)
            }
        }
        binding.recyclerView.apply {
            layoutManager = LinearLayoutManager(this@MainActivity)
            adapter = this@MainActivity.adapter
            setHasFixedSize(false)
        }
    }

    private fun setupFilterChips() {
        binding.chipGroup.setOnCheckedStateChangeListener { _, checkedIds ->
            val filter = when {
                checkedIds.contains(R.id.chipIncluded) -> FilterType.INCLUDED
                checkedIds.contains(R.id.chipExcluded) -> FilterType.EXCLUDED
                else -> FilterType.ALL
            }
            viewModel.setFilter(filter)
        }
    }

    private fun observeViewModel() {
        viewModel.isLoading.observe(this) { loading ->
            binding.progressBar.visibility = if (loading == true) View.VISIBLE else View.GONE
        }

        viewModel.error.observe(this) { err ->
            if (!err.isNullOrBlank()) {
                binding.tvError.text = "Error loading samples:\n$err"
                binding.tvError.visibility = View.VISIBLE
            } else {
                binding.tvError.visibility = View.GONE
            }
        }

        viewModel.stats.observe(this) { stats ->
            if (stats == null) return@observe

            binding.tvIncludedCount.text = stats.includedCount.toString()
            binding.tvExcludedCount.text = stats.excludedCount.toString()
            binding.tvTotalDebit.text = "₹${"%.0f".format(stats.totalInrDebit)}"
            binding.tvTotalCredit.text = "₹${"%.0f".format(stats.totalInrCredit)}"

            // Percentages — guard divide-by-zero
            val total = stats.totalCount.takeIf { it > 0 } ?: 1
            binding.tvIncludedPct.text = "${stats.includedCount * 100 / total}%"
            binding.tvExcludedPct.text = "${stats.excludedCount * 100 / total}%"

            // Filter chip labels
            binding.chipAll.text = "All  •  ${stats.totalCount}"
            binding.chipIncluded.text = "Included  •  ${stats.includedCount}"
            binding.chipExcluded.text = "Excluded  •  ${stats.excludedCount}"

            // Top exclusion chips
            populateExclusionChips(stats.topExclusions)
        }

        viewModel.results.observe(this) { results ->
            binding.contentLayout.visibility = View.VISIBLE
            adapter.submitList(results ?: emptyList())
        }
    }

    private fun populateExclusionChips(exclusions: List<Pair<String, Int>>) {
        val container = binding.exclusionsContainer
        container.removeAllViews()

        if (exclusions.isEmpty()) {
            binding.exclusionsRow.visibility = View.GONE
            return
        }

        binding.exclusionsRow.visibility = View.VISIBLE

        // "Top exclusions:" label
        val label = TextView(this).apply {
            text = "Top exclusions:"
            textSize = 11f
            setTextColor(getColor(R.color.text_secondary))
            val p = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            p.marginEnd = dp(8)
            layoutParams = p
        }
        container.addView(label)

        val chipPadH = dp(8)
        val chipPadV = dp(3)

        exclusions.forEach { (reason, count) ->
            val chip = TextView(this).apply {
                text = if (count > 0) "$reason  $count" else reason
                textSize = 10f
                setTextColor(getColor(R.color.text_secondary))
                setBackgroundResource(R.drawable.bg_exclusion_chip_small)
                setPadding(chipPadH, chipPadV, chipPadH, chipPadV)
                val p = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
                p.marginEnd = dp(6)
                layoutParams = p
            }
            container.addView(chip)
        }
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
}
