package com.monsterrom.updater.ui

import android.content.res.Configuration
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.monsterrom.updater.R
import com.monsterrom.updater.data.PrefManager
import com.monsterrom.updater.databinding.ActivityLastUpdateBinding
import com.monsterrom.updater.utils.RootUtils
import com.monsterrom.updater.utils.SystemUtils

class LastUpdateActivity : AppCompatActivity() {

    private lateinit var binding: ActivityLastUpdateBinding

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityLastUpdateBinding.inflate(layoutInflater)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        setContentView(binding.root)
        applyFullscreenIfNeeded()

        ViewCompat.setOnApplyWindowInsetsListener(binding.lastUpdateRoot) { _, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            (binding.floatingToolbar.layoutParams as? ViewGroup.MarginLayoutParams)?.let {
                it.topMargin = bars.top
                it.leftMargin = bars.left
                it.rightMargin = bars.right
                binding.floatingToolbar.layoutParams = it
            }
            binding.lastUpdateScroll.setPadding(
                bars.left,
                0,
                bars.right,
                bars.bottom
            )
            insets
        }

        setSupportActionBar(binding.toolbar)
        binding.toolbar.background = null
        supportActionBar?.apply {
            setDisplayHomeAsUpEnabled(true)
            setDisplayShowTitleEnabled(false)
        }

        applyHeroOrientation()
        setupFloatingToolbar()

        binding.floatingToolbar.setNestedScrollView(binding.lastUpdateScroll)
        val gradRect = Rect()
        val gradDrawable = android.graphics.drawable.GradientDrawable(
            android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(android.graphics.Color.argb(0x4d, 0x01, 0x01, 0x02), android.graphics.Color.argb(0x00, 0x01, 0x01, 0x02))
        )
        binding.gradationView.background = gradDrawable
        var lastGradAlpha = 0x4d
        val gradTransitionPx = 64f * resources.displayMetrics.density
        binding.lastUpdateScroll.setOnScrollChangeListener(
            androidx.core.widget.NestedScrollView.OnScrollChangeListener { v, _, _, _, _ ->
                v.getHitRect(gradRect)
                val heroVisible = binding.heroImageTop.getLocalVisibleRect(gradRect)
                val targetAlpha = if (!heroVisible) {
                    0x80
                } else {
                    val remaining = (gradRect.bottom - gradRect.top).toFloat()
                    val t = (1f - (remaining / gradTransitionPx)).coerceIn(0f, 1f)
                    (0x4d + (0x80 - 0x4d) * t).toInt()
                }
                if (targetAlpha != lastGradAlpha) {
                    lastGradAlpha = targetAlpha
                    gradDrawable.colors = intArrayOf(
                        android.graphics.Color.argb(targetAlpha, 0x01, 0x01, 0x02),
                        android.graphics.Color.argb(0x00, 0x01, 0x01, 0x02)
                    )
                }
                binding.floatingToolbar.invalidateBlurTargetView()
            }
        )

        val prefs = PrefManager(this)
        val installedVersion = SystemUtils.getInstalledVersion()
        val cleanVersion = installedVersion.substringBefore("-").trimEnd('+')
        binding.tvLastUpdateOneui.text = if (cleanVersion.startsWith("MonsterROM", ignoreCase = true)) {
            cleanVersion
        } else {
            "MonsterROM $cleanVersion"
        }

        val buildDate = SystemUtils.getFormattedBuildDate()
        val currentBuild = SystemUtils.getBuildDateYyyymmdd()

        val savedSize = if (prefs.lastInstalledLatest == currentBuild) prefs.lastInstalledSize.orEmpty() else ""
        val installTimeMs = resolveInstallTimeMs(prefs, installedVersion)
        updateSubtitleWithTime(installTimeMs, savedSize)

        if (prefs.lastInstalledTimeMs < Build.TIME || prefs.lastInstalledTimeVersion != installedVersion) {
            Thread {
                val recoveryMs = RootUtils.getLastRecoveryInstallTimeMs()
                if (recoveryMs != null && recoveryMs >= Build.TIME) {
                    prefs.lastInstalledTimeMs = recoveryMs
                    prefs.lastInstalledTimeVersion = installedVersion
                    runOnUiThread {
                        if (!isFinishing && !isDestroyed) {
                            updateSubtitleWithTime(recoveryMs, savedSize)
                        }
                    }
                }
            }.start()
        }

        val savedChangelog = if (prefs.lastInstalledLatest == currentBuild) {
            prefs.lastInstalledChangelog.orEmpty().trim()
        } else {
            ""
        }
        binding.tvLastUpdateChangelog.text = savedChangelog.ifBlank {
            getString(R.string.last_update_no_info)
        }

        binding.tvLastUpdateMeta.text = buildString {
            append("• ").appendLine(getString(R.string.sw_info_current, installedVersion))
            append("• ").appendLine(getString(R.string.sw_info_android, Build.VERSION.RELEASE))
            val spl = Build.VERSION.SECURITY_PATCH
            if (spl.isNotBlank()) {
                append("• ").appendLine(getString(R.string.sw_info_patch, spl))
            }
            append("• ").append(getString(R.string.sw_info_build_date, buildDate))
            if (savedSize.isNotBlank()) {
                appendLine()
                append("• ").append(getString(R.string.label_size, savedSize))
            }
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        applyFullscreenIfNeeded()
        applyHeroOrientation()
        setupFloatingToolbar()
        ViewCompat.requestApplyInsets(binding.lastUpdateRoot)
    }

    private fun updateSubtitleWithTime(installTimeMs: Long, savedSize: String) {
        val installDateTime = java.text.DateFormat.getDateTimeInstance(
            java.text.DateFormat.MEDIUM,
            java.text.DateFormat.SHORT,
            java.util.Locale.getDefault()
        ).format(java.util.Date(installTimeMs))
        binding.tvLastUpdateSubtitle.text = if (savedSize.isNotBlank()) {
            "$installDateTime • $savedSize"
        } else {
            installDateTime
        }
    }

    private fun resolveInstallTimeMs(prefs: PrefManager, installedVersion: String): Long {
        if (prefs.lastInstalledTimeMs >= Build.TIME && prefs.lastInstalledTimeVersion == installedVersion) {
            return prefs.lastInstalledTimeMs
        }
        val triggerTime = prefs.lastInstallTriggerTimeMs
        val triggerFrom = prefs.lastInstallTriggerFromVersion
        if (triggerTime >= Build.TIME && triggerFrom != null && triggerFrom != installedVersion) {
            prefs.lastInstalledTimeMs = triggerTime
            prefs.lastInstalledTimeVersion = installedVersion
            return triggerTime
        }
        return try {
            maxOf(packageManager.getPackageInfo(packageName, 0).firstInstallTime, Build.TIME)
        } catch (_: Exception) {
            Build.TIME
        }
    }

    private fun setupFloatingToolbar() {
        binding.floatingToolbar.showFloatingItemBackground(true, false)
        binding.floatingToolbar.post {
            binding.floatingToolbar.showFloatingItemBackground(true, false)
            binding.floatingToolbar.startFloatingItemBackgroundRectAnimation(false)
        }
    }

    private fun applyHeroOrientation() {
        val cfg = resources.configuration
        val isLand = cfg.orientation == Configuration.ORIENTATION_LANDSCAPE
        val heroTopRes = if (isLand || cfg.screenWidthDp > cfg.screenHeightDp * 0.5) {
            R.drawable.software_update_image_wide_minor
        } else {
            R.drawable.software_update_image_square_minor
        }
        binding.heroImageTop.setImageResource(heroTopRes)
        val isNight = (cfg.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
        if (isNight) {
            binding.heroImageTop.setColorFilter(0x26000000)
        } else {
            binding.heroImageTop.clearColorFilter()
        }
        binding.heroCardLeft.visibility = if (isLand) View.VISIBLE else View.GONE
        binding.heroImageTopContainer.visibility = if (isLand) View.GONE else View.VISIBLE
        binding.gradationView.visibility = if (isLand) View.GONE else View.VISIBLE
        WindowCompat.getInsetsController(window, window.decorView).isAppearanceLightStatusBars =
            if (!isLand) false else !isNight
        val lp = binding.lastUpdateScroll.layoutParams as LinearLayout.LayoutParams
        lp.weight = if (isLand) 0.7f else 1.0f
        binding.lastUpdateScroll.layoutParams = lp
    }

    private fun applyFullscreenIfNeeded() {
        val controller = WindowCompat.getInsetsController(window, window.decorView)
        controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        val cfg = resources.configuration
        if (!isInMultiWindowMode && cfg.smallestScreenWidthDp < 523 && cfg.orientation == Configuration.ORIENTATION_LANDSCAPE) {
            controller.hide(WindowInsetsCompat.Type.statusBars())
        } else {
            controller.show(WindowInsetsCompat.Type.statusBars())
        }
    }

    override fun onSupportNavigateUp(): Boolean {
        finish()
        return true
    }
}
