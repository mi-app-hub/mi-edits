// What another app or the launcher hands mi. Edits: files to make a new project of (Open With, Share), or the launcher
// shortcut's New Edit. It can only add (a new project), never change or delete one. Only another app's content:// files
// are taken: a file:// path, or mi. Edits' own provider, could point into mi. Edits' own storage.
package com.jlees.miedits.projects

import android.content.Intent
import android.net.Uri

sealed interface Incoming {
    data class Files(val uris: List<Uri>) : Incoming
    /** The launcher shortcut: ask Video, Audio or Photo, as the home page's + does. */
    data object NewEdit : Incoming
}

/** The launcher shortcut's action (MainActivity registers it). */
const val ACTION_NEW_EDIT = "com.jlees.miedits.NEW_EDIT"

/**
 * What an intent asks for, from its [action], [data] uri and attached [stream] / [streams] (EXTRA_STREAM); null for
 * anything else, or nothing usable. [ownAuthority]: mi. Edits' own FileProvider, never taken in.
 */
fun incoming(action: String?, data: Uri?, stream: Uri?, streams: List<Uri>?, ownAuthority: String): Incoming? {
    if (action == ACTION_NEW_EDIT) return Incoming.NewEdit
    val uris = when (action) {
        Intent.ACTION_VIEW, Intent.ACTION_EDIT -> listOfNotNull(data)
        Intent.ACTION_SEND -> listOfNotNull(stream ?: data)
        Intent.ACTION_SEND_MULTIPLE -> streams.orEmpty()
        else -> emptyList()
    }.filter { it.scheme == "content" && it.authority != ownAuthority }
    return if (uris.isEmpty()) null else Incoming.Files(uris)
}
