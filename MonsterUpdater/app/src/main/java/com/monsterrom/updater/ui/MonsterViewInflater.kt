package com.monsterrom.updater.ui

import android.content.Context
import android.util.AttributeSet
import android.view.View
import androidx.annotation.Keep
import androidx.appcompat.app.AppCompatViewInflater

/** Automatically observes AppCompat dialogs and popup menu windows for SESL 9.5 highlights. */
@Keep
class MonsterViewInflater : AppCompatViewInflater() {
    private fun <T : View> T.observeSurfaceWindow(): T = apply {
        addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(view: View) {
                SeslSurfaceHighlight.observeWindow(view.rootView)
            }

            override fun onViewDetachedFromWindow(view: View) = Unit
        })
    }

    override fun createTextView(context: Context, attrs: AttributeSet) =
        super.createTextView(context, attrs).observeSurfaceWindow()

    override fun createButton(context: Context, attrs: AttributeSet) =
        super.createButton(context, attrs).observeSurfaceWindow()

    override fun createEditText(context: Context, attrs: AttributeSet) =
        super.createEditText(context, attrs).observeSurfaceWindow()

    override fun createCheckedTextView(context: Context, attrs: AttributeSet) =
        super.createCheckedTextView(context, attrs).observeSurfaceWindow()

    override fun createCheckBox(context: Context, attrs: AttributeSet) =
        super.createCheckBox(context, attrs).observeSurfaceWindow()

    override fun createRadioButton(context: Context, attrs: AttributeSet) =
        super.createRadioButton(context, attrs).observeSurfaceWindow()

    override fun createToggleButton(context: Context, attrs: AttributeSet) =
        super.createToggleButton(context, attrs).observeSurfaceWindow()

    override fun createAutoCompleteTextView(context: Context, attrs: AttributeSet) =
        super.createAutoCompleteTextView(context, attrs).observeSurfaceWindow()

    override fun createMultiAutoCompleteTextView(context: Context, attrs: AttributeSet) =
        super.createMultiAutoCompleteTextView(context, attrs).observeSurfaceWindow()
}
