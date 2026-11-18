package com.miaomiao.assistant

import android.app.Activity
import android.app.Application
import android.os.Bundle
import com.miaomiao.assistant.ui.UiAnnotations

/** Applies display preferences to settings activities without coupling their business logic. */
class AssistantApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        UiAnnotations.init(this)
        registerActivityLifecycleCallbacks(object : ActivityLifecycleCallbacks {
            override fun onActivityCreated(activity: Activity, state: Bundle?) {
                UiAnnotations.watch(activity.window.decorView)
            }
            override fun onActivityResumed(activity: Activity) { UiAnnotations.watch(activity.window.decorView) }
            override fun onActivityStarted(activity: Activity) = Unit
            override fun onActivityPaused(activity: Activity) = Unit
            override fun onActivityStopped(activity: Activity) = Unit
            override fun onActivitySaveInstanceState(activity: Activity, state: Bundle) = Unit
            override fun onActivityDestroyed(activity: Activity) = Unit
        })
    }
}
