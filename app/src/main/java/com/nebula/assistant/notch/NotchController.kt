package com.nebula.assistant.notch

import android.accessibilityservice.AccessibilityService
import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.database.ContentObserver
import android.graphics.PixelFormat
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.ComposeView
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeViewModelStoreOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import com.nebula.assistant.data.NebulaPrefs
import com.nebula.assistant.game.ClickerOverlay
import com.nebula.assistant.game.R3cket
import com.nebula.assistant.ui.MainActivity
import com.nebula.assistant.voice.GlowOverlay
import com.nebula.assistant.voice.VoiceState
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

/**
 * Hosts the Nebula Notch (one island for everything — including "Hey Nebula"), the full-screen
 * voice glow, and R3cket's tap-point markers. All are accessibility overlays, so no extra
 * permission or background service is needed.
 *
 * Smoothness: the island window is never resized frame-by-frame. It jumps to a roomy size the
 * moment a bigger view is coming, lets the island animate inside it, then shrinks to fit once
 * the animation has settled.
 */
class NotchController(private val service: AccessibilityService) : NotchHost {

    private val wm = service.getSystemService(WindowManager::class.java)
    private val audio = service.getSystemService(AudioManager::class.java)
    private val prefs = NebulaPrefs(service)
    private val main = Handler(Looper.getMainLooper())
    private val scope = MainScope()
    private var view: ComposeView? = null
    private var lp: WindowManager.LayoutParams? = null
    private var glowView: ComposeView? = null
    private var iriView: ComposeView? = null
    private val hideIri = Runnable { iriView?.visibility = View.GONE }
    private var liveView: ComposeView? = null
    private var callView: ComposeView? = null
    private val hideCall = Runnable { callView?.visibility = View.GONE }

    /** From the island: end the quick voice session and carry on in Nebula Live (with the screen if asked). */
    private fun goLive(screen: Boolean) {
        // A morph, not a swap: the Live bar grows out of the pill where it sits, and the pill only steps away once
        // the bar has taken its place.
        com.nebula.assistant.live.Live.start(service, null)
        com.nebula.assistant.live.Live.setMinimized(true)
        main.postDelayed({ VoiceState.onStop?.invoke() }, 240)
        if (screen) service.startActivity(Intent(service, com.nebula.assistant.live.LiveScreenActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
    private var clickView: ComposeView? = null
    private var clickTouchable: Boolean? = null
    private val owner = OverlayOwner()

    /** Transient states driven from here. */
    override var volume by mutableStateOf<Pair<Float, Boolean>?>(null)   // level 0..1, muted
    override var unlock by mutableStateOf<UnlockPhase?>(null)
    /** Charger plugged in / out, and ring / vibrate / silent — each shows for a moment. */
    override var charge by mutableStateOf<NotchBus.Charge?>(null)
    override var ringer by mutableStateOf<NotchBus.Ringer?>(null)
    private val hideCharge = Runnable { charge = null }
    private val hideRinger = Runnable { ringer = null }

    /** Phone really ringing / in a call (WhatsApp calls too)? From the audio system, so stale notifications can't fake one. */
    override var phoneInCall by mutableStateOf(false)

    data class Layout(val scale: Float, val height: Float, val x: Float, val y: Float)
    /** Live size/position from Settings — sliders move the island instantly. */
    override var layout by mutableStateOf(readLayout())
    private fun readLayout() = Layout(prefs.notchScale, prefs.notchHeight, prefs.notchX, prefs.notchY)

    enum class UnlockPhase { SCANNING, SUCCESS }

    private val hideVolume = Runnable { volume = null }
    private val endUnlock = Runnable { unlock = null }
    private var lastVol = -1

    private val volumeObserver = object : ContentObserver(main) {
        override fun onChange(selfChange: Boolean) = refreshVolume(fromKey = false)
    }

    private val prefListener = SharedPreferences.OnSharedPreferenceChangeListener { _, k ->
        if (k == "glass_style" || k == "edge_light") readGlass()
        if (k != null && k.startsWith("notch_")) main.post {
            layout = readLayout()
            lp?.let { p -> p.x = cutoutOffsetX() + dp(layout.x); p.y = dp(layout.y); update() }
        }
    }

    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            if (!prefs.notchEnabled || !prefs.notchUnlock) return
            val km = service.getSystemService(KeyguardManager::class.java)
            when (i.action) {
                Intent.ACTION_SCREEN_ON -> if (km.isKeyguardLocked) {
                    unlock = UnlockPhase.SCANNING
                    main.removeCallbacks(endUnlock); main.postDelayed(endUnlock, 8000) // give up quietly
                }
                // The real unlock (face, fingerprint or PIN) has happened — show the tick.
                Intent.ACTION_USER_PRESENT -> {
                    unlock = UnlockPhase.SUCCESS
                    main.removeCallbacks(endUnlock); main.postDelayed(endUnlock, 1300)
                }
                Intent.ACTION_SCREEN_OFF -> { main.removeCallbacks(endUnlock); unlock = null }
            }
        }
    }

    fun start() {
        if (view != null) return
        owner.start()
        readGlass()
        // Layers, bottom to top: glow, R3cket points, island (so the island is never covered).
        val gp = fullScreen(false).apply { title = "Nebula Glow" }
        glowView = compose { GlowOverlay() }.also { v -> v.visibility = View.GONE; glowLp = gp; runCatching { wm.addView(v, gp) } }
        if (Build.VERSION.SDK_INT >= 31) runCatching { wm.addCrossWindowBlurEnabledListener(service.mainExecutor, blurListener) }
        val ip = fullScreen(false).apply { title = "Nebula Iridium" }
        iriView = compose { com.nebula.assistant.iridium.IridiumOverlay() }.also { v -> v.visibility = View.GONE; runCatching { wm.addView(v, ip) } }
        com.nebula.assistant.iridium.Iridium.onShow = { on ->
            main.post { main.removeCallbacks(hideIri); if (on) iriView?.visibility = View.VISIBLE else main.postDelayed(hideIri, 600) }
        }
        val kp = fullScreen(false).apply { title = "R3cket points" }
        clickView = compose { ClickerOverlay(service) }.also { v -> v.visibility = View.GONE; clickLp = kp; runCatching { wm.addView(v, kp) } }
        // Nebula Live minimised: a floating bar near the bottom, above other apps (touchable, sized to itself).
        val lp2 = WindowManager.LayoutParams(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN, PixelFormat.TRANSLUCENT).apply {
            gravity = Gravity.BOTTOM; y = dp(46f); title = "Nebula Live"   // centred where the call-up pill sits, so one becomes the other
        }
        liveView = compose {
            com.nebula.assistant.live.LiveMiniBar(onOpen = { openApp(null, null) }, onShare = {
                service.startActivity(Intent(service, com.nebula.assistant.live.LiveScreenActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            })
        }.also { v -> v.visibility = View.GONE; runCatching { wm.addView(v, lp2) } }
        scope.launch {
            combine(com.nebula.assistant.live.Live.phase, com.nebula.assistant.live.Live.minimized) { ph, m -> m && ph != com.nebula.assistant.live.Live.Phase.OFF && ph != com.nebula.assistant.live.Live.Phase.ERROR }
                .collect { show -> liveView?.visibility = if (show) View.VISIBLE else View.GONE }
        }
        // "Hey Nebula": Gemini-style island at the bottom of the screen. Full width, so the pill's own opening animation
        // (narrow → full width) is what you see, rather than the window catching up with it.
        val lp3 = WindowManager.LayoutParams(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN, PixelFormat.TRANSLUCENT).apply {
            gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL; y = dp(com.nebula.assistant.voice.ISLAND_BOTTOM_DP - com.nebula.assistant.voice.ISLAND_GLOW_DP); title = "Nebula island"
        }
        callView = compose {
            com.nebula.assistant.voice.CallIsland(
                onPlus = { VoiceState.onStop?.invoke(); openApp(null, null) },
                onLive = { screen -> goLive(screen) },
                liveReady = prefs.geminiKey.isNotBlank(),
            )
        }.also { v -> v.visibility = View.GONE; runCatching { wm.addView(v, lp3) } }
        val cv = compose { NotchUi(this@NotchController) }
        val p = WindowManager.LayoutParams(1, 1, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            if (Build.VERSION.SDK_INT >= 28) layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            x = cutoutOffsetX() + dp(layout.x); y = dp(layout.y)
            title = "Nebula Notch"
        }
        runCatching { wm.addView(cv, p); view = cv; lp = p }
        service.contentResolver.registerContentObserver(Settings.System.CONTENT_URI, true, volumeObserver)
        ContextCompat.registerReceiver(service, screenReceiver, IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_ON); addAction(Intent.ACTION_SCREEN_OFF); addAction(Intent.ACTION_USER_PRESENT)
        }, ContextCompat.RECEIVER_EXPORTED)
        service.getSharedPreferences("nebula", Context.MODE_PRIVATE).registerOnSharedPreferenceChangeListener(prefListener)
        registeredDevicesAt = System.currentTimeMillis()
        // Bump: tap phones together to swap contact cards, or hold them together to Beam photos.
        com.nebula.assistant.beam.BeamController.init(service)
        runCatching { com.nebula.assistant.bump.Bump.start(service) }
        audio.registerAudioDeviceCallback(deviceCallback, main)
        ContextCompat.registerReceiver(service, budsBattery, IntentFilter("android.bluetooth.device.action.BATTERY_LEVEL_CHANGED"), ContextCompat.RECEIVER_EXPORTED)
        ContextCompat.registerReceiver(service, powerReceiver, IntentFilter().apply {
            addAction(Intent.ACTION_POWER_CONNECTED); addAction(Intent.ACTION_POWER_DISCONNECTED); addAction(AudioManager.RINGER_MODE_CHANGED_ACTION)
        }, ContextCompat.RECEIVER_EXPORTED)
        lastRinger = audio.ringerMode
        lastVol = audio.getStreamVolume(stream())

        // Calls: a call card is only real while the audio system is in call/ringing mode. Clears leftovers.
        scope.launch {
            var quiet = 0
            while (true) {
                val m = audio.mode
                val inCall = m == AudioManager.MODE_RINGTONE || m == AudioManager.MODE_IN_CALL || m == AudioManager.MODE_IN_COMMUNICATION ||
                    (Build.VERSION.SDK_INT >= 30 && m == AudioManager.MODE_CALL_SCREENING)
                phoneInCall = inCall
                if (NotchBus.call.value != null) {
                    quiet = if (inCall) 0 else quiet + 1
                    if (quiet >= 4) { NotchBus.setCall(null); quiet = 0 } // ~3 s without call audio: it's not a call
                } else quiet = 0
                kotlinx.coroutines.delay(if (NotchBus.call.value != null) 700 else 2000)
            }
        }

        // Live scores for the teams you follow.
        scope.launch { com.nebula.assistant.sports.Sports.run(prefs) }
        // Full-screen glow while Nebula is listening (not in games).
        scope.launch {
            combine(VoiceState.session, com.nebula.assistant.voice.PresenceState.minimised) { s, m -> s to m }.collect { (s, minimised) ->
                // Nebula's thinking sound, for exactly as long as it's thinking.
                com.nebula.assistant.audio.ThinkingLoop.set(service, "assistant", s.active && s.phase == VoiceState.Phase.THINKING)
                // Compact presence: the screen stays clear (no blur, no shade); only the small capsule floats.
                if (s.active && !s.gaming) { showGlow(); setGlowBlur(!minimised); main.removeCallbacks(hideCall); callView?.visibility = View.VISIBLE }
                else if (!s.active) { setGlowBlur(false); hideGlowSoon(); main.removeCallbacks(hideCall); main.postDelayed(hideCall, 500) }
            }
        }
        // R3cket: tap-point markers, and keep the screen awake while gaming.
        scope.launch {
            combine(R3cket.clicker, R3cket.inGame, R3cket.session) { c, g, s -> Triple(c, g, s) }.collect { (c, g, s) ->
                when {
                    c.editing -> showMarkers(touchable = true)
                    (c.running || s?.crosshair == true) && g -> showMarkers(touchable = false)
                    else -> hideMarkers()
                }
                gamingAwake = g && prefs.r3cketAwake
                setKeepAwake(gamingAwake || taskAwake)
            }
        }
        // Nebula working on a task: keep the screen on so it doesn't sleep halfway through.
        scope.launch {
            com.nebula.assistant.agent.TaskEngine.get(service).busy.collect { b -> taskAwake = b; setKeepAwake(gamingAwake || taskAwake) }
        }
    }

    // ------------------------------------------------------------------ earbuds & headsets

    private var registeredDevicesAt = 0L
    private val hideDevice = Runnable { NotchBus.device.value = null }
    private val deviceCallback = object : android.media.AudioDeviceCallback() {
        override fun onAudioDevicesAdded(added: Array<out android.media.AudioDeviceInfo>) = onDevices(added, true)
        override fun onAudioDevicesRemoved(removed: Array<out android.media.AudioDeviceInfo>) = onDevices(removed, false)
    }

    private fun onDevices(list: Array<out android.media.AudioDeviceInfo>, connected: Boolean) {
        // Android reports what's already connected right after registering: that's not news.
        if (System.currentTimeMillis() - registeredDevicesAt < 1500) return
        if (!prefs.notchEnabled || !prefs.notchDevices) return
        val d = list.filter { it.isSink }.firstOrNull { isWireless(it.type) || it.type == android.media.AudioDeviceInfo.TYPE_WIRED_HEADPHONES ||
            it.type == android.media.AudioDeviceInfo.TYPE_WIRED_HEADSET || it.type == android.media.AudioDeviceInfo.TYPE_USB_HEADSET } ?: return
        val name = d.productName?.toString()?.takeIf { it.isNotBlank() && it != android.os.Build.MODEL } ?: if (isWireless(d.type)) "Bluetooth headphones" else "Headphones"
        val last = NotchBus.device.value
        if (last != null && last.name == name && last.connected == connected && System.currentTimeMillis() - last.at < 4000) return // A2DP + SCO pairs
        val kind = when {
            Regex("airpods|buds|earbud|pods", RegexOption.IGNORE_CASE).containsMatchIn(name) -> "buds"
            isWireless(d.type) -> "headphones"
            else -> "wired"
        }
        NotchBus.device.value = NotchBus.Device(name, connected, kind, battery = if (connected) budsBatteryOf(name) else null)
        main.removeCallbacks(hideDevice); main.postDelayed(hideDevice, 3800)
        // Earbuds often report their battery a moment after connecting.
        if (connected) main.postDelayed({
            NotchBus.device.value?.takeIf { it.connected && it.battery == null && it.name == name }?.let { d ->
                budsBatteryOf(name)?.let { NotchBus.device.value = d.copy(battery = it) }
            }
        }, 1400)
    }

    /** Battery (0-100) of connected earbuds, if Android knows it. Needs "Nearby devices" on Android 12+. */
    @android.annotation.SuppressLint("MissingPermission")
    private fun budsBatteryOf(name: String): Int? = runCatching {
        if (Build.VERSION.SDK_INT >= 31 && ContextCompat.checkSelfPermission(service, android.Manifest.permission.BLUETOOTH_CONNECT) !=
            android.content.pm.PackageManager.PERMISSION_GRANTED) return null
        val bt = service.getSystemService(android.bluetooth.BluetoothManager::class.java)?.adapter ?: return null
        val dev = bt.bondedDevices.firstOrNull { it.name.equals(name, true) }
            ?: bt.bondedDevices.firstOrNull { val n = it.name.orEmpty(); n.isNotBlank() && (name.contains(n, true) || n.contains(name, true)) } ?: return null
        (dev.javaClass.getMethod("getBatteryLevel").invoke(dev) as Int).takeIf { it in 0..100 }
    }.getOrNull()

    private val budsBattery = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            val level = i.getIntExtra("android.bluetooth.device.extra.BATTERY_LEVEL", -1)
            val d = NotchBus.device.value ?: return
            if (level in 0..100 && d.connected) NotchBus.device.value = d.copy(battery = level)
        }
    }

    private fun isWireless(t: Int) = t == android.media.AudioDeviceInfo.TYPE_BLUETOOTH_A2DP || t == android.media.AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
        (android.os.Build.VERSION.SDK_INT >= 31 && (t == android.media.AudioDeviceInfo.TYPE_BLE_HEADSET || t == android.media.AudioDeviceInfo.TYPE_BLE_SPEAKER)) ||
        t == android.media.AudioDeviceInfo.TYPE_HEARING_AID

    fun stop() {
        runCatching { com.nebula.assistant.bump.Bump.stop() }
        runCatching { audio.unregisterAudioDeviceCallback(deviceCallback) }
        runCatching { service.unregisterReceiver(budsBattery) }
        runCatching { service.unregisterReceiver(powerReceiver) }
        scope.cancel()
        runCatching { service.contentResolver.unregisterContentObserver(volumeObserver) }
        runCatching { service.unregisterReceiver(screenReceiver) }
        runCatching { service.getSharedPreferences("nebula", Context.MODE_PRIVATE).unregisterOnSharedPreferenceChangeListener(prefListener) }
        if (Build.VERSION.SDK_INT >= 31) runCatching { wm.removeCrossWindowBlurEnabledListener(blurListener) }
        blurAnim?.cancel(); glowBlurOn = false; com.nebula.assistant.voice.Glass.blur.value = false
        com.nebula.assistant.iridium.Iridium.onShow = null
        listOfNotNull(view, glowView, iriView, clickView, liveView, callView).forEach { runCatching { wm.removeView(it) } }
        view = null; glowView = null; iriView = null; clickView = null; liveView = null; callView = null; lp = null
        owner.stop()
    }

    // ------------------------------------------------------------------ charging & ringer

    private var lastRinger = -1
    private val powerReceiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            when (i.action) {
                Intent.ACTION_POWER_CONNECTED, Intent.ACTION_POWER_DISCONNECTED -> {
                    if (!prefs.notchEnabled || !prefs.notchCharging) return
                    val b = service.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
                    val level = b?.let { it.getIntExtra(android.os.BatteryManager.EXTRA_LEVEL, 0) * 100 / it.getIntExtra(android.os.BatteryManager.EXTRA_SCALE, 100).coerceAtLeast(1) } ?: 0
                    val bm = service.getSystemService(android.os.BatteryManager::class.java)
                    // "Fast" when the charger pushes more than ~1.5 A (where the phone reports it).
                    val fast = runCatching { kotlin.math.abs(bm.getIntProperty(android.os.BatteryManager.BATTERY_PROPERTY_CURRENT_NOW)) > 1_500_000 }.getOrDefault(false)
                    charge = NotchBus.Charge(level, i.action == Intent.ACTION_POWER_CONNECTED, fast)
                    main.removeCallbacks(hideCharge); main.postDelayed(hideCharge, 3600)
                }
                AudioManager.RINGER_MODE_CHANGED_ACTION -> {
                    val m = audio.ringerMode
                    if (m == lastRinger) return
                    lastRinger = m
                    if (!prefs.notchEnabled || !prefs.notchRinger) return
                    ringer = NotchBus.Ringer(m)
                    main.removeCallbacks(hideRinger); main.postDelayed(hideRinger, 2200)
                }
            }
        }
    }

    // ------------------------------------------------------------------ island window sizing

    private var shrinkTo: Pair<Int, Int>? = null
    private val shrink = Runnable { shrinkTo?.let { (w, h) -> setSize(w, h) } }

    /** Make room right away for a view of up to [w]×[h] px (never shrinks). */
    override fun reserve(w: Int, h: Int) {
        val p = lp ?: return
        main.removeCallbacks(shrink)
        val nw = maxOf(p.width, w); val nh = maxOf(p.height, h)
        if (nw != p.width || nh != p.height) setSize(nw, nh)
    }

    /** Once the island has settled at [w]×[h] px, trim the window to it so it never blocks touches. */
    override fun fit(w: Int, h: Int, afterMs: Long) {
        shrinkTo = w.coerceAtLeast(1) to h.coerceAtLeast(1)
        main.removeCallbacks(shrink); main.postDelayed(shrink, afterMs)
    }

    private fun setSize(w: Int, h: Int) {
        val p = lp ?: return
        if (p.width == w && p.height == h) return
        p.width = w; p.height = h; update()
    }

    private fun update() { val v = view ?: return; lp?.let { runCatching { wm.updateViewLayout(v, it) } } }

    private var keepAwake = false
    private var gamingAwake = false
    private var taskAwake = false
    private fun setKeepAwake(on: Boolean) {
        val p = lp ?: return
        if (on == keepAwake) return
        keepAwake = on
        p.flags = if (on) p.flags or WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON else p.flags and WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON.inv()
        update()
    }

    // ------------------------------------------------------------------ glow + markers

    private var glowLp: WindowManager.LayoutParams? = null
    private var clickLp: WindowManager.LayoutParams? = null
    private val removeGlow = Runnable { glowView?.visibility = View.GONE }

    private fun showGlow() {
        main.removeCallbacks(removeGlow)
        glowView?.visibility = View.VISIBLE
    }
    private fun hideGlowSoon() { main.removeCallbacks(removeGlow); main.postDelayed(removeGlow, 900) }

    // Real blur of the screen behind the call-up (Android 12+, when the phone allows cross-window blur:
    // battery saver and some phones turn it off). The pill's glass reads [Glass.blur] and turns denser without it.
    private var glowBlurOn = false
    private var blurAnim: android.animation.ValueAnimator? = null
    private val blurListener = java.util.function.Consumer<Boolean> { enabled ->
        if (!enabled) setGlowBlur(false) else if (glowView?.visibility == View.VISIBLE && callView?.visibility == View.VISIBLE) setGlowBlur(true)
    }
    private fun setGlowBlur(on: Boolean) {
        if (Build.VERSION.SDK_INT < 31) return
        val v = glowView ?: return; val p = glowLp ?: return
        val can = on && wm.isCrossWindowBlurEnabled
        if (can == glowBlurOn) return
        glowBlurOn = can
        com.nebula.assistant.voice.Glass.blur.value = can
        blurAnim?.cancel()
        if (can) p.flags = p.flags or WindowManager.LayoutParams.FLAG_BLUR_BEHIND
        blurAnim = android.animation.ValueAnimator.ofInt(p.blurBehindRadius, if (can) dp(GLOW_BLUR_DP) else 0).apply {
            duration = 280
            addUpdateListener { a -> p.blurBehindRadius = a.animatedValue as Int; runCatching { wm.updateViewLayout(v, p) } }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(a: android.animation.Animator) {
                    if (!glowBlurOn && p.blurBehindRadius == 0) { p.flags = p.flags and WindowManager.LayoutParams.FLAG_BLUR_BEHIND.inv(); runCatching { wm.updateViewLayout(v, p) } }
                }
            })
            start()
        }
    }

    private fun showMarkers(touchable: Boolean) {
        val v = clickView ?: return
        v.visibility = View.VISIBLE
        setTouchable(touchable)
    }
    private fun hideMarkers() { clickView?.visibility = View.GONE; setTouchable(false) }

    private fun setTouchable(on: Boolean) {
        val v = clickView ?: return; val p = clickLp ?: return
        if (clickTouchable == on) return
        clickTouchable = on
        p.flags = if (on) p.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv() else p.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        runCatching { wm.updateViewLayout(v, p) }
    }

    private fun fullScreen(touchable: Boolean) = WindowManager.LayoutParams(
        WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or (if (touchable) 0 else WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE),
        PixelFormat.TRANSLUCENT,
    ).apply {
        gravity = Gravity.TOP or Gravity.START
        if (Build.VERSION.SDK_INT >= 28) layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
    }

    private fun compose(content: @androidx.compose.runtime.Composable () -> Unit) = ComposeView(service).apply {
        setViewTreeLifecycleOwner(owner); setViewTreeSavedStateRegistryOwner(owner); setViewTreeViewModelStoreOwner(owner)
        setLayerType(View.LAYER_TYPE_HARDWARE, null)
        setContent(content)
    }

    // ------------------------------------------------------------------ volume

    fun onVolumeKey() = main.postDelayed({ refreshVolume(fromKey = true) }, 60)

    private fun stream() = if (audio.isMusicActive) AudioManager.STREAM_MUSIC else AudioManager.STREAM_RING

    private fun refreshVolume(fromKey: Boolean) {
        if (!prefs.notchEnabled || !prefs.notchVolume) return
        val s = stream()
        val v = audio.getStreamVolume(s)
        val max = audio.getStreamMaxVolume(s).coerceAtLeast(1)
        if (!fromKey && v == lastVol) return
        lastVol = v
        volume = v.toFloat() / max to (v == 0)
        main.removeCallbacks(hideVolume); main.postDelayed(hideVolume, 1700)
    }

    // ------------------------------------------------------------------ geometry & actions

    private val GLOW_BLUR_DP = 12f
    /** Rovian Glass style and edge light, from Settings (or Forma, through the same preference). */
    private fun readGlass() {
        com.nebula.assistant.voice.Glass.style.value = com.nebula.assistant.voice.GlassStyle.of(prefs.glassStyle)
        com.nebula.assistant.voice.Glass.edgeLight.value = prefs.edgeLight
    }
    private fun dp(v: Float) = (v * service.resources.displayMetrics.density).toInt()

    /** Horizontal offset so the island sits exactly over the camera hole. */
    private fun cutoutOffsetX(): Int {
        if (Build.VERSION.SDK_INT < 30) return 0
        val m = wm.currentWindowMetrics
        val cut = m.windowInsets.displayCutout?.boundingRects?.minByOrNull { it.top } ?: return 0
        return cut.centerX() - m.bounds.width() / 2
    }

    override fun cutoutHeightPx(): Int {
        if (Build.VERSION.SDK_INT < 30) return 0
        val m = wm.currentWindowMetrics
        return m.windowInsets.displayCutout?.boundingRects?.minByOrNull { it.top }?.let { it.bottom } ?: 0
    }

    override fun openApp(tab: String?, taskId: String?) {
        service.startActivity(Intent(service, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            .putExtra(MainActivity.EXTRA_TAB, tab).putExtra(MainActivity.EXTRA_TASK, taskId))
    }

    /** Tap-to-talk from the island (goes through an invisible activity so the mic may start). */
    override fun talk() {
        service.startActivity(Intent(service, com.nebula.assistant.ui.TalkActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION))
    }

    override val notchPrefs get() = prefs
    override fun later(ms: Long, f: () -> Unit) { main.postDelayed(f, ms) }
    override val context: Context get() = service

    /** Minimal lifecycle so Compose can run inside a service window. */
    private class OverlayOwner : LifecycleOwner, SavedStateRegistryOwner, ViewModelStoreOwner {
        private val registry = LifecycleRegistry(this)
        private val ssrc = SavedStateRegistryController.create(this)
        private val store = ViewModelStore()
        override val lifecycle: Lifecycle get() = registry
        override val savedStateRegistry: SavedStateRegistry get() = ssrc.savedStateRegistry
        override val viewModelStore: ViewModelStore get() = store
        fun start() {
            ssrc.performRestore(Bundle())
            registry.handleLifecycleEvent(Lifecycle.Event.ON_CREATE)
            registry.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)
        }
        fun stop() { registry.handleLifecycleEvent(Lifecycle.Event.ON_DESTROY); store.clear() }
    }
}
