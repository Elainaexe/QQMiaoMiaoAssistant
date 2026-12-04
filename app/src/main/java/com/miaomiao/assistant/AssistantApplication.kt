package com.miaomiao.assistant

import android.app.Activity
import android.app.Application
import android.os.Bundle
import com.miaomiao.assistant.ui.UiAnnotations
import com.miaomiao.assistant.ui.AppTheme

/** Applies display preferences to settings activities without coupling their business logic. */
class AssistantApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        AppTheme.init(this)
        UiAnnotations.init(this)
        com.miaomiao.assistant.util.HistoryLog.init(this)
        com.miaomiao.assistant.config.BasicEditionMigration.run(this)
        com.miaomiao.assistant.core.AiReply.initDraftTracking(this)
        registerActivityLifecycleCallbacks(object : ActivityLifecycleCallbacks {
            override fun onActivityCreated(activity: Activity, state: Bundle?) {
                UiAnnotations.watch(activity.window.decorView)
            }
            override fun onActivityResumed(activity: Activity) {
                AppTheme.refresh(activity)
                UiAnnotations.watch(activity.window.decorView)
            }
            override fun onActivityStarted(activity: Activity) = Unit
            override fun onActivityPaused(activity: Activity) = Unit
            override fun onActivityStopped(activity: Activity) = Unit
            override fun onActivitySaveInstanceState(activity: Activity, state: Bundle) = Unit
            override fun onActivityDestroyed(activity: Activity) = Unit
        })
    }
}
