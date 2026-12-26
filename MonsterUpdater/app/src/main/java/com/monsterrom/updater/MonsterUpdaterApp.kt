package com.monsterrom.updater

import android.app.Application
import com.monsterrom.updater.ui.SeslSurfaceHighlight

class MonsterUpdaterApp : Application() {
    override fun onCreate() {
        super.onCreate()
        SeslSurfaceHighlight.register(this)
    }
}
