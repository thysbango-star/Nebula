package com.nebula.assistant.bump

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.ContactsContract
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject

/**
 * Nebula Contact: your own contact card, made once in Settings, and the cards of people you've bumped phones with.
 * Only what you typed is ever shared, and only after you tap Share on the notch.
 */
data class ContactCard(
    val name: String,
    val phone: String = "",
    val email: String = "",
    val note: String = "",
    /** A small JPEG (256 px), base64. Empty = no photo. */
    val photo: String = "",
    val at: Long = System.currentTimeMillis(),
) {
    val isEmpty get() = name.isBlank() && phone.isBlank() && email.isBlank()

    fun json(): JSONObject = JSONObject().put("name", name).put("phone", phone).put("email", email).put("note", note).put("photo", photo).put("at", at)

    fun bitmap(): Bitmap? = photo.takeIf { it.isNotEmpty() }?.let { runCatching {
        val b = Base64.decode(it, Base64.DEFAULT); BitmapFactory.decodeByteArray(b, 0, b.size)
    }.getOrNull() }

    companion object {
        fun from(o: JSONObject?): ContactCard? = o?.let {
            ContactCard(it.optString("name"), it.optString("phone"), it.optString("email"), it.optString("note"), it.optString("photo"),
                it.optLong("at", System.currentTimeMillis())).takeIf { c -> !c.isEmpty }
        }
    }
}

object NebulaContact {
    private fun sp(ctx: Context) = ctx.applicationContext.getSharedPreferences("nebula_contact", Context.MODE_PRIVATE)

    /** Your card, or null if you haven't made one yet. */
    fun mine(ctx: Context): ContactCard? = ContactCard.from(runCatching { JSONObject(sp(ctx).getString("mine", "") ?: "") }.getOrNull())

    fun saveMine(ctx: Context, c: ContactCard) { sp(ctx).edit().putString("mine", c.json().toString()).apply() }

    /** The name shown on the other phone before anyone chooses: your card's name, else the phone's name. */
    fun posterName(ctx: Context, fallback: String): String = mine(ctx)?.name?.takeIf { it.isNotBlank() } ?: fallback

    /** People you've swapped cards with, newest first. */
    fun met(ctx: Context): List<ContactCard> = runCatching {
        val a = JSONArray(sp(ctx).getString("met", "[]"))
        (0 until a.length()).mapNotNull { ContactCard.from(a.optJSONObject(it)) }
    }.getOrDefault(emptyList())

    fun remember(ctx: Context, c: ContactCard) {
        val list = (listOf(c) + met(ctx).filter { !(it.name == c.name && it.phone == c.phone && it.email == c.email) }).take(100)
        sp(ctx).edit().putString("met", JSONArray().apply { list.forEach { put(it.json()) } }.toString()).apply()
    }

    fun forget(ctx: Context, c: ContactCard) {
        val list = met(ctx).filter { it != c }
        sp(ctx).edit().putString("met", JSONArray().apply { list.forEach { put(it.json()) } }.toString()).apply()
    }

    /** Opens the phone's Contacts app with the card filled in; the person saves it there (no contacts permission needed). */
    fun addToContacts(ctx: Context, c: ContactCard) {
        val i = Intent(ContactsContract.Intents.Insert.ACTION).setType(ContactsContract.RawContacts.CONTENT_TYPE)
            .putExtra(ContactsContract.Intents.Insert.NAME, c.name)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (c.phone.isNotBlank()) i.putExtra(ContactsContract.Intents.Insert.PHONE, c.phone)
        if (c.email.isNotBlank()) i.putExtra(ContactsContract.Intents.Insert.EMAIL, c.email)
        if (c.note.isNotBlank()) i.putExtra(ContactsContract.Intents.Insert.NOTES, c.note)
        c.photo.takeIf { it.isNotEmpty() }?.let { p ->
            val row = android.content.ContentValues().apply {
                put(ContactsContract.Data.MIMETYPE, ContactsContract.CommonDataKinds.Photo.CONTENT_ITEM_TYPE)
                put(ContactsContract.CommonDataKinds.Photo.PHOTO, Base64.decode(p, Base64.DEFAULT))
            }
            i.putParcelableArrayListExtra(ContactsContract.Intents.Insert.DATA, arrayListOf(row))
        }
        runCatching { ctx.startActivity(i) }
    }

    /** A picked photo, squared and shrunk to 256 px, as the base64 JPEG a card carries. */
    fun photoFrom(ctx: Context, uri: Uri): String = runCatching {
        val src = ctx.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it) } ?: return ""
        val side = minOf(src.width, src.height)
        val sq = Bitmap.createBitmap(src, (src.width - side) / 2, (src.height - side) / 2, side, side)
        val small = Bitmap.createScaledBitmap(sq, 256, 256, true)
        val out = java.io.ByteArrayOutputStream(); small.compress(Bitmap.CompressFormat.JPEG, 82, out)
        Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
    }.getOrDefault("")
}
