package com.monsterrom.updater.ui

import android.Manifest
import android.animation.AnimatorSet
import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Intent
import android.content.res.Configuration
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.view.animation.PathInterpolator
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.lifecycleScope
import com.monsterrom.updater.R
import java.security.MessageDigest
import com.monsterrom.updater.data.AppUpdateInfo
import com.monsterrom.updater.BuildConfig
import androidx.core.content.FileProvider
import android.provider.Settings
import android.text.InputType
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import com.monsterrom.updater.data.ChannelCrypto
import com.monsterrom.updater.data.PrefManager
import com.monsterrom.updater.data.RomUpdateInfo
import com.monsterrom.updater.databinding.ActivityMainBinding
import com.monsterrom.updater.service.DownloadState
import com.monsterrom.updater.service.OtaDownloadService
import com.monsterrom.updater.service.UpdateCheckWorker
import com.monsterrom.updater.utils.RootUtils
import com.monsterrom.updater.utils.SystemUtils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var prefs: PrefManager
    private var hasRoot = false
    private var rootPromptDismissed = false
    private var rootPromptDialog: AlertDialog? = null

    private val notifPermLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { }

    private val localZipPicker = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            importLocalZip(uri)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent.getBooleanExtra(EXTRA_DEBUG_DOWNLOAD_UI_TEST, false)) {
            startDownloadUiTest()
        } else if (intent.getBooleanExtra(EXTRA_CHECK_AFTER_CHANNEL_SWITCH, false)) {
            checkForUpdates()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        setContentView(binding.root)
        applyFullscreenIfNeeded()
        ViewCompat.setOnApplyWindowInsetsListener(binding.rootContainer) { _, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())

            (binding.floatingToolbar.layoutParams as? android.view.ViewGroup.MarginLayoutParams)?.let {
                it.topMargin = bars.top
                it.leftMargin = bars.left
                it.rightMargin = bars.right
                binding.floatingToolbar.layoutParams = it
            }
            val dm = resources.displayMetrics
            val cfg = resources.configuration
            val screenWidthDp = cfg.screenWidthDp.toFloat()
            val screenHeightDp = cfg.screenHeightDp.toFloat()
            val isLand = cfg.orientation == Configuration.ORIENTATION_LANDSCAPE
            val smallSpacingDp = resources.getDimension(R.dimen.spacing_horizontal_small) / dm.density
            val largeSpacingDp = resources.getDimension(R.dimen.spacing_horizontal_large) / dm.density
            val progressBtnWidthDp = when {
                screenWidthDp >= 860f && isLand -> minOf(860f, screenWidthDp * 0.86f)
                isLand -> screenWidthDp - (smallSpacingDp * 2f)
                screenWidthDp >= 589f && screenHeightDp >= 411f -> (screenWidthDp * 0.86f) - (largeSpacingDp * 2f)
                else -> screenWidthDp - (largeSpacingDp * 2f)
            }
            val marginBetweenDp = resources.getDimension(R.dimen.horizontal_margin_between_buttons) / dm.density
            val availDp = (progressBtnWidthDp - marginBetweenDp).coerceAtLeast(160f)
            val tvMin = android.util.TypedValue().also { resources.getValue(R.dimen.button_min_width_ratio, it, true) }
            val tvMax = android.util.TypedValue().also { resources.getValue(R.dimen.button_max_width_ratio, it, true) }
            val minBtnPx = (availDp * tvMin.float * dm.density).toInt()
            val maxBtnPx = (availDp * tvMax.float * dm.density).toInt()
            binding.btnPrimary.minWidth = minBtnPx
            binding.btnPrimary.maxWidth = maxBtnPx

            val screenHeightNoInsets = (dm.heightPixels - bars.top - bars.bottom).coerceAtLeast(0)
            val fivePercent = (screenHeightNoInsets * 0.05).toInt()
            (binding.singleButtonFrame.layoutParams as? android.view.ViewGroup.MarginLayoutParams)?.let { mlp ->
                mlp.bottomMargin = bars.bottom + fivePercent
                binding.singleButtonFrame.layoutParams = mlp
            }
            insets
        }

        prefs = PrefManager(this)
        setSupportActionBar(binding.toolbar)
        binding.toolbar.background = null
        supportActionBar?.apply {
            setDisplayHomeAsUpEnabled(true)
            setDisplayShowTitleEnabled(false)
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            notifPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }

        UpdateCheckWorker.schedule(this, prefs.checkIntervalDays)

        refreshDeviceInfo()
        setupStartScreen()
        if (intent?.getBooleanExtra(EXTRA_DEBUG_DOWNLOAD_UI_TEST, false) == true) {
            startDownloadUiTest()
        } else if (OtaDownloadService.state.value is DownloadState.Downloading || OtaDownloadService.state.value is DownloadState.Paused) {
            startActivity(UpdateActivity.intentDownloading(this))
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        applyFullscreenIfNeeded()
        ViewCompat.requestApplyInsets(binding.rootContainer)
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

    override fun onResume() {
        super.onResume()
        refreshDeviceInfo()
        refreshDeviceInfo()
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
                showUpdateChannelMenu()
                true
            }
            R.id.action_last_update -> {
                startActivity(Intent(this, LastUpdateActivity::class.java))
                true
            }
            R.id.action_software_info -> {
                showSoftwareInformationDialog()
                true
            }
            R.id.action_local_update -> {
                localZipPicker.launch(arrayOf("application/zip", "application/octet-stream", "*/*"))
                true
            }
            R.id.action_settings -> {
                startActivity(Intent(this, SettingsActivity::class.java))
                true
            }
            else -> super.onOptionsItemSelected(item)
        }
    }

    @SuppressLint("RestrictedApi")
    private fun showUpdateChannelMenu() {
        UpdateChannelMenuHelper.show(this, binding.toolbar, binding.floatingToolbar, prefs) {
            checkForUpdates()
        }
    }

    private fun showInternalTestPasswordDialog() {
        val density = resources.displayMetrics.density
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val padH = (24 * density).toInt()
            val padV = (12 * density).toInt()
            setPadding(padH, padV, padH, 0)
        }
        val input = EditText(this).apply {
            hint = getString(R.string.channel_password_hint)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            isSingleLine = true
        }
        val statusText = TextView(this).apply {
            visibility = View.GONE
            setTextColor(getColor(android.R.color.holo_red_light))
            setPadding(0, (8 * density).toInt(), 0, 0)
        }
        container.addView(input)
        container.addView(statusText)

        val dialog = AlertDialog.Builder(this)
            .setTitle(R.string.channel_password_title)
            .setView(container)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(android.R.string.ok, null)
            .create()

        dialog.setOnShowListener {
            val positiveBtn = dialog.getButton(AlertDialog.BUTTON_POSITIVE)
            positiveBtn.setOnClickListener {
                val password = input.text?.toString().orEmpty()
                if (password.isEmpty()) {
                    statusText.text = getString(R.string.channel_password_empty)
                    statusText.visibility = View.VISIBLE
                    return@setOnClickListener
                }
                positiveBtn.isEnabled = false
                input.isEnabled = false
                statusText.setTextColor(getColor(android.R.color.darker_gray))
                statusText.text = getString(R.string.channel_verifying)
                statusText.visibility = View.VISIBLE

                val device = if (prefs.simEnabled) prefs.simDevice else SystemUtils.getDeviceCodename()
                val internalUrl = prefs.resolveInternalTestJsonUrl(device)

                lifecycleScope.launch(Dispatchers.IO) {
                    var conn: HttpURLConnection? = null
                    try {
                        conn = SystemUtils.openHttpConnectionWithRedirects(internalUrl, 15_000, 15_000)
                        if (conn.responseCode !in 200..299) {
                            throw IllegalStateException("HTTP ${conn.responseCode}")
                        }
                        val rawBody = conn.inputStream.bufferedReader().use { it.readText() }
                        if (!ChannelCrypto.isEncryptedPayload(rawBody)) {
                            throw IllegalStateException("Encrypted channel manifest required")
                        }
                        val (_, derivedKeyB64) = ChannelCrypto.decryptPayloadWithPassword(rawBody, password)
                        val encPw = ChannelCrypto.encryptPasswordForStorage(password)
                        withContext(Dispatchers.Main) {
                            prefs.internalTestKeyBase64 = derivedKeyB64
                            prefs.internalTestPwEncBase64 = encPw
                            prefs.updateChannel = PrefManager.CHANNEL_INTERNAL_TEST
                            invalidateOptionsMenu()
                            dialog.dismiss()
                            Toast.makeText(this@MainActivity, R.string.channel_switched_internal, Toast.LENGTH_SHORT).show()
                            checkForUpdates()
                        }
                    } catch (e: javax.crypto.AEADBadTagException) {
                        withContext(Dispatchers.Main) {
                            positiveBtn.isEnabled = true
                            input.isEnabled = true
                            statusText.setTextColor(getColor(android.R.color.holo_red_light))
                            statusText.text = getString(R.string.channel_password_wrong)
                            statusText.visibility = View.VISIBLE
                        }
                    } catch (e: Exception) {
                        withContext(Dispatchers.Main) {
                            positiveBtn.isEnabled = true
                            input.isEnabled = true
                            statusText.setTextColor(getColor(android.R.color.holo_red_light))
                            statusText.text = getString(R.string.channel_fetch_failed, e.message ?: internalUrl)
                            statusText.visibility = View.VISIBLE
                        }
                    } finally {
                        conn?.disconnect()
                    }
                }
            }
        }
        dialog.show()
    }

    private fun showLastUpdateDialog() {
        val sb = StringBuilder()
        sb.append(getString(R.string.last_update_successful))
        sb.append("\n• ").append(getString(R.string.sw_info_current, SystemUtils.getInstalledVersion()))
        sb.append("\n• ").append(getString(R.string.sw_info_build_date, SystemUtils.getFormattedBuildDate()))
        sb.append("\n• ").append(getString(R.string.sw_info_updater, BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE))
        val spl = Build.VERSION.SECURITY_PATCH
        if (spl.isNotBlank()) {
            sb.append("\n• ").append(getString(R.string.sw_info_patch, spl))
        }
        AlertDialog.Builder(this)
            .setTitle(R.string.menu_last_update)
            .setMessage(sb.toString())
            .setPositiveButton(android.R.string.ok, null)
            .show()
    }

    private fun showSoftwareInformationDialog() {
        val sb = StringBuilder()
        sb.append("• ").append(getString(R.string.sw_info_android, Build.VERSION.RELEASE))
        sb.append("\n• ").append(getString(R.string.sw_info_current, SystemUtils.getInstalledVersion()))
        val spl = Build.VERSION.SECURITY_PATCH
        if (spl.isNotBlank()) {
            sb.append("\n• ").append(getString(R.string.sw_info_patch, spl))
        }
        sb.append("\n• ").append(getString(R.string.sw_info_build_date, SystemUtils.getFormattedBuildDate()))
        sb.append("\n• ").append(getString(R.string.sw_info_updater, BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE))
        AlertDialog.Builder(this)
            .setTitle(R.string.menu_software_info)
            .setMessage(sb.toString())
            .setPositiveButton(android.R.string.ok, null)
            .show()
    }

    private fun applyFloatingItemBgState(show: Boolean) {
        for (i in 0 until binding.floatingToolbar.childCount) {
            val child = binding.floatingToolbar.getChildAt(i)
            if (child.javaClass.simpleName == "SeslProjectionView") {
                child.visibility = if (show) View.VISIBLE else View.GONE
            }
        }
        if (show) {
            binding.floatingToolbar.showFloatingItemBackground(true, false)
            binding.floatingToolbar.startFloatingItemBackgroundRectAnimation(false)
        } else {
            binding.floatingToolbar.showFloatingItemBackground(false, false)
        }
    }

    private fun setToolbarCircleBackground(enabled: Boolean) {
        applyFloatingItemBgState(enabled)
        binding.floatingToolbar.post { applyFloatingItemBgState(false) }
    }

    private fun setupStartScreen() {
        setToolbarCircleBackground(false)
        val rawVersion = SystemUtils.getInstalledVersion()
        val cleanVersion = rawVersion.substringBefore("-").trimEnd('+')
        val strippedVersion = cleanVersion.replaceFirst(Regex("^MonsterROM\\s*", RegexOption.IGNORE_CASE), "")
        binding.tvInformationOneui.text = "MonsterROM\n$strippedVersion"

        val currentBuildId = "${SystemUtils.getInstalledVersion()}|${Build.FINGERPRINT}"
        val savedPath = prefs.downloadedZipPath
        if (!savedPath.isNullOrBlank() && File(savedPath).exists()) {
            val fromBuild = prefs.downloadedFromBuild
            if (!fromBuild.isNullOrBlank() && fromBuild != currentBuildId) {
                File(savedPath).delete()
                prefs.downloadedZipPath = null
                prefs.downloadedVersion = null
                prefs.downloadedFromBuild = null
                OtaDownloadService.resetState()
            } else {
                binding.heroContainer.visibility = View.VISIBLE
                binding.singleButtonFrame.visibility = View.VISIBLE
                binding.btnPrimary.setText(R.string.btn_install)
                binding.btnPrimary.setOnClickListener {
                    startActivity(
                        InstallConfirmActivity.intent(
                            this,
                            savedPath,
                            prefs.downloadedVersion ?: "MonsterROM"
                        )
                    )
                }
                startSamsungEntryAnimations()
                return
            }
        }

        binding.heroContainer.visibility = View.VISIBLE
        binding.singleButtonFrame.visibility = View.VISIBLE
        binding.btnPrimary.setText(R.string.btn_check)
        binding.btnPrimary.setOnClickListener { checkForUpdates() }

        startSamsungEntryAnimations()
    }

    /** Exact S25 UpdateCheckActivity entry animation timings and interpolator. */
    private fun startSamsungEntryAnimations() {
        val interpolator = PathInterpolator(0.25f, 0.0f, 0.25f, 1.0f)

        val titleAlpha = ObjectAnimator.ofFloat(binding.tvInformationOneui, "alpha", 0f, 1f).apply {
            duration = 1000L
            this.interpolator = interpolator
        }
        val glowAlpha = ObjectAnimator.ofFloat(binding.imageviewOneui, "alpha", 0f, 1f).apply {
            duration = 1000L
            this.interpolator = interpolator
        }
        val glowScaleX = ObjectAnimator.ofFloat(binding.imageviewOneui, "scaleX", 0f, 1f).apply {
            duration = 1500L
            this.interpolator = interpolator
        }
        val glowScaleY = ObjectAnimator.ofFloat(binding.imageviewOneui, "scaleY", 0f, 1f).apply {
            duration = 1500L
            this.interpolator = interpolator
        }
        val btnAlpha = ObjectAnimator.ofFloat(binding.btnPrimary, "alpha", 0f, 1f).apply {
            duration = 1000L
            this.interpolator = interpolator
        }

        AnimatorSet().apply {
            playTogether(titleAlpha, glowAlpha, glowScaleX, glowScaleY, btnAlpha)
            start()
        }
    }

    /** Exact S25 NoUpdatableVersionActivity body fade-in animation. */
    private fun animateBodyMessage(text: String) {
        binding.tvInformationBody.text = text
        binding.tvInformationBody.alpha = 0f
        ObjectAnimator.ofFloat(binding.tvInformationBody, "alpha", 0f, 1f).apply {
            duration = 667L
            startDelay = 133L
            interpolator = PathInterpolator(0.7f, 0.0f, 0.83f, 0.83f)
            start()
        }
    }

    private var textFadeAnimator: ValueAnimator? = null

    private fun setCheckingState(checking: Boolean) {
        binding.btnPrimary.isEnabled = !checking
        binding.progressCircle.animate().cancel()
        textFadeAnimator?.cancel()
        val solidText = 0xFFFAFAFF.toInt()
        val transparentText = 0x00FAFAFF
        if (checking) {
            if (binding.btnPrimary.width > 0) {
                binding.btnPrimary.minWidth = binding.btnPrimary.width
            }
            textFadeAnimator = ValueAnimator.ofArgb(binding.btnPrimary.currentTextColor, transparentText).apply {
                duration = 120L
                addUpdateListener { binding.btnPrimary.setTextColor(it.animatedValue as Int) }
                start()
            }
            binding.progressCircle.alpha = 0f
            binding.progressCircle.visibility = View.VISIBLE
            binding.progressCircle.animate()
                .alpha(1f)
                .setStartDelay(60L)
                .setDuration(160L)
                .start()
        } else {
            binding.btnPrimary.setTextColor(transparentText)
            val fadeInText = {
                textFadeAnimator?.cancel()
                textFadeAnimator = ValueAnimator.ofArgb(transparentText, solidText).apply {
                    duration = 200L
                    addUpdateListener { binding.btnPrimary.setTextColor(it.animatedValue as Int) }
                    start()
                }
                binding.btnPrimary.post { binding.btnPrimary.minWidth = 0 }
            }
            if (binding.progressCircle.visibility == View.VISIBLE) {
                binding.progressCircle.animate()
                    .alpha(0f)
                    .setStartDelay(0L)
                    .setDuration(150L)
                    .withEndAction {
                        binding.progressCircle.visibility = View.GONE
                        fadeInText()
                    }
                    .start()
            } else {
                binding.progressCircle.visibility = View.GONE
                binding.btnPrimary.setTextColor(solidText)
                binding.btnPrimary.post { binding.btnPrimary.minWidth = 0 }
            }
        }
    }

    private fun refreshDeviceInfo() {
        lifecycleScope.launch(Dispatchers.IO) {
            val granted = RootUtils.isRootAvailable()
            hasRoot = granted
            if (!granted && !rootPromptDismissed && intent?.getBooleanExtra(EXTRA_DEBUG_DOWNLOAD_UI_TEST, false) != true) {
                withContext(Dispatchers.Main) {
                    if (!isFinishing && !isDestroyed && rootPromptDialog?.isShowing != true) {
                        showKernelSuRootDialog()
                    }
                }
            }
        }
    }

    private fun showKernelSuRootDialog() {
        val ksuIntent = packageManager.getLaunchIntentForPackage("com.rifsxd.ksunext")
            ?: packageManager.getLaunchIntentForPackage("me.weishu.kernelsu")
        val builder = AlertDialog.Builder(this)
            .setTitle(R.string.root_prompt_title)
            .setMessage(R.string.root_prompt_message)
            .setOnCancelListener { rootPromptDismissed = true }
        if (ksuIntent != null) {
            builder
                .setNegativeButton(R.string.btn_later) { _, _ -> rootPromptDismissed = true }
                .setPositiveButton(R.string.btn_open_kernelsu) { _, _ ->
                    rootPromptDismissed = false
                    startActivity(ksuIntent)
                }
        } else {
            builder.setPositiveButton(android.R.string.ok) { _, _ -> rootPromptDismissed = true }
        }
        rootPromptDialog = builder.show()
    }

    private fun checkForUpdates() {
        setCheckingState(true)
        val checkStartMs = android.os.SystemClock.elapsedRealtime()
        binding.tvInformationBody.alpha = 0f

        val device = if (prefs.simEnabled) prefs.simDevice else SystemUtils.getDeviceCodename()
        val currentVersion = if (prefs.simEnabled) prefs.simVersion else SystemUtils.getInstalledVersion()
        fun fetchManifestBody(targetUrl: String): String {
            var conn: HttpURLConnection? = null
            try {
                conn = SystemUtils.openHttpConnectionWithRedirects(targetUrl, 15_000, 15_000)
                if (conn.responseCode !in 200..299) {
                    throw IllegalStateException("HTTP ${conn.responseCode}")
                }
                val rawBody = conn.inputStream.bufferedReader().use { it.readText() }
                return prefs.decodeManifestBody(rawBody)
            } finally {
                conn?.disconnect()
            }
        }

        lifecycleScope.launch(Dispatchers.IO) {
            try {
                val installedVersion = SystemUtils.getInstalledVersion()
                val installedEntry: RomUpdateInfo?
                val matchedUpdate: RomUpdateInfo?
                if (prefs.isPreReleaseChannel()) {
                    val relResult = runCatching { fetchManifestBody(prefs.resolveReleaseJsonUrl(device)) }
                    val preResult = runCatching { fetchManifestBody(prefs.resolvePreReleaseJsonUrl(device)) }
                    if (relResult.isFailure && preResult.isFailure) {
                        throw (preResult.exceptionOrNull() ?: relResult.exceptionOrNull()!!)
                    }
                    val relBody = relResult.getOrNull()
                    val preBody = preResult.getOrNull()
                    val relInstalled = relBody?.let { RomUpdateInfo.findInstalledEntry(it, installedVersion) }
                    val preInstalled = preBody?.let { RomUpdateInfo.findInstalledEntry(it, installedVersion) }
                    installedEntry = preInstalled ?: relInstalled
                    val relMatch = relBody?.let { RomUpdateInfo.findMatchingUpdate(it, currentVersion) }
                    val preMatch = preBody?.let { RomUpdateInfo.findMatchingUpdate(it, currentVersion) }
                    matchedUpdate = RomUpdateInfo.pickNewerUpdate(relMatch, preMatch)
                } else {
                    val body = fetchManifestBody(prefs.resolveJsonUrl(device))
                    installedEntry = RomUpdateInfo.findInstalledEntry(body, installedVersion)
                    matchedUpdate = RomUpdateInfo.findMatchingUpdate(body, currentVersion)
                }
                if (installedEntry != null) {
                    prefs.lastInstalledLatest = SystemUtils.getBuildDateYyyymmdd()
                    prefs.lastInstalledChangelog = installedEntry.changelogMd
                    prefs.lastInstalledSize = installedEntry.fileSize
                }
                val appUpdate = fetchAppUpdateSafe()
                val remainingMs = 900L - (android.os.SystemClock.elapsedRealtime() - checkStartMs)
                if (remainingMs > 0L) delay(remainingMs)

                withContext(Dispatchers.Main) {
                    setCheckingState(false)
                    if (appUpdate != null && appUpdate.versionCode > BuildConfig.VERSION_CODE && appUpdate.downloadUrl.isNotBlank()) {
                        binding.btnPrimary.setText(R.string.btn_check)
                        binding.btnPrimary.setOnClickListener { checkForUpdates() }
                        val ver = appUpdate.versionName.ifBlank { appUpdate.versionCode.toString() }
                        animateBodyMessage(getString(R.string.app_update_title, ver))
                        showAppUpdateDialog(appUpdate) {
                            if (matchedUpdate != null) {
                                prefs.savePendingUpdateInfo(matchedUpdate)
                                startActivity(UpdateActivity.intentDownloadConfirm(this@MainActivity))
                            } else {
                                renderUpToDate()
                            }
                        }
                    } else if (matchedUpdate != null) {
                        prefs.savePendingUpdateInfo(matchedUpdate)
                        startActivity(UpdateActivity.intentDownloadConfirm(this@MainActivity))
                    } else {
                        renderUpToDate()
                    }
                }
            } catch (e: Exception) {
                val remainingMs = 900L - (android.os.SystemClock.elapsedRealtime() - checkStartMs)
                if (remainingMs > 0L) delay(remainingMs)
                withContext(Dispatchers.Main) {
                    setCheckingState(false)
                    binding.btnPrimary.setText(R.string.btn_check)
                    binding.btnPrimary.setOnClickListener { checkForUpdates() }
                    animateBodyMessage("${getString(R.string.status_error)}: ${e.message ?: prefs.resolveJsonUrl(device)}")
                }
            }
        }
    }

    private fun renderUpToDate() {
        setToolbarCircleBackground(false)
        binding.heroContainer.visibility = View.VISIBLE
        binding.singleButtonFrame.visibility = View.VISIBLE
        binding.btnPrimary.setText(R.string.btn_check)
        binding.btnPrimary.setOnClickListener { checkForUpdates() }
        animateBodyMessage(getString(R.string.status_up_to_date))
    }

    private fun startDownloadUiTest() {
        OtaDownloadService.resetState()
        startActivity(UpdateActivity.intentUiTest(this))
    }

    private fun getDisplayName(uri: Uri): String? {
        return contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }
    }

    private fun validateLocalOtaZip(zipFile: File, displayName: String?): Pair<String?, String?> {
        return try {
            java.util.zip.ZipFile(zipFile).use { zf ->
                val hasUpdaterBinary = zf.getEntry("META-INF/com/google/android/update-binary") != null
                if (!hasUpdaterBinary) {
                    return null to getString(R.string.local_zip_not_ota)
                }

                fun readProps(entryName: String): Map<String, String> {
                    val entry = zf.getEntry(entryName) ?: return emptyMap()
                    return zf.getInputStream(entry).bufferedReader().useLines { lines ->
                        lines.mapNotNull { line ->
                            val idx = line.indexOf('=')
                            if (idx > 0) line.substring(0, idx).trim() to line.substring(idx + 1).trim() else null
                        }.toMap()
                    }
                }

                val buildInfo = readProps("build_info.txt")
                val metadata = readProps("META-INF/com/android/metadata")

                val currentDevice = SystemUtils.getDeviceCodename()
                val zipDevice = buildInfo["device"].orEmpty().ifBlank { metadata["pre-device"].orEmpty() }
                if (zipDevice.isNotBlank() && !zipDevice.equals(currentDevice, ignoreCase = true)) {
                    return null to getString(R.string.local_zip_wrong_device, zipDevice, currentDevice)
                }

                val installedVersion = SystemUtils.getInstalledVersion()
                val installedTs = SystemUtils.getSystemProperty("ro.unica.timestamp")
                    .ifEmpty { SystemUtils.getSystemProperty("ro.build.date.utc") }

                val incTs = buildInfo["incremental"].orEmpty()
                if (incTs.isNotBlank() && !incTs.equals("false", ignoreCase = true) && installedTs.isNotBlank() && incTs != installedTs) {
                    return null to getString(R.string.local_zip_wrong_base, installedVersion)
                }

                val name = displayName.orEmpty().trim()
                val versionPattern = Regex("""^MonsterROM_(\d+\.\d+\.\d+-[0-9a-fA-F]+)-(\d+\.\d+\.\d+-[0-9a-fA-F]+)(?:-sign)?\.zip$""", RegexOption.IGNORE_CASE)
                val match = versionPattern.matchEntire(name)
                if (match != null) {
                    val expectedSource = match.groupValues[1]
                    if (!expectedSource.equals(installedVersion, ignoreCase = true)) {
                        return null to getString(R.string.local_zip_wrong_base, installedVersion)
                    }
                }

                val detectedVersion = buildInfo["version"]?.takeIf { it.isNotBlank() }
                    ?: match?.groupValues?.getOrNull(2)
                    ?: "Local ZIP"
                detectedVersion to null
            }
        } catch (_: Exception) {
            null to getString(R.string.local_zip_not_ota)
        }
    }

    private fun importLocalZip(uri: Uri) {
        setCheckingState(true)
        animateBodyMessage(getString(R.string.local_import_copying))

        lifecycleScope.launch(Dispatchers.IO) {
            var target: File? = null
            try {
                val displayName = getDisplayName(uri)
                val outDir = SystemUtils.getDownloadDir(this@MainActivity)
                target = File(outDir, "local_update.zip")
                contentResolver.openInputStream(uri)?.use { input ->
                    java.io.BufferedOutputStream(FileOutputStream(target), 512 * 1024).use { output ->
                        input.copyTo(output, 262_144)
                    }
                } ?: throw IllegalStateException("Cannot open URI")

                val (detectedVersion, errorMsg) = validateLocalOtaZip(target, displayName)
                if (errorMsg != null || detectedVersion == null) {
                    target.delete()
                    withContext(Dispatchers.Main) {
                        setCheckingState(false)
                        setupStartScreen()
                        AlertDialog.Builder(this@MainActivity)
                            .setTitle(R.string.local_zip_incompatible_title)
                            .setMessage(errorMsg ?: getString(R.string.local_zip_not_ota))
                            .setPositiveButton(android.R.string.ok, null)
                            .show()
                    }
                    return@launch
                }

                prefs.downloadedZipPath = target.absolutePath
                prefs.downloadedVersion = detectedVersion
                prefs.downloadedFromBuild = "${SystemUtils.getInstalledVersion()}|${Build.FINGERPRINT}"
                withContext(Dispatchers.Main) {
                    setCheckingState(false)
                    startActivity(InstallConfirmActivity.intent(this@MainActivity, target.absolutePath, detectedVersion))
                }
            } catch (e: Exception) {
                target?.delete()
                withContext(Dispatchers.Main) {
                    setCheckingState(false)
                    binding.btnPrimary.setText(R.string.btn_check)
                    binding.btnPrimary.setOnClickListener { checkForUpdates() }
                    animateBodyMessage(e.message ?: "Import failed")
                }
            }
        }
    }

    private fun fetchAppUpdateSafe(): AppUpdateInfo? {
        var conn: HttpURLConnection? = null
        return try {
            val checkUrl = "${PrefManager.DEFAULT_APP_UPDATE_URL}?t=${System.currentTimeMillis()}"
            conn = SystemUtils.openHttpConnectionWithRedirects(checkUrl, 10_000, 10_000)
            if (conn.responseCode !in 200..299) return null
            val raw = conn.inputStream.bufferedReader().use { it.readText() }
            AppUpdateInfo.fromJson(raw)
        } catch (e: Exception) {
            android.util.Log.w("MonsterUpdater", "App update check failed", e)
            null
            }
    }

    private fun showAppUpdateDialog(appUpdate: AppUpdateInfo, onLater: (() -> Unit)? = null) {
        val versionLabel = appUpdate.versionName.ifBlank { appUpdate.versionCode.toString() }
        val message = buildString {
            append(getString(R.string.app_update_message))
            if (appUpdate.changelog.isNotBlank()) {
                append("\n\n")
                append(appUpdate.changelog)
            }
        }
        AlertDialog.Builder(this)
            .setTitle(getString(R.string.app_update_title, versionLabel))
            .setMessage(message)
            .setPositiveButton(R.string.app_update_btn_update) { _, _ ->
                downloadAndInstallAppUpdate(appUpdate)
            }
            .setNegativeButton(R.string.btn_later) { _, _ ->
                onLater?.invoke()
            }
            .setOnCancelListener {
                onLater?.invoke()
            }
            .show()
    }

    private fun downloadAndInstallAppUpdate(appUpdate: AppUpdateInfo) {
        if (!hasRoot && !packageManager.canRequestPackageInstalls()) {
            Toast.makeText(this, R.string.app_update_install_permission, Toast.LENGTH_LONG).show()
            startActivity(
                Intent(
                    Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:$packageName")
                )
            )
            return
        }

        Toast.makeText(this, R.string.app_update_downloading, Toast.LENGTH_SHORT).show()
        lifecycleScope.launch(Dispatchers.IO) {
            var conn: HttpURLConnection? = null
            try {
                val updatesDir = File(cacheDir, "updates").apply { mkdirs() }
                val apkFile = File(updatesDir, "MonsterUpdater.apk")
                val tmpFile = File(updatesDir, "MonsterUpdater.apk.tmp")

                val sep = if ("?" in appUpdate.downloadUrl) "&" else "?"
                var lastDlError: Exception? = null
                var downloadedOk = false
                for (attempt in 1..3) {
                    try {
                        tmpFile.delete()
                        conn?.disconnect()
                        conn = SystemUtils.openHttpConnectionWithRedirects(
                            "${appUpdate.downloadUrl}${sep}t=${System.currentTimeMillis()}",
                            20_000,
                            60_000,
                            extraHeaders = mapOf("Accept-Encoding" to "identity", "Connection" to "close"),
                        )
                        if (conn.responseCode !in 200..299) {
                            throw IllegalStateException("HTTP ${conn.responseCode}")
                        }
                        conn.inputStream.use { input ->
                            tmpFile.outputStream().use { output ->
                                input.copyTo(output)
                            }
                        }
                        downloadedOk = true
                        break
                    } catch (e: Exception) {
                        lastDlError = e
                        if (attempt < 3) Thread.sleep(1_200L * attempt)
                    }
                }
                if (!downloadedOk) {
                    throw (lastDlError ?: IllegalStateException("Download failed"))
                }
                if (appUpdate.sha256.isNotBlank()) {
                    val digest = MessageDigest.getInstance("SHA-256")
                    tmpFile.inputStream().use { input ->
                        val buf = ByteArray(8192)
                        while (true) {
                            val read = input.read(buf)
                            if (read <= 0) break
                            digest.update(buf, 0, read)
                        }
                    }
                    val actual = digest.digest().joinToString("") { "%02x".format(it) }
                    if (!actual.equals(appUpdate.sha256, ignoreCase = true)) {
                        tmpFile.delete()
                        throw IllegalStateException("SHA-256 mismatch")
                    }
                }
                if (apkFile.exists()) apkFile.delete()
                tmpFile.renameTo(apkFile)

                val rootAvailable = RootUtils.isRootAvailable()
                hasRoot = rootAvailable
                if (rootAvailable) {
                    withContext(Dispatchers.Main) {
                        Toast.makeText(this@MainActivity, R.string.app_update_installing, Toast.LENGTH_SHORT).show()
                    }
                    val ok = RootUtils.installApkViaRoot(
                        apkFile.absolutePath,
                        "${BuildConfig.APPLICATION_ID}/${MainActivity::class.java.name}"
                    )
                    if (!ok) {
                        throw IllegalStateException("Root install failed")
                    }
                } else {
                    val apkUri = FileProvider.getUriForFile(
                        this@MainActivity,
                        "${BuildConfig.APPLICATION_ID}.fileprovider",
                        apkFile
                    )
                    val installIntent = Intent(Intent.ACTION_VIEW).apply {
                        setDataAndType(apkUri, "application/vnd.android.package-archive")
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    withContext(Dispatchers.Main) {
                        startActivity(installIntent)
                    }
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    Toast.makeText(
                        this@MainActivity,
                        "${getString(R.string.app_update_failed)}: ${e.message ?: "error"}",
                        Toast.LENGTH_LONG
                    ).show()
                }
            }
        }
    }

    companion object {
        const val EXTRA_DEBUG_DOWNLOAD_UI_TEST = "extra_debug_download_ui_test"
        const val EXTRA_CHECK_AFTER_CHANNEL_SWITCH = "extra_check_after_channel_switch"
    }
}
