package com.nebula.assistant.data

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri

/**
 * The keys the person put into Nebula, for the other Rovian apps on this phone: add a Gemini key in Nebula once and
 * The Space, Forma and the rest use it too.
 *
 * Only apps signed with the same Rovian key can read it: the provider needs com.rovian.permission.AI_KEYS, a
 * signature permission Nebula defines. Everyone else gets a SecurityException from Android before this code runs.
 * Keys are never logged, and the provider can't be written to.
 *
 * content://com.nebula.assistant.keys/keys    every key Nebula has (columns "name", "value")
 * content://com.nebula.assistant.keys/gemini  just the Gemini key (no row when there isn't one)
 * content://com.nebula.assistant.keys/groq    just the Groq key in use
 */
class KeyProvider : ContentProvider() {
    override fun onCreate() = true

    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor? {
        val ctx = context ?: return null
        val prefs = NebulaPrefs(ctx)
        val want = uri.lastPathSegment ?: "keys"
        val rows = MatrixCursor(arrayOf("name", "value"))
        listOf("gemini" to prefs.geminiKey, "groq" to prefs.groqKey).forEach { (name, value) ->
            if (value.isNotBlank() && (want == "keys" || want == name)) rows.addRow(arrayOf(name, value))
        }
        return rows
    }

    override fun getType(uri: Uri) = "vnd.android.cursor.dir/vnd.rovian.key"
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?) = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?) = 0
}
