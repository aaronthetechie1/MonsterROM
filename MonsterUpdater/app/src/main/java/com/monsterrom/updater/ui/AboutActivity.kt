package com.monsterrom.updater.ui

import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Path
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.Menu
import android.view.MenuItem
import android.view.ViewGroup
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import com.monsterrom.updater.BuildConfig
import com.monsterrom.updater.R
import com.monsterrom.updater.data.PrefManager
import com.monsterrom.updater.databinding.ActivityAboutBinding

class AboutActivity : AppCompatActivity() {

    private lateinit var binding: ActivityAboutBinding
    private var versionTapCount = 0
    private var activeToast: Toast? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityAboutBinding.inflate(layoutInflater)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        setContentView(binding.root)

        ViewCompat.setOnApplyWindowInsetsListener(binding.aboutCoordinator) { _, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            (binding.floatingToolbar.layoutParams as? ViewGroup.MarginLayoutParams)?.let {
                it.topMargin = bars.top
                it.leftMargin = bars.left
                it.rightMargin = bars.right
                binding.floatingToolbar.layoutParams = it
            }
            binding.aboutScroll.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }

        setSupportActionBar(binding.toolbar)
        binding.toolbar.background = null
        supportActionBar?.apply {
            setDisplayHomeAsUpEnabled(true)
            setDisplayShowTitleEnabled(false)
        }

        binding.floatingToolbar.showFloatingItemBackground(false, false)
        binding.floatingToolbar.setNestedScrollView(binding.aboutScroll)

        val iconSizePx = (72f * resources.displayMetrics.density).toInt()
        binding.aboutAppIcon.setImageDrawable(loadOneUiSquircleIcon(iconSizePx))
        binding.aboutAppVersion.text = getString(R.string.about_version_format, BuildConfig.VERSION_NAME)

        val prefs = PrefManager(this)
        binding.aboutAppVersion.setOnClickListener {
            if (prefs.debugUnlocked) {
                showToast(getString(R.string.debug_already_unlocked))
                return@setOnClickListener
            }
            versionTapCount++
            if (versionTapCount >= 7) {
                prefs.debugUnlocked = true
                showToast(getString(R.string.debug_unlocked))
            } else if (versionTapCount >= 3) {
                val remaining = 7 - versionTapCount
                showToast(getString(R.string.debug_steps_remaining, remaining))
            }
        }
    }

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        menuInflater.inflate(R.menu.menu_about, menu)
        return true
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        if (item.itemId == R.id.action_app_info) {
            val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                data = Uri.fromParts("package", packageName, null)
            }
            startActivity(intent)
            return true
        }
        return super.onOptionsItemSelected(item)
    }

    override fun onSupportNavigateUp(): Boolean {
        finish()
        return true
    }

    private fun showToast(message: String) {
        activeToast?.cancel()
        activeToast = Toast.makeText(this, message, Toast.LENGTH_SHORT).also { it.show() }
    }

    private fun loadOneUiSquircleIcon(sizePx: Int): Drawable {
        try {
            val method = PackageManager::class.java.getMethod(
                "semGetApplicationIconForIconTray",
                ApplicationInfo::class.java,
                Int::class.javaPrimitiveType,
            )
            val trayIcon = method.invoke(packageManager, applicationInfo, 1) as? Drawable
            if (trayIcon != null) {
                return trayIcon
            }
        } catch (_: Throwable) {
            // Fallback below on non-OneUI frameworks
        }

        val rawIcon = applicationInfo.loadIcon(packageManager)
        val bitmap = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val s = sizePx.toFloat()
        val c = s * 0.12f
        val half = s * 0.5f
        val squirclePath = Path().apply {
            moveTo(half, 0f)
            cubicTo(c, 0f, 0f, c, 0f, half)
            cubicTo(0f, s - c, c, s, half, s)
            cubicTo(s - c, s, s, s - c, s, half)
            cubicTo(s, c, s - c, 0f, half, 0f)
            close()
        }
        canvas.clipPath(squirclePath)
        rawIcon.setBounds(0, 0, sizePx, sizePx)
        rawIcon.draw(canvas)
        return BitmapDrawable(resources, bitmap)
    }
}
