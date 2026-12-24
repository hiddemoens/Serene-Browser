package org.serene.android

import android.content.Context
import android.content.SharedPreferences
import mozilla.appservices.places.BookmarkRoot
import mozilla.appservices.places.PlacesApi
import mozilla.appservices.places.uniffi.BookmarkItem
import mozilla.appservices.places.uniffi.VisitObservation
import mozilla.appservices.places.uniffi.VisitType
import java.net.URI
import java.util.UUID

/** Places owns the synced tree and visit timestamps. Only the account worker touches it. */
internal class SyncLibrary(private val context: Context, private val prefs: SharedPreferences) {
    companion object {
        private const val DB = "placesDatabase"
        private const val LINK = "mobileBookmark."
        private const val PENDING = "new:"
        fun webUrl(value: String): Boolean = try {
            val uri = URI.create(value)
            uri.host != null && uri.rawUserInfo == null && uri.port <= 65535 &&
                (uri.scheme.equals("https", true) || uri.scheme.equals("http", true))
        } catch (_: IllegalArgumentException) { false }
    }

    private var api: PlacesApi? = null
    private val writer get() = open().getWriter()

    fun open(): PlacesApi {
        api?.let { return it }
        // Never reuse another account's database, even if cleanup was interrupted.
        val name = prefs.getString(DB, null) ?: "places-${UUID.randomUUID()}.sqlite".also {
            check(prefs.edit().putString(DB, it).commit())
        }
        val file = context.getDatabasePath(name)
        if (!file.exists()) {
            val edit = prefs.edit()
            prefs.all.keys.filter { it.startsWith(LINK) }.forEach { edit.remove(it) }
            check(edit.commit())
        }
        return PlacesApi(file.absolutePath).also {
            it.registerWithSyncManager()
            api = it
        }
    }

    fun disconnect() {
        val name = prefs.getString(DB, null)
        api?.close()
        api = null
        if (name != null) context.deleteDatabase(name)
    }

    fun visit(title: String, url: String, at: Long) {
        if (webUrl(url)) writer.noteObservation(VisitObservation(url, title, VisitType.LINK, at = at))
    }

    fun forget(url: String?) {
        if (url == null) writer.deleteEverything() else writer.deleteVisitsFor(url)
    }

    fun recent(): List<MozillaSync.LibraryItem> =
        writer.getVisitPage(0, 500, emptyList()).asSequence()
            .filter { it.isRemote && !it.isHidden && webUrl(it.url) }
            .distinctBy { it.url }.take(200)
            .map { MozillaSync.LibraryItem("", it.title.orEmpty().ifBlank { it.url }, it.url, "") }
            .toList()

    // Mobile bookmarks keep their Container in WorkspaceStore. Never infer a desktop
    // deletion from a missing local row, an empty layout or a truncated query.
    fun importMobile(bookmarks: List<WorkspaceStore.Shortcut>) {
        for (item in bookmarks.asReversed()) {
            if (!webUrl(item.url()) || prefs.contains(LINK + item.id())) continue
            val guid = writer.createBookmarkItem(BookmarkRoot.Mobile.id, item.url(), item.title(), 0u)
            check(prefs.edit().putString(LINK + item.id(), PENDING + guid).commit())
        }
    }

    fun edit(guid: String, title: String?, first: Boolean) {
        if (writer.getBookmark(guid) !is BookmarkItem.Bookmark) return
        when {
            first -> writer.updateBookmark(guid, null, 0u, null, null)
            title != null -> writer.updateBookmark(guid, null, null, title, null)
            else -> writer.deleteBookmarkNode(guid)
        }
    }

    fun editMobile(item: WorkspaceStore.Shortcut, title: String?, first: Boolean) {
        val key = LINK + item.id()
        val guid = prefs.getString(key, null)?.removePrefix(PENDING) ?: return
        edit(guid, title, first)
        if (!first && title == null) prefs.edit().remove(key).apply()
    }

    fun bookmarks(): List<MozillaSync.LibraryItem> {
        open()
        val result = mutableListOf<MozillaSync.LibraryItem>()
        val links = prefs.all.entries.filter { it.key.startsWith(LINK) }
            .associate { (it.value as String).removePrefix(PENDING) to it.key.removePrefix(LINK) }
        fun collect(node: BookmarkItem, path: String) {
            when (node) {
                is BookmarkItem.Folder -> {
                    val name = when (node.f.guid) {
                        BookmarkRoot.Root.id -> ""
                        BookmarkRoot.Mobile.id -> "Mobile"
                        BookmarkRoot.Menu.id -> "Bookmarks Menu"
                        BookmarkRoot.Toolbar.id -> "Bookmarks Toolbar"
                        BookmarkRoot.Unfiled.id -> "Other Bookmarks"
                        else -> node.f.title.orEmpty()
                    }
                    val folder = if (path.isEmpty()) name else "$path / $name"
                    node.f.childNodes?.forEach { collect(it, folder) }
                }
                is BookmarkItem.Bookmark -> {
                    val b = node.b
                    if (webUrl(b.url)) result.add(MozillaSync.LibraryItem(b.guid,
                        b.title.orEmpty().ifBlank { b.url }, b.url, path, links[b.guid]))
                }
                is BookmarkItem.Separator -> Unit
            }
        }
        val root = checkNotNull(writer.getBookmarksTree(BookmarkRoot.Root.id, true))
        collect(root, "")
        return result
    }

    // Places may deduplicate a new mobile bookmark against a desktop bookmark and
    // retain the desktop GUID. Only a previously confirmed link can be deleted.
    fun reconcile(local: List<WorkspaceStore.Shortcut>): Pair<List<MozillaSync.LibraryItem>, Set<String>> {
        val tree = bookmarks().toMutableList()
        val known = tree.mapTo(mutableSetOf()) { it.guid }
        val removed = mutableSetOf<String>()
        val edit = prefs.edit()
        for (item in local) {
            val key = LINK + item.id()
            val link = prefs.getString(key, null) ?: continue
            val guid = link.removePrefix(PENDING)
            if (guid in known || writer.getBookmark(guid) != null) {
                if (link != guid) edit.putString(key, guid)
            } else if (link == guid) {
                removed.add(item.id())
            } else {
                val match = tree.indices.singleOrNull { i ->
                    val b = tree[i]
                    b.mobileId == null && b.folder == "Mobile" && b.url == item.url() && b.title == item.title()
                }
                if (match != null) {
                    tree[match] = tree[match].copy(mobileId = item.id())
                    edit.putString(key, tree[match].guid)
                } else edit.remove(key)
            }
        }
        check(edit.commit())
        return tree to removed
    }
}
