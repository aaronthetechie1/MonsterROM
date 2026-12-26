package com.monsterrom.updater.ui

import android.annotation.SuppressLint
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.view.animation.AlphaAnimation
import android.view.animation.Animation
import android.view.animation.AnimationSet
import android.view.animation.LinearInterpolator
import android.view.animation.PathInterpolator
import android.view.animation.ScaleAnimation
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.fragment.app.Fragment
import androidx.fragment.app.FragmentManager
import androidx.lifecycle.lifecycleScope
import androidx.preference.Preference
import androidx.preference.PreferenceFragmentCompat
import androidx.preference.PreferenceGroupAdapter
import androidx.preference.PreferenceScreen
import androidx.preference.PreferenceViewHolder
import androidx.recyclerview.widget.RecyclerView
import com.monsterrom.updater.R
import com.monsterrom.updater.data.PrefManager
import com.monsterrom.updater.databinding.ActivitySettingsBinding
import com.monsterrom.updater.service.UpdateCheckWorker
import com.monsterrom.updater.utils.RootUtils
import dev.oneuiproject.oneui.design.R as DesignR
import dev.oneuiproject.oneui.widget.TipPopup
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class SettingsActivity : AppCompatActivity(), PreferenceFragmentCompat.OnPreferenceStartFragmentCallback {

    private lateinit var binding: ActivitySettingsBinding

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivitySettingsBinding.inflate(layoutInflater)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        setContentView(binding.root)

        ViewCompat.setOnApplyWindowInsetsListener(binding.settingsCoordinator) { _, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            (binding.floatingToolbar.layoutParams as? ViewGroup.MarginLayoutParams)?.let {
                it.topMargin = bars.top
                it.leftMargin = bars.left
                it.rightMargin = bars.right
                binding.floatingToolbar.layoutParams = it
            }
            binding.appBar.setPadding(bars.left, bars.top, bars.right, 0)
            binding.settingsContainer.setPadding(bars.left, 0, bars.right, bars.bottom)
            insets
        }

        setSupportActionBar(binding.toolbar)
        binding.toolbar.background = null
        supportActionBar?.setDisplayHomeAsUpEnabled(true)

        binding.appBar.setUseFloatingToolbar(true)
        binding.appBar.addOnOffsetChangedListener { appBarLayout, verticalOffset ->
            val topInset = binding.appBar.paddingTop
            val collapsedTop = topInset
            val targetTop = (appBarLayout.height + verticalOffset - binding.floatingToolbar.height).coerceAtLeast(collapsedTop)
            binding.floatingToolbar.translationY = (targetTop - collapsedTop).toFloat()
        }
        binding.floatingToolbar.showFloatingItemBackground(false, false)

        supportFragmentManager.registerFragmentLifecycleCallbacks(
            object : FragmentManager.FragmentLifecycleCallbacks() {
                override fun onFragmentViewCreated(
                    fm: FragmentManager,
                    f: Fragment,
                    v: View,
                    savedInstanceState: Bundle?,
                ) {
                    if (f is PreferenceFragmentCompat) {
                        f.listView?.let { rv ->
                            rv.clipToPadding = false
                            rv.isNestedScrollingEnabled = true
                            binding.floatingToolbar.setRecyclerView(rv)
                        }
                    }
                }
            },
            false,
        )

        supportFragmentManager.addOnBackStackChangedListener {
            val isDebug = supportFragmentManager.findFragmentById(R.id.settings_container) is DebugPreferenceFragment
            val title = getString(if (isDebug) R.string.pref_cat_debug else R.string.settings_title)
            binding.collapsingToolbar.title = title
            binding.toolbar.title = title
            supportActionBar?.title = title
        }

        if (savedInstanceState == null) {
            supportFragmentManager.beginTransaction()
                .replace(R.id.settings_container, UpdaterPreferenceFragment())
                .commit()
        }
    }

    override fun onPreferenceStartFragment(
        caller: PreferenceFragmentCompat,
        pref: Preference,
    ): Boolean {
        val fragmentName = pref.fragment ?: return false
        val fragment = supportFragmentManager.fragmentFactory.instantiate(classLoader, fragmentName).apply {
            arguments = pref.extras
        }
        supportFragmentManager.beginTransaction()
            .replace(R.id.settings_container, fragment)
            .addToBackStack(null)
            .commit()
        return true
    }

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        menuInflater.inflate(R.menu.menu_settings, menu)
        return true
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        if (item.itemId == R.id.action_about) {
            startActivity(Intent(this, AboutActivity::class.java))
            return true
        }
        return super.onOptionsItemSelected(item)
    }

    override fun onSupportNavigateUp(): Boolean {
        if (supportFragmentManager.popBackStackImmediate()) {
            return true
        }
        finish()
        return true
    }

    class UpdaterPreferenceFragment : PreferenceFragmentCompat() {
        private var jsonUrlTip: TipPopup? = null

        override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
            setPreferencesFromResource(R.xml.preferences_updater, rootKey)
            updateDebugMenuVisibility()

            findPreference<Preference>(PrefManager.KEY_JSON_URL)?.let {
                val pm = PrefManager(requireContext())
                if (pm.jsonUrlTemplate == PrefManager.DEFAULT_JSON_URL) {
                    pm.jsonUrlTemplate = PrefManager.DEFAULT_JSON_URL
                }
            }

            findPreference<androidx.preference.SwitchPreferenceCompat>("show_app_on_app_screen")?.let { sw ->
                val pm = requireContext().packageManager
                val cn = ComponentName(requireContext(), "com.monsterrom.updater.LauncherActivity")
                sw.isChecked = pm.getComponentEnabledSetting(cn) == PackageManager.COMPONENT_ENABLED_STATE_ENABLED
                sw.setOnPreferenceChangeListener { _, newValue ->
                    val enabled = newValue as? Boolean ?: false
                    pm.setComponentEnabledSetting(
                        cn,
                        if (enabled) PackageManager.COMPONENT_ENABLED_STATE_ENABLED else PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                        PackageManager.DONT_KILL_APP,
                    )
                    true
                }
            }

            findPreference<Preference>(PrefManager.KEY_AUTO_CHECK)?.setOnPreferenceChangeListener { _, newValue ->
                val days = (newValue as? String)?.toLongOrNull() ?: 1L
                UpdateCheckWorker.schedule(requireContext(), days)
                true
            }
        }

        override fun onResume() {
            super.onResume()
            updateDebugMenuVisibility()
        }

        override fun onPause() {
            dismissJsonUrlTip()
            super.onPause()
        }

        override fun onDestroyView() {
            dismissJsonUrlTip()
            super.onDestroyView()
        }

        @SuppressLint("RestrictedApi")
        override fun onCreateAdapter(preferenceScreen: PreferenceScreen): RecyclerView.Adapter<*> {
            return object : PreferenceGroupAdapter(preferenceScreen) {
                override fun onBindViewHolder(holder: PreferenceViewHolder, position: Int) {
                    super.onBindViewHolder(holder, position)
                    if (getItem(position)?.key == PrefManager.KEY_JSON_URL) {
                        holder.findViewById(R.id.settings_json_url_tip_button)
                            ?.setOnClickListener(::showJsonUrlTip)
                    }
                }
            }
        }

        private fun dismissJsonUrlTip() {
            jsonUrlTip?.dismiss(false)
            jsonUrlTip = null
        }

        private fun showJsonUrlTip(anchor: View) {
            dismissJsonUrlTip()
            if (!anchor.isAttachedToWindow) return
            jsonUrlTip = TipPopup(anchor).apply {
                setMessage(getString(R.string.pref_json_url_tip_summary))
                setBackgroundColor(SEM_TIP_BACKGROUND)
                setMessageTextColor(SEM_TIP_TEXT)
                setExpanded(true)
                setOutsideTouchEnabled(true)
                show()
                playSamsungBalloonMotion(anchor)
            }
        }

        private fun TipPopup.playSamsungBalloonMotion(anchor: View) {
            val content = semGetBalloonPopupWindow()?.contentView ?: return
            val panel = content.findViewById<View>(DesignR.id.oui_des_tip_popup_balloon_panel) ?: return
            val message = content.findViewById<View>(DesignR.id.oui_des_tip_popup_message) ?: return
            val action = content.findViewById<View>(DesignR.id.oui_des_tip_popup_action)
            val running = panel.animation.scaleOrNull()
            val pivotX = running?.privateFloat("mPivotX")
            val pivotY = running?.privateFloat("mPivotY")
            val fromY = running?.privateFloat("mFromY")
            panel.clearAnimation()
            message.clearAnimation()
            action?.clearAnimation()
            val start = { x: Float, y: Float, scaleY: Float ->
                panel.startAnimation(AnimationSet(false).apply {
                    addAnimation(ScaleAnimation(
                        0.4f, 1f, scaleY, 1f,
                        Animation.ABSOLUTE, x, Animation.ABSOLUTE, y,
                    ).apply {
                        interpolator = PathInterpolator(0.22f, 0.25f, 0f, 1f)
                        duration = 350
                    })
                    addAnimation(AlphaAnimation(0f, 1f).apply {
                        interpolator = LinearInterpolator()
                        duration = 150
                    })
                })
                val text = {
                    AlphaAnimation(0f, 1f).apply {
                        interpolator = LinearInterpolator()
                        startOffset = 150
                        duration = 150
                    }
                }
                message.startAnimation(text())
                action?.startAnimation(text())
            }
            if (pivotX != null && pivotY != null && fromY != null) {
                start(pivotX, pivotY, fromY)
            } else {
                panel.post {
                    if (!panel.isAttachedToWindow || panel.height == 0) return@post
                    val panelOnScreen = IntArray(2)
                    val anchorOnScreen = IntArray(2)
                    panel.getLocationOnScreen(panelOnScreen)
                    anchor.getLocationOnScreen(anchorOnScreen)
                    val bubble = resources.getDimensionPixelSize(DesignR.dimen.oui_des_tip_popup_bubble_height)
                    val below = anchorOnScreen[1] + anchor.height / 2f >= panelOnScreen[1] + panel.height
                    start(
                        anchorOnScreen[0] + anchor.width / 2f - panelOnScreen[0],
                        if (below) panel.height.toFloat() else 0f,
                        bubble.toFloat() / panel.height,
                    )
                }
            }
            val stretchDismiss = ViewTreeObserver.OnPreDrawListener {
                val scale = (content.animation as? AnimationSet)?.animations
                    ?.filterIsInstance<ScaleAnimation>()
                    ?.firstOrNull()
                if (scale != null && scale.duration == 167L) scale.duration = 500L
                true
            }
            content.viewTreeObserver.addOnPreDrawListener(stretchDismiss)
            content.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
                override fun onViewAttachedToWindow(v: View) = Unit
                override fun onViewDetachedFromWindow(v: View) {
                    if (v.viewTreeObserver.isAlive) v.viewTreeObserver.removeOnPreDrawListener(stretchDismiss)
                }
            })
        }

        private fun updateDebugMenuVisibility() {
            findPreference<Preference>("open_debug_settings")?.isVisible =
                PrefManager(requireContext()).debugUnlocked
        }
    }

    class DebugPreferenceFragment : PreferenceFragmentCompat() {
        override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
            setPreferencesFromResource(R.xml.preferences_debug, rootKey)
            findPreference<Preference>("debug_download_ui_test")?.setOnPreferenceClickListener {
                val intent = Intent(requireContext(), MainActivity::class.java).apply {
                    putExtra(MainActivity.EXTRA_DEBUG_DOWNLOAD_UI_TEST, true)
                    addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                }
                startActivity(intent)
                requireActivity().finish()
                true
            }
            findPreference<Preference>("debug_recovery_reboot_test")?.setOnPreferenceClickListener {
                AlertDialog.Builder(requireContext())
                    .setTitle(R.string.pref_debug_recovery_reboot_test)
                    .setMessage(R.string.debug_recovery_reboot_confirm_msg)
                    .setNegativeButton(R.string.btn_cancel, null)
                    .setPositiveButton(android.R.string.ok) { _, _ ->
                        lifecycleScope.launch(Dispatchers.IO) {
                            if (RootUtils.isRootAvailable()) {
                                RootUtils.rebootToRecovery()
                            } else {
                                withContext(Dispatchers.Main) {
                                    if (isAdded) {
                                        AlertDialog.Builder(requireContext())
                                            .setTitle(R.string.pref_debug_recovery_reboot_test)
                                            .setMessage(R.string.install_no_root)
                                            .setPositiveButton(android.R.string.ok, null)
                                            .show()
                                    }
                                }
                            }
                        }
                    }
                    .show()
                true
            }
            findPreference<Preference>("debug_hide_menu")?.setOnPreferenceClickListener {
                PrefManager(requireContext()).debugUnlocked = false
                Toast.makeText(requireContext(), R.string.debug_hidden_toast, Toast.LENGTH_SHORT).show()
                requireActivity().supportFragmentManager.popBackStack()
                true
            }
        }
    }
}

private const val SEM_TIP_BACKGROUND = 0xFF47474A.toInt()
private const val SEM_TIP_TEXT = 0xFFFAFAFF.toInt()

private fun Animation?.scaleOrNull(): ScaleAnimation? = when (this) {
    is ScaleAnimation -> this
    is AnimationSet -> animations.firstNotNullOfOrNull { it.scaleOrNull() }
    else -> null
}

private fun ScaleAnimation.privateFloat(name: String): Float? = try {
    val field = ScaleAnimation::class.java.getDeclaredField(name)
    field.isAccessible = true
    field.getFloat(this)
} catch (_: Exception) {
    null
}
