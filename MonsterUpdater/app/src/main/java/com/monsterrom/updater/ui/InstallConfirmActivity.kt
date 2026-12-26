package com.monsterrom.updater.ui

import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.text.Layout
import android.text.SpannableString
import android.text.Spanned
import android.text.method.LinkMovementMethod
import android.text.style.LeadingMarginSpan
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.core.widget.NestedScrollView
import androidx.lifecycle.lifecycleScope
import com.monsterrom.updater.R
import com.monsterrom.updater.data.PrefManager
import com.monsterrom.updater.data.RomUpdateInfo
import com.monsterrom.updater.databinding.ActivityUpdateBinding
import com.monsterrom.updater.service.OtaDownloadService
import com.monsterrom.updater.utils.RootUtils
import com.monsterrom.updater.utils.SystemUtils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.ceil

class InstallConfirmActivity : AppCompatActivity() {

    private lateinit var binding: ActivityUpdateBinding
    private lateinit var prefs: PrefManager
    private var hasRoot = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityUpdateBinding.inflate(layoutInflater)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        setContentView(binding.root)
        applySystemBars()
        prefs = PrefManager(this)

        ViewCompat.setOnApplyWindowInsetsListener(binding.updateRoot) { _, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            (binding.floatingToolbar.layoutParams as? ViewGroup.MarginLayoutParams)?.let {
                it.topMargin = bars.top
                it.leftMargin = bars.left
                it.rightMargin = bars.right
                binding.floatingToolbar.layoutParams = it
            }
            binding.updateScroll.setPadding(bars.left, 0, bars.right, 0)
            val baseBottom = resources.getDimensionPixelSize(R.dimen.button_bottom_padding)
            binding.bottomButtonArea.setPadding(
                bars.left + (24 * resources.displayMetrics.density).toInt(),
                (10 * resources.displayMetrics.density).toInt(),
                bars.right + (24 * resources.displayMetrics.density).toInt(),
                bars.bottom + baseBottom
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
        setupGradationScroll()

        lifecycleScope.launch(Dispatchers.IO) {
            val rootOk = RootUtils.isRootAvailable()
            withContext(Dispatchers.Main) { hasRoot = rootOk }
        }

        val isUiTest = intent.getBooleanExtra(EXTRA_IS_UI_TEST, false)
        val filePath = intent.getStringExtra(EXTRA_FILE_PATH) ?: prefs.downloadedZipPath.orEmpty()
        val version = intent.getStringExtra(EXTRA_VERSION) ?: prefs.downloadedVersion ?: "MonsterROM"
        if (!isUiTest && (filePath.isBlank() || !File(filePath).exists())) {
            finish()
            return
        }
        renderReadyToInstall(filePath, version)
    }

    override fun onResume() {
        super.onResume()
        applySystemBars()
    }

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        menuInflater.inflate(R.menu.menu_main, menu)
        return true
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        return when (item.itemId) {
            android.R.id.home -> {
                finish()
                true
            }
            R.id.action_update_channel -> {
                UpdateChannelMenuHelper.show(this, binding.toolbar, binding.floatingToolbar, prefs) {
                    startActivity(
                        Intent(this, MainActivity::class.java).apply {
                            addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                            putExtra(MainActivity.EXTRA_CHECK_AFTER_CHANNEL_SWITCH, true)
                        }
                    )
                    finish()
                }
                true
            }
            R.id.action_last_update -> {
                startActivity(Intent(this, LastUpdateActivity::class.java))
                true
            }
            R.id.action_software_info -> {
                val installedVersion = SystemUtils.getInstalledVersion()
                val androidVer = Build.VERSION.RELEASE
                val securityPatch = Build.VERSION.SECURITY_PATCH
                val buildDate = SystemUtils.getFormattedBuildDate()
                val msg = buildString {
                    appendLine(getString(R.string.sw_info_current, installedVersion))
                    appendLine(getString(R.string.sw_info_android, androidVer))
                    if (securityPatch.isNotBlank()) {
                        appendLine(getString(R.string.sw_info_patch, securityPatch))
                    }
                    append(getString(R.string.sw_info_build_date, buildDate))
                }
                AlertDialog.Builder(this)
                    .setTitle(R.string.menu_software_info)
                    .setMessage(msg)
                    .setPositiveButton(android.R.string.ok, null)
                    .show()
                true
            }
            R.id.action_local_update -> {
                finish()
                true
            }
            R.id.action_settings -> {
                startActivity(Intent(this, SettingsActivity::class.java))
                true
            }
            else -> super.onOptionsItemSelected(item)
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        applySystemBars()
        applyHeroOrientation()
        setupFloatingToolbar()
        ViewCompat.requestApplyInsets(binding.updateRoot)
    }

    private fun applySystemBars() {
        val isLand = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        val controller = WindowCompat.getInsetsController(window, window.decorView)
        // Always keep status bar icons white over the dark top gradation scrim (1-to-1 with FotaAgent)
        controller.isAppearanceLightStatusBars = false
        if (isLand) {
            controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            controller.hide(WindowInsetsCompat.Type.statusBars())
        } else {
            controller.show(WindowInsetsCompat.Type.statusBars())
        }
    }

    private fun setupFloatingToolbar() {
        binding.floatingToolbar.showFloatingItemBackground(true, false)
        binding.floatingToolbar.post {
            binding.floatingToolbar.showFloatingItemBackground(true, false)
            binding.floatingToolbar.startFloatingItemBackgroundRectAnimation(false)
        }
    }

    private fun setupGradationScroll() {
        binding.floatingToolbar.setNestedScrollView(binding.updateScroll)
        val gradRect = Rect()
        val gradDrawable = GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(Color.argb(0x4d, 0x01, 0x01, 0x02), Color.argb(0x00, 0x01, 0x01, 0x02))
        )
        binding.gradationView.background = gradDrawable
        var lastGradAlpha = 0x4d
        val gradTransitionPx = 64f * resources.displayMetrics.density
        binding.updateScroll.setOnScrollChangeListener(
            NestedScrollView.OnScrollChangeListener { v, _, _, _, _ ->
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
                        Color.argb(targetAlpha, 0x01, 0x01, 0x02),
                        Color.argb(0x00, 0x01, 0x01, 0x02)
                    )
                }
                binding.floatingToolbar.invalidateBlurTargetView()
            }
        )
    }

    private fun applyHeroOrientation() {
        val cfg = resources.configuration
        val isLand = cfg.orientation == Configuration.ORIENTATION_LANDSCAPE
        val showSideHero = isLand && cfg.screenWidthDp >= 589
        val lpHero = binding.heroCardLeft.layoutParams as LinearLayout.LayoutParams
        val lpScroll = binding.updateScroll.layoutParams as LinearLayout.LayoutParams
        if (showSideHero) {
            binding.heroCardLeft.visibility = View.VISIBLE
            binding.heroImageTopContainer.visibility = View.GONE
            lpHero.weight = 0.3f
            lpScroll.weight = 0.7f
        } else {
            binding.heroCardLeft.visibility = View.GONE
            binding.heroImageTopContainer.visibility = View.VISIBLE
            lpHero.weight = 0f
            lpScroll.weight = 1.0f
            val heroTopRes = if (isLand || cfg.screenWidthDp > cfg.screenHeightDp * 0.5) {
                R.drawable.software_update_image_wide_minor
            } else {
                R.drawable.software_update_image_square_minor
            }
            binding.heroImageTop.setImageResource(heroTopRes)
        }
        binding.heroCardLeft.layoutParams = lpHero
        binding.updateScroll.layoutParams = lpScroll
    }

    private fun renderReadyToInstall(filePath: String, version: String) {
        binding.updateScroll.scrollTo(0, 0)
        binding.progressContainer.visibility = View.GONE
        binding.btnCancelSingle.visibility = View.GONE
        binding.buttonsTwoRow.visibility = View.VISIBLE

        val isLocalZip = File(filePath).name == "local_update.zip"
        val info = if (isLocalZip) null else prefs.getPendingUpdateInfo()
        val displayTitle = info?.romName?.ifBlank { null }
            ?: if (version.startsWith("MonsterROM", ignoreCase = true)) version else "MonsterROM $version"
        binding.tvMainOneui.text = displayTitle
        binding.updateTitle.setText(R.string.install_confirm_title_fota)
        binding.tvMainBody.setText(R.string.install_confirm_body_phone)
        setChangelogWithFooter(
            info?.changelogMd?.ifBlank { getString(R.string.last_update_no_info) }
                ?: getString(R.string.last_update_no_info)
        )
        val fileBytes = File(filePath).takeIf { it.exists() }?.length() ?: 0L
        val fileSizeText = if (fileBytes > 0L) {
            RomUpdateInfo.formatSizeInMb(fileBytes)
        } else {
            info?.fileSize?.takeIf { it.isNotBlank() }?.let { RomUpdateInfo.normalizeSizeToMb(it) }.orEmpty()
        }
        setBulletedText(binding.updateMeta, buildList {
            add("${getString(R.string.label_installed_version)}: $version")
            add(getString(R.string.sw_info_android, info?.androidVersion?.ifBlank { Build.VERSION.RELEASE } ?: Build.VERSION.RELEASE))
            if (fileSizeText.isNotBlank()) add(getString(R.string.label_size, fileSizeText))
            val buildDate = info?.romDate.orEmpty()
            if (buildDate.isNotBlank()) add("${getString(R.string.label_build_date)}: ${RomUpdateInfo.formatRomDateLocalized(buildDate)}")
        })

        binding.cautionSection.visibility = View.VISIBLE
        setBulletedText(
            binding.cautionBody,
            listOf(
                getString(R.string.caution_not_use_phone_emergency),
                getString(R.string.caution_settings_may_change),
                getString(R.string.caution_back_up_data)
            )
        )

        binding.btnLater.setText(R.string.btn_delete)
        binding.btnLater.setOnClickListener {
            File(filePath).delete()
            prefs.downloadedZipPath = null
            prefs.downloadedVersion = null
            prefs.downloadedFromBuild = null
            OtaDownloadService.resetState()
            finish()
        }

        binding.btnDownloadNow.isEnabled = true
        binding.btnDownloadNow.setText(R.string.btn_install)
        binding.btnDownloadNow.setOnClickListener { confirmAndInstall(filePath) }
    }

    private fun setChangelogWithFooter(body: String) {
        binding.changelogBody.text = buildString {
            append(body.trimEnd())
            append("\n\n")
            append(getString(R.string.changelog_changes_disclaimer))
            append("\n\n")
            append(getString(R.string.changelog_learn_more_label))
            append("\n")
            append(getString(R.string.changelog_learn_more_url))
        }
        binding.changelogBody.movementMethod = LinkMovementMethod.getInstance()
    }

    private fun setBulletedText(target: TextView, lines: List<String>) {
        val filtered = lines.filter { it.isNotBlank() }
        val joined = filtered.joinToString("\n")
        val spannable = SpannableString(joined)
        var start = 0
        for (line in filtered) {
            val end = start + line.length
            spannable.setSpan(
                object : LeadingMarginSpan {
                    private var margin = 0
                    private fun ensureMargin(p: Paint) {
                        if (margin <= 0) margin = ceil(p.measureText("\u2022 ").toDouble()).toInt()
                    }
                    override fun getLeadingMargin(first: Boolean): Int {
                        ensureMargin(target.paint)
                        return margin
                    }
                    override fun drawLeadingMargin(
                        c: Canvas,
                        p: Paint,
                        x: Int,
                        dir: Int,
                        top: Int,
                        baseline: Int,
                        bottom: Int,
                        text: CharSequence,
                        s: Int,
                        e: Int,
                        first: Boolean,
                        layout: Layout
                    ) {
                        if ((text as Spanned).getSpanStart(this) == s) {
                            ensureMargin(p)
                            val oldStyle = p.style
                            p.style = Paint.Style.FILL
                            c.drawText("\u2022", x.toFloat(), baseline.toFloat(), p)
                            p.style = oldStyle
                        }
                    }
                },
                start,
                end,
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
            )
            start = end + 1
        }
        target.text = spannable
    }

    private fun confirmAndInstall(zipPath: String) {
        if (!hasRoot) {
            AlertDialog.Builder(this)
                .setTitle(R.string.install_confirm_title)
                .setMessage(R.string.install_no_root)
                .setPositiveButton(android.R.string.ok, null)
                .show()
            return
        }
        AlertDialog.Builder(this)
            .setTitle(R.string.install_confirm_title)
            .setMessage(getString(R.string.install_confirm_msg, zipPath))
            .setNegativeButton(R.string.btn_cancel, null)
            .setPositiveButton(R.string.btn_install) { _, _ ->
                prefs.lastInstallTriggerTimeMs = System.currentTimeMillis()
                prefs.lastInstallTriggerFromVersion = SystemUtils.getInstalledVersion()
                lifecycleScope.launch(Dispatchers.IO) {
                    RootUtils.installOtaViaRecovery(zipPath)
                }
            }
            .show()
    }

    companion object {
        const val EXTRA_FILE_PATH = "extra_file_path"
        const val EXTRA_VERSION = "extra_version"
        const val EXTRA_IS_UI_TEST = "extra_is_ui_test"

        fun intent(context: Context, filePath: String, version: String, isUiTest: Boolean = false): Intent =
            Intent(context, InstallConfirmActivity::class.java)
                .putExtra(EXTRA_FILE_PATH, filePath)
                .putExtra(EXTRA_VERSION, version)
                .putExtra(EXTRA_IS_UI_TEST, isUiTest)
    }
}
