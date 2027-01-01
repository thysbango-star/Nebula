package com.nebula.assistant.bump

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import com.google.android.gms.nearby.Nearby
import com.google.android.gms.nearby.connection.AdvertisingOptions
import com.google.android.gms.nearby.connection.ConnectionInfo
import com.google.android.gms.nearby.connection.ConnectionLifecycleCallback
import com.google.android.gms.nearby.connection.ConnectionResolution
import com.google.android.gms.nearby.connection.ConnectionsClient
import com.google.android.gms.nearby.connection.DiscoveredEndpointInfo
import com.google.android.gms.nearby.connection.DiscoveryOptions
import com.google.android.gms.nearby.connection.EndpointDiscoveryCallback
import com.google.android.gms.nearby.connection.Payload
import com.google.android.gms.nearby.connection.PayloadCallback
import com.google.android.gms.nearby.connection.PayloadTransferUpdate
import com.google.android.gms.nearby.connection.Strategy
import com.nebula.assistant.beam.BeamController
import com.nebula.assistant.beam.BeamItem
import com.nebula.assistant.beam.BeamUi
import com.nebula.assistant.beam.Offer
import com.nebula.assistant.beam.OfferItem
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

/**
 * After a bump: the two phones connect directly with Android's Nearby Connections (Bluetooth, then Wi-Fi Direct for
 * speed; encrypted, no internet or shared Wi-Fi needed), find each other by the pair of codes they just exchanged, and
 * then swap contact cards (each side chooses Share or Receive only) or Beam photos straight across.
 */
object BumpSession {
    private const val SERVICE = "com.nebula.assistant.bump"
    private val main = Handler(Looper.getMainLooper())
    private val io = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile var busy = false; private set
    private lateinit var app: Context
    private var client: ConnectionsClient? = null
    private var endpoint: String? = null
    private var pair = ""
    private var me = ""
    private var leader = false
    private var mode = 0
    private var theirName = ""
    private var theirPoster: ContactCard? = null

    // contact swap
    private var myChoice: Boolean? = null     // true = shared my card, false = receive only
    private var theirCard: ContactCard? = null
    private var theirsArrived = false

    // beam
    private var outgoing: List<BeamItem> = emptyList()
    private val outIds = HashMap<Long, Int>()
    private val outDone = HashSet<Long>()
    private val outBytes = HashMap<Long, Long>()
    private var incoming: Offer? = null
    private val inIds = HashMap<Long, OfferItem>()
    private val saved = ArrayList<Uri>()
    private val inBytes = HashMap<Long, Long>()
    private var finished = 0

    private val giveUp = Runnable { fail("Couldn't connect. Hold the phones together and try again.") }

    fun begin(ctx: Context, myToken: String, theirToken: String, m: Int) {
        if (busy) return
        app = ctx.applicationContext
        busy = true
        me = myToken; pair = listOf(myToken, theirToken).sorted().joinToString("")
        leader = myToken < theirToken
        mode = m
        endpoint = null; theirName = ""; theirPoster = null; myChoice = null; theirCard = null; theirsArrived = false
        outgoing = emptyList(); outIds.clear(); outDone.clear(); outBytes.clear(); incoming = null; inIds.clear(); saved.clear(); inBytes.clear(); finished = 0
        BeamController.init(app)
        BeamController.show(BeamUi.Bumping(if (m == Bump.BEAM) "beam" else "contact"))
        buzz(30)
        val c = Nearby.getConnectionsClient(app)
        client = c
        val name = "NB1|$pair|$me|$mode"
        runCatching {
            c.startAdvertising(name, SERVICE, lifecycle, AdvertisingOptions.Builder().setStrategy(Strategy.P2P_POINT_TO_POINT).build())
                .addOnFailureListener { e -> if (endpoint == null) note("advertise: ${e.message}") }
            c.startDiscovery(SERVICE, discovery, DiscoveryOptions.Builder().setStrategy(Strategy.P2P_POINT_TO_POINT).build())
                .addOnFailureListener { e -> if (endpoint == null) note("discover: ${e.message}") }
        }.onFailure { fail("Nearby sharing isn't available on this phone (${it.javaClass.simpleName}).") ; return }
        main.postDelayed(giveUp, 18_000)
    }

    /** Ends the session quietly (the notch closed, or it's finished). */
    fun end() {
        if (!busy) return
        busy = false
        main.removeCallbacks(giveUp)
        runCatching { client?.stopAdvertising(); client?.stopDiscovery(); client?.stopAllEndpoints() }
        client = null; endpoint = null
        Bump.done()
    }

    private fun fail(why: String) {
        if (!busy) return
        end()
        BeamController.show(BeamUi.Failed(why, canLink = false, canRetry = false))
    }

    private fun note(s: String) = com.nebula.assistant.support.Reporter.note("bump: $s")

    // ------------------------------------------------------------------ finding each other

    private val discovery = object : EndpointDiscoveryCallback() {
        override fun onEndpointFound(id: String, info: DiscoveredEndpointInfo) {
            // The phone with the smaller code asks; the other accepts. Only the phone we bumped matches the pair.
            if (!busy || endpoint != null || !leader || !info.endpointName.startsWith("NB1|$pair|")) return
            client?.requestConnection("NB1|$pair|$me|$mode", id, lifecycle)?.addOnFailureListener { e -> note("request: ${e.message}") }
        }
        override fun onEndpointLost(id: String) {}
    }

    private val lifecycle = object : ConnectionLifecycleCallback() {
        override fun onConnectionInitiated(id: String, info: ConnectionInfo) {
            if (busy && endpoint == null && info.endpointName.startsWith("NB1|$pair|")) client?.acceptConnection(id, payloads)
            else client?.rejectConnection(id)
        }
        override fun onConnectionResult(id: String, r: ConnectionResolution) {
            if (!busy || !r.status.isSuccess || endpoint != null) return
            endpoint = id
            main.removeCallbacks(giveUp)
            runCatching { client?.stopAdvertising(); client?.stopDiscovery() }
            hello()
        }
        override fun onDisconnected(id: String) {
            if (id != endpoint || !busy) return
            val ui = BeamController.ui.value
            if (ui is BeamUi.Sending || ui is BeamUi.Receiving || ui is BeamUi.ContactAsk || ui is BeamUi.ContactWait || ui is BeamUi.BumpPick || ui is BeamUi.Incoming)
                fail("The other phone went away.")
            else end()
        }
    }

    private fun send(o: JSONObject) { val e = endpoint ?: return; client?.sendPayload(e, Payload.fromBytes(o.toString().toByteArray())) }

    private fun deviceName() = runCatching { android.provider.Settings.Global.getString(app.contentResolver, "device_name") }.getOrNull()?.takeIf { it.isNotBlank() }
        ?: "${Build.MANUFACTURER.replaceFirstChar { it.uppercase() }} ${Build.MODEL}"

    /** Both sides say who they are: the name (and photo) on their card, nothing else yet. */
    private fun hello() {
        val mine = NebulaContact.mine(app)
        send(JSONObject().put("t", "hello").put("mode", mode).put("name", NebulaContact.posterName(app, deviceName())).put("photo", mine?.photo.orEmpty()))
    }

    // ------------------------------------------------------------------ messages

    private val payloads = object : PayloadCallback() {
        override fun onPayloadReceived(id: String, p: Payload) {
            when (p.type) {
                Payload.Type.BYTES -> { val o = runCatching { JSONObject(String(p.asBytes() ?: return)) }.getOrNull() ?: return; main.post { onMessage(o) } }
                Payload.Type.STREAM -> { val item = inIds[p.id] ?: return; val s = p.asStream()?.asInputStream() ?: return; io.launch { receiveFile(item, p.id, s) } }
                else -> {}
            }
        }
        override fun onPayloadTransferUpdate(id: String, u: PayloadTransferUpdate) { main.post { progress(u) } }
    }

    private fun onMessage(o: JSONObject) {
        if (!busy) return
        when (o.optString("t")) {
            "hello" -> {
                theirName = o.optString("name").ifBlank { "Nearby phone" }
                theirPoster = ContactCard(theirName, photo = o.optString("photo"))
                if (!leader) mode = o.optInt("mode", mode)
                if (mode == Bump.BEAM) BeamController.show(BeamUi.BumpPick(theirName, captureCanPick(app)))
                else BeamController.show(BeamUi.ContactAsk(theirName, theirPoster?.bitmap()))
                buzz(40)
            }
            "card" -> { theirCard = ContactCard.from(o.optJSONObject("card")); theirsArrived = true; maybeFinishContact() }
            "nocard" -> { theirCard = null; theirsArrived = true; maybeFinishContact() }
            "offer" -> {
                val arr = o.optJSONArray("items") ?: JSONArray()
                val items = (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }.map { it.optLong("pid") to OfferItem(it.optString("name"), it.optLong("size"), it.optString("mime")) }
                inIds.clear(); items.forEach { inIds[it.first] = it.second }
                val offer = Offer(o.optString("id"), theirName, "bump", items.map { it.second }, "", null)
                incoming = offer
                BeamController.bumpAnswer = { ok -> answer(ok) }
                BeamController.show(BeamUi.Incoming(offer))
                buzz(60)
            }
            "answer" -> if (o.optBoolean("ok")) startSending() else { end(); BeamController.show(BeamUi.Failed("They said no.", canLink = false, canRetry = false)) }
            "done" -> {}
        }
    }

    // ------------------------------------------------------------------ contact cards

    /** The Share / Receive only buttons on the notch. */
    fun chooseContact(share: Boolean) {
        if (!busy || mode != Bump.CONTACT || myChoice != null) return
        myChoice = share
        val mine = NebulaContact.mine(app)
        if (share && mine != null) send(JSONObject().put("t", "card").put("card", mine.json())) else send(JSONObject().put("t", "nocard"))
        if (!theirsArrived) BeamController.show(BeamUi.ContactWait(theirName))
        maybeFinishContact()
    }

    private fun maybeFinishContact() {
        if (myChoice == null || !theirsArrived) return
        val card = theirCard
        if (card != null) NebulaContact.remember(app, card)
        BeamController.show(BeamUi.ContactDone(theirName, card, myChoice == true && NebulaContact.mine(app) != null))
        buzz(40)
        main.postDelayed({ end() }, 800)
    }

    // ------------------------------------------------------------------ beam: photos straight to the phone you're holding

    /** Sends what was picked in Gallery or Capture. */
    fun sendFiles(items: List<BeamItem>) {
        if (!busy || endpoint == null) { BeamController.show(BeamUi.Failed("The other phone isn't connected any more.", canLink = false, canRetry = false)); return }
        val files = items.filter { it.uri != null }
        if (files.isEmpty()) return
        outgoing = files; outIds.clear(); outDone.clear(); outBytes.clear()
        val payloadsOut = files.mapNotNull { it to (runCatching { app.contentResolver.openInputStream(it.uri!!) }.getOrNull() ?: return@mapNotNull null) }
            .map { (item, stream) -> item to Payload.fromStream(stream) }
        pendingStreams = payloadsOut
        payloadsOut.forEachIndexed { i, (_, p) -> outIds[p.id] = i }
        val arr = JSONArray()
        payloadsOut.forEach { (item, p) -> arr.put(JSONObject().put("pid", p.id).put("name", item.name).put("size", item.size).put("mime", item.mime)) }
        send(JSONObject().put("t", "offer").put("id", System.currentTimeMillis().toString()).put("items", arr))
        BeamController.show(BeamUi.Waiting(theirName, ""))
    }

    private var pendingStreams: List<Pair<BeamItem, Payload>> = emptyList()

    private fun startSending() {
        val e = endpoint ?: return
        BeamController.show(BeamUi.Sending(theirName, 0f, pendingStreams.size, ""))
        pendingStreams.forEach { (_, p) -> client?.sendPayload(e, p) }
    }

    private fun answer(ok: Boolean) {
        BeamController.bumpAnswer = null
        send(JSONObject().put("t", "answer").put("ok", ok))
        if (!ok) { end(); BeamController.close() }
        else BeamController.show(BeamUi.Receiving(theirName, 0f, inIds.size))
    }

    private fun progress(u: PayloadTransferUpdate) {
        if (!busy) return
        val id = u.payloadId
        if (outIds.containsKey(id)) {
            outBytes[id] = u.bytesTransferred
            if (u.status == PayloadTransferUpdate.Status.SUCCESS) outDone += id
            if (u.status == PayloadTransferUpdate.Status.FAILURE || u.status == PayloadTransferUpdate.Status.CANCELED) { fail("The Beam stopped halfway."); return }
            val total = outgoing.sumOf { it.size }.coerceAtLeast(1)
            val p = (outBytes.values.sum().toFloat() / total).coerceIn(0f, 1f)
            if (outDone.size == outIds.size) {
                BeamController.show(BeamUi.Sent(theirName, outIds.size, "bump")); buzz(40)
                main.postDelayed({ end(); if (BeamController.ui.value is BeamUi.Sent) BeamController.close() }, 4500)
            } else BeamController.show(BeamUi.Sending(theirName, p, outIds.size, ""))
        } else if (inIds.containsKey(id)) {
            inBytes[id] = u.bytesTransferred
            val total = inIds.values.sumOf { it.size }.coerceAtLeast(1)
            if (saved.size < inIds.size && BeamController.ui.value is BeamUi.Receiving)
                BeamController.show(BeamUi.Receiving(theirName, (inBytes.values.sum().toFloat() / total).coerceIn(0f, 1f), inIds.size))
        }
    }

    private fun receiveFile(item: OfferItem, id: Long, input: java.io.InputStream) {
        val uri = runCatching { save(item, input) }.getOrNull()
        main.post {
            if (uri != null) saved += uri
            finished++
            if (finished >= inIds.size) {
                BeamController.show(BeamUi.Received(theirName, saved.size, ArrayList(saved), null)); buzz(40)
                saved.firstOrNull()?.let { com.nebula.assistant.notch.DropOverlay.arrive(app, it) }
                main.postDelayed({ end() }, 800)
            }
        }
    }

    /** Saves into Downloads/Nebula Beam (photos and videos also show in the gallery). */
    private fun save(item: OfferItem, input: java.io.InputStream): Uri? {
        val r = app.contentResolver
        val safe = item.name.replace(Regex("[\\\\/:*?\"<>|]"), "_").take(120).ifBlank { "beam-${System.currentTimeMillis()}" }
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, safe); put(MediaStore.MediaColumns.MIME_TYPE, item.mime.ifBlank { "application/octet-stream" })
            if (Build.VERSION.SDK_INT >= 29) { put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/Nebula Beam"); put(MediaStore.MediaColumns.IS_PENDING, 1) }
        }
        val coll = if (Build.VERSION.SDK_INT >= 29) MediaStore.Downloads.EXTERNAL_CONTENT_URI else MediaStore.Files.getContentUri("external")
        val uri = r.insert(coll, values) ?: return null
        input.use { inp -> r.openOutputStream(uri)?.use { out -> inp.copyTo(out, 256 * 1024) } ?: return null }
        if (Build.VERSION.SDK_INT >= 29) r.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
        return uri
    }

    // ------------------------------------------------------------------ bits

    /** Capture (Rovian's gallery) can be the picker once it answers "pick a photo"; otherwise Android's photo picker. */
    fun captureCanPick(ctx: Context): Boolean = runCatching {
        ctx.packageManager.queryIntentActivities(captureIntent(), 0).isNotEmpty()
    }.getOrDefault(false)

    fun captureIntent(): Intent = Intent(Intent.ACTION_GET_CONTENT).setType("image/*").addCategory(Intent.CATEGORY_OPENABLE)
        .putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true).setPackage("com.rovian.capture")

    val name: String get() = theirName

    private fun buzz(ms: Long) = runCatching {
        if (!com.nebula.assistant.data.NebulaPrefs(app).beamHaptics) return@runCatching
        val v = if (Build.VERSION.SDK_INT >= 31) app.getSystemService(android.os.VibratorManager::class.java).defaultVibrator
            else @Suppress("DEPRECATION") app.getSystemService(android.os.Vibrator::class.java)
        v?.vibrate(android.os.VibrationEffect.createOneShot(ms, 150))
    }
}
