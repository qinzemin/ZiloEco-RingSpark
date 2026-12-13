package com.ringspark.app

import android.app.Activity
import android.app.Application
import android.os.Bundle
import com.ringspark.app.core.RingController
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

internal data class RingBinding(val address: String, val name: String, val identity: String, val autoConnect: Boolean)

class ConnectApplication : Application() {
    @Volatile internal var startedActivityCount = 0
        private set

    override fun onCreate() {
        super.onCreate()
        registerActivityLifecycleCallbacks(object : ActivityLifecycleCallbacks {
            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {}
            override fun onActivityStarted(activity: Activity) { startedActivityCount++ }
            override fun onActivityResumed(activity: Activity) {}
            override fun onActivityPaused(activity: Activity) {}
            override fun onActivityStopped(activity: Activity) {
                startedActivityCount = (startedActivityCount - 1).coerceAtLeast(0)
            }
            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) {}
            override fun onActivityDestroyed(activity: Activity) {}
        })
        FlashDigestScheduler.schedule(this)
        FlashDigestScheduler.catchUp(this)
    }

    val controller by lazy { RingController(this) }
    private val bindingPreferences by lazy { getSharedPreferences("ring-binding", MODE_PRIVATE) }
    private val mutableBinding by lazy {
        val prefs = bindingPreferences
        val address = prefs.getString("address", null)
        val identity = prefs.getString("identity", null)
        MutableStateFlow(if (address != null && identity != null) {
            RingBinding(address, prefs.getString("name", "OpenZilo Ring").orEmpty(), identity, prefs.getBoolean("autoConnect", false))
        } else null)
    }
    internal val binding by lazy { mutableBinding.asStateFlow() }

    internal fun saveBinding(binding: RingBinding?) {
        val edit = bindingPreferences.edit().clear()
        if (binding != null) {
            edit.putString("address", binding.address).putString("name", binding.name)
                .putString("identity", binding.identity).putBoolean("autoConnect", binding.autoConnect)
        }
        edit.apply()
        mutableBinding.value = binding
    }

    private val actionPreferences by lazy { getSharedPreferences("ring-actions", MODE_PRIVATE) }

    internal var clickAction: ClickAction
        get() {
            val stored = actionPreferences.getString(PREF_CLICK_ACTION, null)
            if (stored != null) return ClickAction.fromPref(stored)
            return ClickAction.FLASH_NOTES
        }
        set(value) {
            actionPreferences.edit()
                .putString(PREF_CLICK_ACTION, value.prefValue)
                .apply()
        }

    internal val flashNotes by lazy { FlashNotesStore(this) }
    internal val openFlash = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    val grants by lazy { GrantStore(this) }
    val calibrations by lazy { CalibrationStore(this) }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val firmwareActive = MutableStateFlow(false)
    val upgrading = firmwareActive.asStateFlow()
    internal val firmwareCatalog by lazy { FirmwareCatalog(scope) }

    fun upgradeFirmware(bundle: ByteArray): Deferred<Unit> {
        check(!firmwareActive.value) { getString(R.string.ui_phase_updating) }
        firmwareActive.value = true
        return scope.async {
            try { controller.upgrade(bundle, FIRMWARE_PUBLIC_KEY) }
            finally { firmwareActive.value = false }
        }
    }

    companion object {
        private const val PREF_CLICK_ACTION = "click_action"
    }
}
