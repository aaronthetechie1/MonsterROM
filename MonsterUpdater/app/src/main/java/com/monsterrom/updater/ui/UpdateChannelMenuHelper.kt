package com.monsterrom.updater.ui

import android.text.InputType
import android.view.Gravity
import android.view.MenuItem
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.view.menu.MenuBuilder
import androidx.appcompat.view.menu.MenuPopupHelper
import androidx.appcompat.widget.ActionMenuView
import androidx.appcompat.widget.Toolbar
import androidx.lifecycle.lifecycleScope
import com.google.android.material.oneui.floatingactioncontainer.FloatingToolbarLayout
import com.monsterrom.updater.R
import com.monsterrom.updater.data.PrefManager
import com.monsterrom.updater.data.ChannelCrypto
import com.monsterrom.updater.utils.SystemUtils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection

object UpdateChannelMenuHelper {

    fun show(
        activity: AppCompatActivity,
        toolbar: Toolbar,
        floatingToolbar: FloatingToolbarLayout,
        prefs: PrefManager,
        onChannelChanged: () -> Unit,
    ) {
        val actionMenuView = (0 until toolbar.childCount)
            .map { toolbar.getChildAt(it) }
            .filterIsInstance<ActionMenuView>()
            .firstOrNull()
        val anchor = actionMenuView?.takeIf { it.childCount > 0 }?.getChildAt(actionMenuView.childCount - 1)
            ?: toolbar

        val menuBuilder = MenuBuilder(activity)
        activity.menuInflater.inflate(R.menu.menu_update_channel, menuBuilder)
        val selectedId = when {
            prefs.isInternalTestChannel() -> R.id.action_channel_internal
            prefs.isPreReleaseChannel() -> R.id.action_channel_pre_release
            else -> R.id.action_channel_release
        }
        menuBuilder.findItem(selectedId)?.isChecked = true
        menuBuilder.setCallback(object : MenuBuilder.Callback {
            override fun onMenuItemSelected(menu: MenuBuilder, item: MenuItem): Boolean {
                return when (item.itemId) {
                    R.id.action_channel_release -> {
                        if (prefs.updateChannel != PrefManager.CHANNEL_RELEASE) {
                            prefs.updateChannel = PrefManager.CHANNEL_RELEASE
                            prefs.clearInternalTestAuth()
                            item.isChecked = true
                            Toast.makeText(activity, R.string.channel_switched_release, Toast.LENGTH_SHORT).show()
                            onChannelChanged()
                        }
                        true
                    }
                    R.id.action_channel_pre_release -> {
                        if (!prefs.isPreReleaseChannel()) {
                            prefs.updateChannel = PrefManager.CHANNEL_PRE_RELEASE
                            prefs.clearInternalTestAuth()
                            item.isChecked = true
                            Toast.makeText(activity, R.string.channel_switched_pre_release, Toast.LENGTH_SHORT).show()
                            onChannelChanged()
                        }
                        true
                    }
                    R.id.action_channel_internal -> {
                        if (!prefs.isInternalTestChannel() || prefs.internalTestKeyBase64.isNullOrBlank()) {
                            showInternalTestPasswordDialog(activity, prefs, onChannelChanged)
                        } else {
                            item.isChecked = true
                        }
                        true
                    }
                    else -> false
                }
            }

            override fun onMenuModeChange(menu: MenuBuilder) = Unit
        })

        MenuPopupHelper(
            activity,
            menuBuilder,
            anchor,
            true,
            androidx.appcompat.R.attr.actionOverflowMenuStyle,
        ).apply {
            gravity = Gravity.END
            val anchorLoc = IntArray(2)
            val toolbarLoc = IntArray(2)
            anchor.getLocationOnScreen(anchorLoc)
            floatingToolbar.getLocationOnScreen(toolbarLoc)
            val isRtl = floatingToolbar.layoutDirection == View.LAYOUT_DIRECTION_RTL
            val offsetX = if (isRtl) {
                toolbarLoc[0] - anchorLoc[0]
            } else {
                (toolbarLoc[0] + floatingToolbar.width) - (anchorLoc[0] + anchor.width)
            }
            val offsetY = if (activity.resources.configuration.screenHeightDp <= 580) {
                activity.resources.getDimensionPixelOffset(
                    androidx.appcompat.R.dimen.sesl_action_bar_overflow_popup_offset_y_small_height
                )
            } else {
                0
            }
            show(offsetX, offsetY)
            runCatching {
                val popupObj = javaClass.getMethod("getPopup").invoke(this)
                val listView = popupObj?.javaClass?.getMethod("getListView")?.invoke(popupObj) as? View
                listView?.rootView?.let(SeslSurfaceHighlight::observeWindow)
            }
        }
    }

    private fun showInternalTestPasswordDialog(
        activity: AppCompatActivity,
        prefs: PrefManager,
        onChannelChanged: () -> Unit,
    ) {
        val density = activity.resources.displayMetrics.density
        val container = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            val padH = (24 * density).toInt()
            val padV = (12 * density).toInt()
            setPadding(padH, padV, padH, 0)
        }
        val input = EditText(activity).apply {
            hint = activity.getString(R.string.channel_password_hint)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            isSingleLine = true
        }
        val statusText = TextView(activity).apply {
            visibility = View.GONE
            setTextColor(activity.getColor(android.R.color.holo_red_light))
            setPadding(0, (8 * density).toInt(), 0, 0)
        }
        container.addView(input)
        container.addView(statusText)

        val dialog = AlertDialog.Builder(activity)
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
                    statusText.text = activity.getString(R.string.channel_password_empty)
                    statusText.visibility = View.VISIBLE
                    return@setOnClickListener
                }
                positiveBtn.isEnabled = false
                input.isEnabled = false
                statusText.setTextColor(activity.getColor(android.R.color.darker_gray))
                statusText.text = activity.getString(R.string.channel_verifying)
                statusText.visibility = View.VISIBLE

                val device = if (prefs.simEnabled) prefs.simDevice else SystemUtils.getDeviceCodename()
                val internalUrl = prefs.resolveInternalTestJsonUrl(device)

                activity.lifecycleScope.launch(Dispatchers.IO) {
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
                            activity.invalidateOptionsMenu()
                            dialog.dismiss()
                            Toast.makeText(activity, R.string.channel_switched_internal, Toast.LENGTH_SHORT).show()
                            onChannelChanged()
                        }
                    } catch (_: javax.crypto.AEADBadTagException) {
                        withContext(Dispatchers.Main) {
                            positiveBtn.isEnabled = true
                            input.isEnabled = true
                            statusText.setTextColor(activity.getColor(android.R.color.holo_red_light))
                            statusText.text = activity.getString(R.string.channel_password_wrong)
                            statusText.visibility = View.VISIBLE
                        }
                    } catch (e: Exception) {
                        withContext(Dispatchers.Main) {
                            positiveBtn.isEnabled = true
                            input.isEnabled = true
                            statusText.setTextColor(activity.getColor(android.R.color.holo_red_light))
                            statusText.text = activity.getString(R.string.channel_fetch_failed, e.message ?: internalUrl)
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
}
