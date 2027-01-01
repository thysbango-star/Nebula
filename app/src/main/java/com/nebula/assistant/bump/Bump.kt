package com.nebula.assistant.bump

import android.Manifest
import android.annotation.SuppressLint
import android.app.KeyguardManager
import android.bluetooth.BluetoothManager
import android.bluetooth.le.AdvertiseCallback
import android.bluetooth.le.AdvertiseData
import android.bluetooth.le.AdvertiseSettings
import android.bluetooth.le.BluetoothLeAdvertiser
import android.bluetooth.le.BluetoothLeScanner
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.ParcelUuid
import androidx.core.content.ContextCompat
import com.nebula.assistant.data.NebulaPrefs
import java.security.SecureRandom
import kotlin.math.sqrt

/**
 * Bump: tap two phones together.
 *
 * How it knows: while the phone is unlocked, Nebula whispers a tiny Bluetooth signal (a random code that changes every
 * time the screen comes on) at the lowest power, and listens lightly for other Nebula phones. When the motion sensor
 * feels a soft knock while the phone was being held still, it listens hard for two seconds. A Nebula phone whose signal
 * is very strong (a few centimetres away) and clearly the strongest is the one you bumped.
 *
 * Bump once and pull apart: swap contact cards. Bump and keep them together: Beam photos straight to that phone.
 * If only one phone felt the knock, its signal names the other, so the other joins anyway.
 */
object Bump {
    private val UUID = ParcelUuid.fromString("6f2a5e10-4c1b-4b7e-9d3a-9e5b2c7a1d42")
    const val CONTACT = 1
    const val BEAM = 2

    private lateinit var app: Context
    private val main = Handler(Looper.getMainLooper())
    private val rnd = SecureRandom()
    private var started = false
    private var active = false
    private var token = ByteArray(6)
    private var advertiser: BluetoothLeAdvertiser? = null
    private var adCb: AdvertiseCallback? = null
    private var scanner: BluetoothLeScanner? = null
    private var scanCb: ScanCallback? = null
    private var fastScan = false
    private var lastKnock = 0L
    /** Whoever we're asking to join us (prefix of their code) and why, carried in our own signal. */
    private var calling: ByteArray? = null
    private var callingMode = 0

    private class Sighting(val token: String, val raw: ByteArray) {
        val samples = ArrayList<Pair<Long, Int>>()
        var partner = ""; var mode = 0
        fun best(since: Long) = samples.filter { it.first >= since }.maxOfOrNull { it.second } ?: -127
    }
    private val seen = HashMap<String, Sighting>()

    val myToken: String get() = hex(token)

    /** Started and stopped with the notch. Listens only while the screen is on and the phone is unlocked. */
    fun start(ctx: Context) {
        app = ctx.applicationContext
        if (started) return
        started = true
        ContextCompat.registerReceiver(app, screen, IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF); addAction(Intent.ACTION_USER_PRESENT); addAction(Intent.ACTION_SCREEN_ON)
        }, ContextCompat.RECEIVER_EXPORTED)
        val km = app.getSystemService(KeyguardManager::class.java)
        if (km?.isKeyguardLocked == false) resume()
    }

    fun stop() {
        if (!started) return
        started = false
        runCatching { app.unregisterReceiver(screen) }
        pause()
    }

    /** Settings changed (switched on, permissions allowed): start or stop listening now. */
    fun refresh() { if (!::app.isInitialized || !started) return; pause(); val km = app.getSystemService(KeyguardManager::class.java); if (km?.isKeyguardLocked == false) resume() }

    private val screen = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            when (i.action) {
                Intent.ACTION_SCREEN_OFF -> pause()
                Intent.ACTION_USER_PRESENT -> resume()
                Intent.ACTION_SCREEN_ON -> if (c.getSystemService(KeyguardManager::class.java)?.isKeyguardLocked == false) resume()
            }
        }
    }

    /** What Android must allow first, for this Android version. */
    fun permissions(): Array<String> = when {
        Build.VERSION.SDK_INT >= 33 -> arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_ADVERTISE, Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.NEARBY_WIFI_DEVICES)
        Build.VERSION.SDK_INT >= 31 -> arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_ADVERTISE, Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.ACCESS_FINE_LOCATION)
        else -> arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
    }

    fun allowed(ctx: Context) = permissions().all { ContextCompat.checkSelfPermission(ctx, it) == PackageManager.PERMISSION_GRANTED }

    fun bluetoothOn(ctx: Context) = runCatching { ctx.getSystemService(BluetoothManager::class.java)?.adapter?.isEnabled == true }.getOrDefault(false)

    private fun ready() = NebulaPrefs(app).bumpOn && allowed(app) && bluetoothOn(app)

    @SuppressLint("MissingPermission")
    private fun resume() {
        if (active || !ready()) return
        active = true
        rnd.nextBytes(token)
        seen.clear(); calling = null; callingMode = 0
        val sm = app.getSystemService(SensorManager::class.java)
        sm?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)?.let { sm.registerListener(motion, it, SensorManager.SENSOR_DELAY_GAME) }
        advertise(fast = false)
        scan(fast = false)
    }

    @SuppressLint("MissingPermission")
    private fun pause() {
        if (!active) return
        active = false
        main.removeCallbacksAndMessages(null)
        runCatching { app.getSystemService(SensorManager::class.java)?.unregisterListener(motion) }
        runCatching { adCb?.let { advertiser?.stopAdvertising(it) } }; adCb = null
        runCatching { scanCb?.let { scanner?.stopScan(it) } }; scanCb = null
    }

    // ------------------------------------------------------------------ the knock

    private val motion = object : SensorEventListener {
        private val last = FloatArray(3); private var has = false
        private val calm = ArrayDeque<Float>()
        override fun onAccuracyChanged(s: Sensor?, a: Int) {}
        override fun onSensorChanged(e: SensorEvent) {
            val x = e.values[0]; val y = e.values[1]; val z = e.values[2]
            if (!has) { last[0] = x; last[1] = y; last[2] = z; has = true; return }
            val dx = x - last[0]; val dy = y - last[1]; val dz = z - last[2]
            last[0] = x; last[1] = y; last[2] = z
            val jolt = sqrt(dx * dx + dy * dy + dz * dz)
            // Held still for the last ~0.4 s (not walking, not in a pocket), then one sharp change: a soft knock.
            val steady = calm.size >= 16 && calm.average() < 0.9
            calm.addLast(jolt); if (calm.size > 20) calm.removeFirst()
            val now = System.currentTimeMillis()
            if (steady && jolt > 2.6f && now - lastKnock > 1800) { lastKnock = now; knocked() }
        }
    }

    private fun knocked() {
        if (!active || BumpSession.busy) return
        val at = System.currentTimeMillis()
        advertise(fast = true)
        scan(fast = true)
        // Give both phones' fast signals a moment to be heard, then choose.
        main.postDelayed({ choose(at) }, 650)
    }

    private fun choose(knockAt: Long) {
        if (!active || BumpSession.busy) return
        val near = NebulaPrefs(app).bumpRssi
        val ranked = seen.values.map { it to it.best(knockAt - 1200) }.filter { it.second > -127 }.sortedByDescending { it.second }
        val top = ranked.firstOrNull()
        val clear = top != null && top.second >= near && (ranked.size < 2 || top.second - ranked[1].second >= 6)
        if (!clear) { calmDown(2000); return }
        val partner = top!!.first
        // Still together after a moment = hold (Beam). Pulled apart = a bump (contact cards).
        main.postDelayed({
            if (!active || BumpSession.busy) return@postDelayed
            val held = partner.best(System.currentTimeMillis() - 500) >= near - 6
            val mode = if (held) BEAM else CONTACT
            call(partner.raw, mode)
            BumpSession.begin(app, myToken, partner.token, mode)
        }, 1300)
    }

    /** Back to the quiet signal after a while. */
    private fun calmDown(afterMs: Long) = main.postDelayed({ if (active && !BumpSession.busy) { advertise(fast = false); scan(fast = false) } }, afterMs)

    /** The session ended: stop naming the other phone and go quiet. */
    internal fun done() {
        calling = null; callingMode = 0
        if (::app.isInitialized && active) { main.post { advertise(fast = false); scan(fast = false) } }
    }

    private fun call(theirs: ByteArray, mode: Int) { calling = theirs.copyOfRange(0, 3); callingMode = mode; advertise(fast = true) }

    // ------------------------------------------------------------------ the whisper and the listening

    /** 10 bytes: version and mode, our 6-byte code, and the first 3 bytes of the code of the phone we're calling. */
    private fun payload(): ByteArray {
        val b = ByteArray(10)
        b[0] = ((1 shl 4) or (callingMode and 0x0F)).toByte()
        System.arraycopy(token, 0, b, 1, 6)
        calling?.let { System.arraycopy(it, 0, b, 7, 3) }
        return b
    }

    @SuppressLint("MissingPermission")
    private fun advertise(fast: Boolean) {
        if (!active) return
        val bt = app.getSystemService(BluetoothManager::class.java)?.adapter ?: return
        if (!bt.isMultipleAdvertisementSupported) return
        val adv = bt.bluetoothLeAdvertiser ?: return
        advertiser = adv
        runCatching { adCb?.let { adv.stopAdvertising(it) } }
        val settings = AdvertiseSettings.Builder()
            .setAdvertiseMode(if (fast) AdvertiseSettings.ADVERTISE_MODE_LOW_LATENCY else AdvertiseSettings.ADVERTISE_MODE_LOW_POWER)
            .setTxPowerLevel(AdvertiseSettings.ADVERTISE_TX_POWER_LOW)
            .setConnectable(false).setTimeout(0).build()
        val data = AdvertiseData.Builder().setIncludeDeviceName(false).setIncludeTxPowerLevel(false).addServiceData(UUID, payload()).build()
        val cb = object : AdvertiseCallback() {}
        adCb = cb
        runCatching { adv.startAdvertising(settings, data, cb) }
    }

    @SuppressLint("MissingPermission")
    private fun scan(fast: Boolean) {
        if (!active) return
        if (scanCb != null && fastScan == fast) return
        val bt = app.getSystemService(BluetoothManager::class.java)?.adapter ?: return
        val sc = bt.bluetoothLeScanner ?: return
        scanner = sc
        runCatching { scanCb?.let { sc.stopScan(it) } }
        fastScan = fast
        val settings = ScanSettings.Builder()
            .setScanMode(if (fast) ScanSettings.SCAN_MODE_LOW_LATENCY else ScanSettings.SCAN_MODE_LOW_POWER)
            .setReportDelay(0).build()
        val filter = ScanFilter.Builder().setServiceData(UUID, ByteArray(0)).build()
        val cb = object : ScanCallback() {
            override fun onScanResult(type: Int, r: ScanResult) = heard(r)
            override fun onBatchScanResults(rs: MutableList<ScanResult>) { rs.forEach(::heard) }
        }
        scanCb = cb
        runCatching { sc.startScan(listOf(filter), settings, cb) }
        if (fast) calmDown(4000)
    }

    private fun heard(r: ScanResult) {
        val d = r.scanRecord?.getServiceData(UUID) ?: return
        if (d.size < 10 || (d[0].toInt() shr 4) != 1) return
        val theirs = d.copyOfRange(1, 7)
        val id = hex(theirs)
        if (id == myToken) return
        val s = seen.getOrPut(id) { Sighting(id, theirs) }
        val now = System.currentTimeMillis()
        s.samples += now to r.rssi
        s.samples.removeAll { now - it.first > 5000 }
        s.partner = hex(d.copyOfRange(7, 10)); s.mode = d[0].toInt() and 0x0F
        if (seen.size > 40) seen.entries.minByOrNull { it.value.samples.lastOrNull()?.first ?: 0L }?.let { seen.remove(it.key) }
        // They bumped us and are calling us by name: join, even if this phone didn't feel the knock.
        if (s.mode != 0 && s.partner == myToken.substring(0, 6) && !BumpSession.busy && active) {
            call(theirs, s.mode)
            main.post { BumpSession.begin(app, myToken, id, s.mode) }
        }
    }

    private fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it) }
}
