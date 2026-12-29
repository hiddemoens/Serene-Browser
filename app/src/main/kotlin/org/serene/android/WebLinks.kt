@file:JvmName("WebLinks")

package org.serene.android

import android.content.Intent
import android.net.Uri
import android.util.Patterns

private fun webUri(value: String): Uri? {
    val uri = Uri.parse(value)
    if (!uri.scheme.equals("https", true) && !uri.scheme.equals("http", true)) return null
    return uri.takeUnless { it.host.isNullOrEmpty() }
}

internal fun isWebUrl(value: String): Boolean = webUri(value) != null

internal fun externalGlanceLink(source: String, destination: String): Boolean {
    val origin = webUri(source) ?: return false
    val target = webUri(destination) ?: return false
    return target.userInfo == null && !origin.host.equals(target.host, ignoreCase = true)
}

internal fun sharedWebLink(intent: Intent): String? {
    if (intent.action != Intent.ACTION_SEND || intent.type != "text/plain") return null
    val text = intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString()?.trim { it <= ' ' } ?: return null

    // Preserve the full URL and reject credentials before scanning prose for embedded links.
    if (text.none { Character.isWhitespace(it) }) {
        webUri(text)?.let { uri -> return text.takeIf { uri.userInfo == null } }
    }
    val matches = Patterns.WEB_URL.matcher(text)
    while (matches.find()) {
        val candidate = matches.group()
        val uri = webUri(candidate) ?: continue
        if (uri.userInfo == null) return candidate
    }
    return null
}

internal fun addressUrl(value: String, shortcuts: SearchShortcuts, searchEngine: String): String {
    if (value == "about:license" || isWebUrl(value)) return value
    shortcuts.resolve(value)?.let { return it }

    if (' ' !in value && ('.' in value || value.startsWith("localhost"))) {
        val candidate = "https://$value"
        if (isWebUrl(candidate)) return candidate
    }

    val base = when (searchEngine) {
        "Google" -> "https://www.google.com/search?q="
        "Bing" -> "https://www.bing.com/search?q="
        "Brave" -> "https://search.brave.com/search?q="
        else -> "https://duckduckgo.com/?q="
    }
    return base + Uri.encode(value)
}
