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

        binding.toolbarLayout.apply {
            setTitle(getString(R.string.settings_title))
            setNavigationButtonOnClickListener { onBackPressedDispatcher.onBackPressed() }
        }
        setSupportActionBar(binding.toolbarLayout.toolbar)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)

        val floatingToolbar = installFloatingToolbar(binding.toolbarLayout)

        ViewCompat.setOnApplyWindowInsetsListener(binding.toolbarLayout) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            val appBar = findFirstView(binding.toolbarLayout, com.google.android.material.appbar.AppBarLayout::class.java)
            appBar?.setPadding(0, bars.top, 0, 0)
            view.setPadding(bars.left, 0, bars.right, 0)
            insets
        }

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
                            val pageColor = android.util.TypedValue()
                            theme.resolveAttribute(androidx.appcompat.R.attr.roundedCornerColor, pageColor, true)
                            rv.seslSetFadingEdgeColor(pageColor.data)
                            rv.seslSetFillBottomColor(pageColor.data)
                            rv.clipToPadding = false
                            rv.isNestedScrollingEnabled = true
                            val cardBg = rv.background
                            val baseBottom = rv.paddingBottom
                            val sidePad = (10 * resources.displayMetrics.density).toInt()
                            ViewCompat.setOnApplyWindowInsetsListener(v) { _, insets ->
                                val bottom = insets.getInsets(WindowInsetsCompat.Type.navigationBars() or WindowInsetsCompat.Type.displayCutout()).bottom
                                val pad = baseBottom + bottom
                                if (cardBg != null) {
                                    rv.background = android.graphics.drawable.InsetDrawable(cardBg, sidePad, 0, sidePad, pad)
                                }
                                rv.setPadding(sidePad, rv.paddingTop, sidePad, pad)
                                insets
                            }
                            floatingToolbar?.setRecyclerView(rv)
                            ViewCompat.requestApplyInsets(v)
                        }
                    }
                }
            },
            false,
        )

        supportFragmentManager.addOnBackStackChangedListener {
            val isDebug = supportFragmentManager.findFragmentById(R.id.settings_container) is DebugPreferenceFragment
            val title = getString(if (isDebug) R.string.pref_cat_debug else R.string.settings_title)
            binding.toolbarLayout.setTitle(title)
            supportActionBar?.title = title
        }

        if (savedInstanceState == null) {
            supportFragmentManager.beginTransaction()
                .replace(R.id.settings_container, UpdaterPreferenceFragment())
                .commit()
        }
    }

    private fun installFloatingToolbar(root: ViewGroup): com.google.android.material.oneui.floatingactioncontainer.FloatingToolbarLayout? {
        val appBar = findFirstView(root, com.google.android.material.appbar.AppBarLayout::class.java) ?: return null
        val coordinator = appBar.parent as? androidx.coordinatorlayout.widget.CoordinatorLayout ?: return null
        val collapsing = (0 until appBar.childCount)
            .map { appBar.getChildAt(it) }
            .filterIsInstance<com.google.android.material.appbar.CollapsingToolbarLayout>()
            .firstOrNull() ?: return null
        val toolbar = (0 until collapsing.childCount)
            .map { collapsing.getChildAt(it) }
            .filterIsInstance<androidx.appcompat.widget.Toolbar>()
            .firstOrNull() ?: return null

        val toolbarHeight = toolbar.layoutParams.height
        val collapsedToolbarHeight = maxOf(appBar.seslGetCollapsedHeight(), toolbarHeight.toFloat())
        val bottomAligned = (toolbar.layoutParams as? android.widget.FrameLayout.LayoutParams)
            ?.gravity?.and(android.view.Gravity.VERTICAL_GRAVITY_MASK) == android.view.Gravity.BOTTOM
        val floating = com.google.android.material.oneui.floatingactioncontainer.FloatingToolbarLayout(this).apply {
            enableScrollTransition(false, true)
            id = View.generateViewId()
            elevation = maxOf(appBar.elevation, 4 * resources.displayMetrics.density)
            enableToolbarItemBackgroundTransition(true)
        }
        coordinator.addView(
            floating,
            androidx.coordinatorlayout.widget.CoordinatorLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply {
                anchorId = appBar.id
                anchorGravity = (if (bottomAligned) android.view.Gravity.BOTTOM else android.view.Gravity.TOP) or android.view.Gravity.CENTER_HORIZONTAL
                gravity = (if (bottomAligned) android.view.Gravity.TOP else android.view.Gravity.BOTTOM) or android.view.Gravity.CENTER_HORIZONTAL
            },
        )
        collapsing.removeView(toolbar)
        if (toolbarHeight > 0) toolbar.minimumHeight = maxOf(toolbar.minimumHeight, toolbarHeight)
        floating.addView(
            toolbar,
            android.widget.FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ),
        )
        if (toolbarHeight > 0) collapsing.minimumHeight = toolbarHeight
        appBar.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            val lp = floating.layoutParams as androidx.coordinatorlayout.widget.CoordinatorLayout.LayoutParams
            if (lp.topMargin != appBar.paddingTop) {
                lp.topMargin = appBar.paddingTop
                floating.layoutParams = lp
            }
            val collapsedHeight = collapsedToolbarHeight + appBar.paddingTop
            if (appBar.seslGetCollapsedHeight() != collapsedHeight) {
                appBar.seslSetCollapsedHeight(collapsedHeight)
                appBar.requestLayout()
            }
        }
        return floating
    }

    private fun <T : View> findFirstView(root: ViewGroup, cls: Class<T>): T? {
        for (i in 0 until root.childCount) {
            val child = root.getChildAt(i)
            if (cls.isInstance(child)) return cls.cast(child)
            if (child is ViewGroup) {
                findFirstView(child, cls)?.let { return it }
            }
        }
        return null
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
            findPreference<Preference>("debug_notification_test")?.setOnPreferenceClickListener {
                val ctx = requireContext()
                val nm = ctx.getSystemService(android.app.NotificationManager::class.java)
                if (nm == null || !nm.areNotificationsEnabled()) {
                    Toast.makeText(ctx, R.string.debug_notification_disabled_toast, Toast.LENGTH_LONG).show()
                } else {
                    val version = preferenceManager.sharedPreferences
                        ?.getString(PrefManager.KEY_SIM_LATEST, null)
                        .orEmpty()
                        .ifBlank { "9.6.2-test" }
                    com.monsterrom.updater.service.UpdateCheckWorker.notifyUpdate(ctx, version)
                    Toast.makeText(ctx, R.string.debug_notification_sent_toast, Toast.LENGTH_SHORT).show()
                }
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
