package com.monsterrom.updater.ui

import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.text.SpannableString
import android.text.Spanned
import android.text.method.LinkMovementMethod
import android.text.style.ForegroundColorSpan
import android.text.style.LeadingMarginSpan
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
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
import com.monsterrom.updater.service.DownloadState
import com.monsterrom.updater.service.OtaDownloadService
import com.monsterrom.updater.utils.RootUtils
import com.monsterrom.updater.utils.SystemUtils
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class UpdateActivity : AppCompatActivity() {

    private lateinit var binding: ActivityUpdateBinding
    private lateinit var prefs: PrefManager
    private var hasRoot = false
    private var activeUpdateInfo: RomUpdateInfo? = null
    private var exactTotalBytes: Long = -1L
    private var downloadingDotsJob: Job? = null
    private var downloadingDotsResId: Int = 0
    private var isUiTest = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityUpdateBinding.inflate(layoutInflater)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        setContentView(binding.root)
        applyFullscreenIfNeeded()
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

        val mode = intent.getStringExtra(EXTRA_MODE) ?: MODE_DOWNLOAD_CONFIRM
        when (mode) {
            MODE_READY_TO_INSTALL -> {
                val path = intent.getStringExtra(EXTRA_FILE_PATH) ?: prefs.downloadedZipPath.orEmpty()
                val version = intent.getStringExtra(EXTRA_VERSION) ?: prefs.downloadedVersion ?: "MonsterROM"
                if (path.isNotBlank() && File(path).exists()) {
                    renderReadyToInstall(path, version)
                } else {
                    finish()
                    return
                }
            }
            MODE_UI_TEST -> {
                isUiTest = true
                if (OtaDownloadService.state.value is DownloadState.Completed ||
                    OtaDownloadService.state.value is DownloadState.Error
                ) {
                    OtaDownloadService.resetState()
                }
                val sample = RomUpdateInfo(
                    romName = "MonsterROM 9.5.3",
                    romDevice = SystemUtils.getDeviceCodename(),
                    romVersion = "9.5.3",
                    romLatest = 20261207L,
                    bannerImg = "",
                    changelogMd = "• One UI 9.5 / Android 17 QPR2 Security Patch\n• Improved MonsterUpdater 1-to-1 Download UI\n• Kernel & performance optimizations\n• Bug fixes and stability improvements",
                    downloadUrl = "https://example.invalid/MonsterROM_9.5.3.zip",
                    fileSize = "6.4 GB",
                    sha256 = "",
                    romDate = "December 7, 2026",
                )
                activeUpdateInfo = sample
                renderUpdateAvailable(sample)
            }
            MODE_DOWNLOADING -> {
                activeUpdateInfo = prefs.getPendingUpdateInfo()
                renderDownloadState(OtaDownloadService.state.value)
            }
            else -> {
                val info = prefs.getPendingUpdateInfo()
                if (info == null) {
                    finish()
                    return
                }
                activeUpdateInfo = info
                renderUpdateAvailable(info)
            }
        }

        lifecycleScope.launch {
            OtaDownloadService.state.collect { state ->
                if (state !is DownloadState.Idle) {
                    renderDownloadState(state)
                }
            }
        }
    }

    override fun onCreateOptionsMenu(menu: android.view.Menu): Boolean {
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
        applyFullscreenIfNeeded()
        applyHeroOrientation()
        setupFloatingToolbar()
        ViewCompat.requestApplyInsets(binding.updateRoot)
    }

    override fun onDestroy() {
        stopDownloadingDotsAnimation()
        super.onDestroy()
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

    override fun onResume() {
        super.onResume()
        applyFullscreenIfNeeded()
    }

    private fun applyFullscreenIfNeeded() {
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

    private fun renderUpdateAvailable(info: RomUpdateInfo) {
        stopDownloadingDotsAnimation()
        isShowingDownloadingHeader = false
        binding.cautionSection.visibility = View.GONE
        binding.progressContainer.visibility = View.GONE
        binding.btnCancelSingle.visibility = View.GONE
        binding.buttonsTwoRow.visibility = View.VISIBLE

        binding.tvMainOneui.text = info.romName.ifBlank { "MonsterROM" }
        binding.updateTitle.setText(R.string.update_confirm_title)
        binding.tvMainBody.setText(R.string.update_confirm_mobile_warning)
        setChangelogWithFooter(info.changelogMd.ifBlank { "-" })
        updateMetaSection(info, exactTotalBytes)
        if (!isUiTest && info.downloadUrl.isNotBlank() && exactTotalBytes <= 0L) {
            fetchExactFileSize(info)
        }

        binding.btnLater.setText(R.string.btn_later)
        binding.btnLater.setOnClickListener { finish() }
        binding.btnDownloadNow.setText(R.string.btn_download)
        binding.btnDownloadNow.setOnClickListener {
            if (isUiTest) {
                OtaDownloadService.startSimulated(this, info.romVersion)
                return@setOnClickListener
            }
            if (info.downloadUrl.isBlank()) {
                Toast.makeText(this, "Missing download_url in update JSON", Toast.LENGTH_LONG).show()
                return@setOnClickListener
            }
            if (prefs.wifiOnly && !SystemUtils.isWifiConnected(this)) {
                Toast.makeText(this, R.string.wifi_blocked_msg, Toast.LENGTH_LONG).show()
                return@setOnClickListener
            }
            binding.btnDownloadNow.isEnabled = false
            showPreparingState(info)
            OtaDownloadService.start(this, info.downloadUrl, info.romVersion, info.sha256)
        }
    }

    private var isShowingDownloadingHeader = false

    private fun showPreparingState(info: RomUpdateInfo) {
        isShowingDownloadingHeader = false
        binding.cautionSection.visibility = View.GONE
        binding.progressContainer.visibility = View.VISIBLE
        binding.downloadProgress.isIndeterminate = false
        binding.downloadProgress.progress = 0
        val inactiveColor = getColor(R.color.inactive_progress_view_textcolor)
        binding.progressLabel.setTextColor(inactiveColor)
        binding.progressPercent.setTextColor(inactiveColor)
        binding.progressLabel.text = String.format(java.util.Locale.getDefault(), "%.1f MB", 0f)
        binding.progressPercent.text = "0%"
        binding.tvMainOneui.text = info.romName.ifBlank { "MonsterROM" }
        binding.updateTitle.setText(R.string.status_preparing)
        startDotsAnimation(R.string.status_preparing)
        binding.tvMainBody.setText(R.string.update_downloading_body_phone)
        binding.buttonsTwoRow.visibility = View.GONE
        binding.btnCancelSingle.visibility = View.VISIBLE
        binding.btnCancelSingle.setOnClickListener {
            OtaDownloadService.cancel(this)
            finish()
        }
    }

    private fun renderDownloadState(state: DownloadState) {
        when (state) {
            is DownloadState.Idle -> Unit
            is DownloadState.Downloading -> {
                if (!isShowingDownloadingHeader || binding.progressContainer.visibility != View.VISIBLE) {
                    isShowingDownloadingHeader = true
                    binding.cautionSection.visibility = View.GONE
                    binding.progressContainer.visibility = View.VISIBLE
                    val info = activeUpdateInfo ?: prefs.getPendingUpdateInfo()?.also { activeUpdateInfo = it }
                    if (info != null) {
                        binding.tvMainOneui.text = info.romName.ifBlank { "MonsterROM" }
                        binding.tvMainBody.setText(R.string.update_downloading_body_phone)
                        setChangelogWithFooter(info.changelogMd.ifBlank { "-" })
                        if (state.totalBytes > 0L) exactTotalBytes = state.totalBytes
                        updateMetaSection(info, state.totalBytes)
                    }
                    val activeColor = getColor(R.color.main_body2_textcolor)
                    binding.progressLabel.setTextColor(activeColor)
                    binding.progressPercent.setTextColor(activeColor)
                    binding.updateTitle.setText(R.string.status_downloading)
                    startDotsAnimation(R.string.status_downloading)
                    binding.btnCancelSingle.visibility = View.GONE
                    binding.buttonsTwoRow.visibility = View.VISIBLE
                    binding.btnLater.setText(R.string.btn_cancel)
                    binding.btnLater.setOnClickListener {
                        OtaDownloadService.cancel(this)
                        finish()
                    }
                    binding.btnDownloadNow.isEnabled = true
                    binding.btnDownloadNow.setText(R.string.btn_pause)
                    binding.btnDownloadNow.setOnClickListener {
                        binding.btnDownloadNow.isEnabled = false
                        OtaDownloadService.pause(this)
                    }
                }
                if (state.totalBytes > 0L && state.totalBytes != exactTotalBytes) {
                    exactTotalBytes = state.totalBytes
                    activeUpdateInfo?.let { updateMetaSection(it, exactTotalBytes) }
                }
                val wantIndeterminate = state.totalBytes <= 0
                if (binding.downloadProgress.isIndeterminate != wantIndeterminate) {
                    binding.downloadProgress.isIndeterminate = wantIndeterminate
                }
                if (!wantIndeterminate) {
                    val permille = ((state.downloadedBytes * 1000L) / state.totalBytes).toInt().coerceIn(0, 1000)
                    if (binding.downloadProgress.progress != permille) {
                        binding.downloadProgress.progress = permille
                    }
                }
                val dlMb = state.downloadedBytes / (1024f * 1024f)
                val dlText = String.format(java.util.Locale.getDefault(), "%.1f MB", dlMb)
                binding.progressLabel.text = if (state.speedBytesPerSec > 0L) {
                    val speedText = formatSpeed(state.speedBytesPerSec)
                    "$dlText \u00B7 $speedText"
                } else {
                    dlText
                }
                binding.progressPercent.text = "${state.progress}%"
            }
            is DownloadState.Paused -> {
                stopDownloadingDotsAnimation()
                isShowingDownloadingHeader = false
                binding.cautionSection.visibility = View.GONE
                binding.progressContainer.visibility = View.VISIBLE
                val info = activeUpdateInfo ?: prefs.getPendingUpdateInfo()?.also { activeUpdateInfo = it }
                if (info != null) {
                    binding.tvMainOneui.text = info.romName.ifBlank { "MonsterROM" }
                    binding.tvMainBody.setText(R.string.update_downloading_body_phone)
                    setChangelogWithFooter(info.changelogMd.ifBlank { "-" })
                    if (state.totalBytes > 0L) exactTotalBytes = state.totalBytes
                    updateMetaSection(info, state.totalBytes)
                }
                val activeColor = getColor(R.color.main_body2_textcolor)
                binding.progressLabel.setTextColor(activeColor)
                binding.progressPercent.setTextColor(activeColor)
                binding.updateTitle.setText(R.string.status_download_paused)
                if (state.totalBytes > 0L && state.totalBytes != exactTotalBytes) {
                    exactTotalBytes = state.totalBytes
                    activeUpdateInfo?.let { updateMetaSection(it, exactTotalBytes) }
                }
                val wantIndeterminate = state.totalBytes <= 0
                binding.downloadProgress.isIndeterminate = wantIndeterminate
                if (!wantIndeterminate) {
                    val permille = ((state.downloadedBytes * 1000L) / state.totalBytes).toInt().coerceIn(0, 1000)
                    binding.downloadProgress.progress = permille
                }
                val dlMb = state.downloadedBytes / (1024f * 1024f)
                binding.progressLabel.text = String.format(java.util.Locale.getDefault(), "%.1f MB", dlMb)
                binding.progressPercent.text = "${state.progress}%"
                binding.btnCancelSingle.visibility = View.GONE
                binding.buttonsTwoRow.visibility = View.VISIBLE
                binding.btnLater.setText(R.string.btn_cancel)
                binding.btnLater.setOnClickListener {
                    OtaDownloadService.cancel(this)
                    finish()
                }
                binding.btnDownloadNow.isEnabled = true
                binding.btnDownloadNow.setText(R.string.btn_resume_download)
                binding.btnDownloadNow.setOnClickListener {
                    val target = activeUpdateInfo ?: prefs.getPendingUpdateInfo()
                    if (isUiTest && target != null) {
                        binding.btnDownloadNow.isEnabled = false
                        OtaDownloadService.startSimulated(this, target.romVersion)
                        return@setOnClickListener
                    }
                    if (target == null || target.downloadUrl.isBlank()) {
                        Toast.makeText(this, "Missing download_url in update JSON", Toast.LENGTH_LONG).show()
                        return@setOnClickListener
                    }
                    if (prefs.wifiOnly && !SystemUtils.isWifiConnected(this)) {
                        Toast.makeText(this, R.string.wifi_blocked_msg, Toast.LENGTH_LONG).show()
                        return@setOnClickListener
                    }
                    binding.btnDownloadNow.isEnabled = false
                    val activeColor = getColor(R.color.main_body2_textcolor)
                    binding.progressLabel.setTextColor(activeColor)
                    binding.progressPercent.setTextColor(activeColor)
                    binding.updateTitle.setText(R.string.status_downloading)
                    startDotsAnimation(R.string.status_downloading)
                    OtaDownloadService.start(this, target.downloadUrl, target.romVersion, target.sha256)
                }
            }
            is DownloadState.Verifying -> {
                stopDownloadingDotsAnimation()
                isShowingDownloadingHeader = false
                binding.updateTitle.setText(R.string.status_verifying)
                binding.progressContainer.visibility = View.VISIBLE
                binding.downloadProgress.isIndeterminate = true
            }
            is DownloadState.Completed -> {
                stopDownloadingDotsAnimation()
                startActivity(InstallConfirmActivity.intent(this, state.filePath, state.version, isUiTest = isUiTest))
                if (isUiTest) {
                    OtaDownloadService.resetState()
                }
                finish()
            }
            is DownloadState.Error -> {
                stopDownloadingDotsAnimation()
                Toast.makeText(this, state.message, Toast.LENGTH_LONG).show()
                finish()
            }
        }
    }

    private fun renderReadyToInstall(filePath: String, version: String) {
        stopDownloadingDotsAnimation()
        isShowingDownloadingHeader = false
        binding.updateScroll.scrollTo(0, 0)
        binding.progressContainer.visibility = View.GONE
        binding.btnCancelSingle.visibility = View.GONE
        binding.buttonsTwoRow.visibility = View.VISIBLE

        val isLocalZip = File(filePath).name == "local_update.zip"
        val info = if (isLocalZip) null else (activeUpdateInfo ?: prefs.getPendingUpdateInfo()?.also { activeUpdateInfo = it })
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
        val fileSizeText = info?.fileSize?.takeIf { it.isNotBlank() }?.let { RomUpdateInfo.normalizeSizeToMb(it) }
            ?: RomUpdateInfo.formatSizeInMb(fileBytes)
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

        binding.btnDownloadNow.setText(R.string.btn_install)
        binding.btnDownloadNow.setOnClickListener { confirmAndInstall(filePath) }
    }

    private fun formatSpeed(bytesPerSec: Long): String {
        val locale = java.util.Locale.getDefault()
        return if (bytesPerSec >= 1024L * 1024L) {
            String.format(locale, "%.1f MB/s", bytesPerSec / (1024.0 * 1024.0))
        } else {
            String.format(locale, "%.0f KB/s", bytesPerSec / 1024.0)
        }
    }

    private fun updateMetaSection(info: RomUpdateInfo, totalBytes: Long) {
        setBulletedText(binding.updateMeta, buildList {
            add("${getString(R.string.label_installed_version)}: ${info.romVersion}")
            add(getString(R.string.sw_info_android, info.androidVersion.ifBlank { Build.VERSION.RELEASE }))
            val sz = if (totalBytes > 0L) {
                RomUpdateInfo.formatSizeInMb(totalBytes)
            } else {
                RomUpdateInfo.normalizeSizeToMb(info.fileSize)
            }
            if (sz.isNotBlank()) add(getString(R.string.label_size, sz))
            if (info.romDate.isNotBlank()) add("${getString(R.string.label_build_date)}: ${RomUpdateInfo.formatRomDateLocalized(info.romDate)}")
        })
    }

    private fun fetchExactFileSize(info: RomUpdateInfo) {
        val url = info.downloadUrl
        lifecycleScope.launch(Dispatchers.IO) {
            var conn: java.net.HttpURLConnection? = null
            val bytes = try {
                conn = SystemUtils.openHttpConnectionWithRedirects(
                    urlStr = url,
                    connectTimeoutMs = 8_000,
                    readTimeoutMs = 8_000,
                    extraHeaders = mapOf("Accept-Encoding" to "identity", "Range" to "bytes=0-0"),
                )
                val range = conn.getHeaderField("Content-Range").orEmpty()
                val totalFromRange = range.substringAfter('/', "").trim().toLongOrNull() ?: -1L
                if (totalFromRange > 0L) totalFromRange else conn.contentLengthLong
            } catch (_: Exception) {
                -1L
            } finally {
                conn?.disconnect()
            }
            if (bytes > 0L) {
                withContext(Dispatchers.Main) {
                    if (!isDestroyed && !isFinishing) {
                        exactTotalBytes = bytes
                        activeUpdateInfo?.let { updateMetaSection(it, bytes) }
                    }
                }
            }
        }
    }

    private fun startDotsAnimation(titleResId: Int) {
        if (downloadingDotsJob?.isActive == true && downloadingDotsResId == titleResId) return
        stopDownloadingDotsAnimation()
        downloadingDotsResId = titleResId
        val base = getString(titleResId).trimEnd('\u2026', '.', ' ')
        downloadingDotsJob = lifecycleScope.launch {
            var step = 1
            while (true) {
                val full = "$base..."
                val span = SpannableString(full)
                val hiddenStart = base.length + step
                if (hiddenStart < full.length) {
                    span.setSpan(
                        ForegroundColorSpan(Color.TRANSPARENT),
                        hiddenStart,
                        full.length,
                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
                    )
                }
                binding.updateTitle.text = span
                step = if (step >= 3) 1 else step + 1
                delay(500L)
            }
        }
    }

    private fun stopDownloadingDotsAnimation() {
        downloadingDotsJob?.cancel()
        downloadingDotsJob = null
        downloadingDotsResId = 0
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
                    private fun ensureMargin(p: android.graphics.Paint) {
                        if (margin <= 0) margin = kotlin.math.ceil(p.measureText("\u2022 ").toDouble()).toInt()
                    }
                    override fun getLeadingMargin(first: Boolean): Int {
                        ensureMargin(target.paint)
                        return margin
                    }
                    override fun drawLeadingMargin(
                        c: android.graphics.Canvas,
                        p: android.graphics.Paint,
                        x: Int,
                        dir: Int,
                        top: Int,
                        baseline: Int,
                        bottom: Int,
                        text: CharSequence,
                        s: Int,
                        e: Int,
                        first: Boolean,
                        layout: android.text.Layout
                    ) {
                        if ((text as Spanned).getSpanStart(this) == s) {
                            ensureMargin(p)
                            val oldStyle = p.style
                            p.style = android.graphics.Paint.Style.FILL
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
        const val EXTRA_MODE = "extra_mode"
        const val EXTRA_FILE_PATH = "extra_file_path"
        const val EXTRA_VERSION = "extra_version"

        const val MODE_DOWNLOAD_CONFIRM = "download_confirm"
        const val MODE_DOWNLOADING = "downloading"
        const val MODE_READY_TO_INSTALL = "ready_to_install"
        const val MODE_UI_TEST = "ui_test"

        fun intentDownloadConfirm(context: Context): Intent =
            Intent(context, UpdateActivity::class.java).putExtra(EXTRA_MODE, MODE_DOWNLOAD_CONFIRM)

        fun intentDownloading(context: Context): Intent =
            Intent(context, UpdateActivity::class.java).putExtra(EXTRA_MODE, MODE_DOWNLOADING)

        fun intentReadyToInstall(context: Context, filePath: String, version: String): Intent =
            Intent(context, UpdateActivity::class.java)
                .putExtra(EXTRA_MODE, MODE_READY_TO_INSTALL)
                .putExtra(EXTRA_FILE_PATH, filePath)
                .putExtra(EXTRA_VERSION, version)

        fun intentUiTest(context: Context): Intent =
            Intent(context, UpdateActivity::class.java).putExtra(EXTRA_MODE, MODE_UI_TEST)
    }
}
