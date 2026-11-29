package com.tyranor.next.core.game.guide

import android.content.Context
import android.util.Log
import com.tyranor.next.core.cover.CoverImageCache
import com.tyranor.next.core.cover.guideImageFileName
import com.tyranor.next.core.game.model.ScanGame
import com.tyranor.next.core.net.optNonBlankString
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONException
import org.json.JSONObject
import java.io.File

/** Run after the library write commits. The caller supplies the current library on its write queue. */
internal suspend fun cleanupRemovedBooks(
    context: Context,
    removed: List<ScanGame>,
    report: (Exception) -> Unit = { Log.w("BookGuideCleanup", "Could not clean up removed book data", it) },
    withPendingReferences: ((List<ScanGame>) -> Unit) -> Unit = { it(emptyList()) },
    remaining: suspend () -> List<ScanGame>,
) = withContext(Dispatchers.IO) {
    attemptBookCleanup(report) {
        val retained = remaining()
        val retainedUris = retained.mapTo(HashSet(), ScanGame::uri)
        val targets = removed.filterNot { it.uri in retainedUris }
        for (game in targets) {
            currentCoroutineContext().ensureActive()
            attemptBookCleanup(report) {
                LocalGuideStore.removeAndWait(context, game.uri, report) { remove ->
                    withPendingReferences { pending -> if (pending.none { it.uri == game.uri }) remove() }
                }
            }
        }
        if (targets.isNotEmpty()) {
            val coroutine = currentCoroutineContext()
            withPendingReferences { pending ->
                val current = retained + pending
                val currentUris = current.mapTo(HashSet(), ScanGame::uri)
                val stillRemoved = targets.filterNot { it.uri in currentUris }
                if (stillRemoved.isNotEmpty()) {
                    removeUnusedCatalogEntries(context.filesDir, context.cacheDir, stillRemoved, current, coroutine::ensureActive)
                }
            }
        }
    }
}

internal suspend fun attemptBookCleanup(report: (Exception) -> Unit, cleanup: suspend () -> Unit) {
    try {
        cleanup()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (failure: Exception) {
        report(failure)
    }
}

/** Select only entries reachable from a removed binding and from no surviving binding. */
internal fun removeUnusedCatalogEntries(
    filesDir: File,
    cacheDir: File,
    removed: List<ScanGame>,
    retained: List<ScanGame>,
    checkActive: () -> Unit = {},
) {
    cleanupCatalog(filesDir, cacheDir, removed, retained, checkActive)
}

/** Refreshing a damaged response can make previously deferred images eligible for removal. */
internal fun retryCatalogImageCleanup(filesDir: File, cacheDir: File, retained: List<ScanGame>) =
    cleanupCatalog(filesDir, cacheDir, emptyList(), retained, {})

private fun cleanupCatalog(
    filesDir: File,
    cacheDir: File,
    removed: List<ScanGame>,
    retained: List<ScanGame>,
    checkActive: () -> Unit,
) {
    GuideDiskCache(filesDir, cacheDir).cleanup(
        select = { entries, pending ->
            val index = CatalogReferences(entries, checkActive)
            val kept = index.reachableFrom(retained)
            val candidates = index.reachableFrom(removed).toList().asReversed() + pending
            val uncertain = retained.any(index::hasUnknownBinding) || index.mayHaveUnknownLinks(kept)
            val (deferred, deleted) = candidates.distinct().filter { it in entries && it !in kept }.partition {
                uncertain || it in index.corruptEntries || (kept.isNotEmpty() && it in index.incompleteCharacters)
            }
            val deletedKeys = deleted.toSet()
            GuideDiskCache.Removal(deletedKeys, index.imagesFrom(deletedKeys), deferred.toSet())
        },
        checkActive = checkActive,
    ) { pending, remaining ->
        val index = CatalogReferences(remaining, checkActive)
        if (index.hasUnknownImages()) return@cleanup pending
        val referenced = index.imagesFrom(remaining.keys)
        checkActive()
        CoverImageCache.deleteGuideImages(filesDir, cacheDir, pending - referenced)
        emptySet()
    }
}

private class CatalogReferences(entries: Map<String, String?>, checkActive: () -> Unit) {
    private val links = mutableMapOf<String, MutableSet<String>>()
    private val images = mutableMapOf<String, Set<String>>()
    private val aliases = mutableMapOf<String, String>()
    val incompleteCharacters = mutableSetOf<String>()
    val corruptEntries = mutableSetOf<String>()

    init {
        for ((key, raw) in entries) {
            checkActive()
            if (key.startsWith("walkthroughs_")) link(workKey(key.removePrefix("walkthroughs_")), key)
            val body = try {
                raw?.let { JSONObject(it).optJSONObject("body") }
            } catch (_: JSONException) {
                null
            }
            // Leave damaged responses for the normal cache-miss fetch to repair.
            if (body == null || !indexEntry(key, body)) corruptEntries.add(key)
        }
    }

    private fun indexEntry(key: String, body: JSONObject): Boolean {
        when {
            key.startsWith("work_") -> {
                val work = WorkGuideParser.parse(body, 0L) ?: return false
                link(key, workKey(work.workId))
                work.characters.forEach { link(key, "character_${it.id}") }
                work.relations.filter { it.medium.isEmpty() || it.medium == "galgame" }
                    .forEach { link(key, workKey(it.workId)) }
                recordImages(key, listOfNotNull(work.cover) + work.screenshots + work.characters.mapNotNull { it.image })
            }
            key.startsWith("walkthroughs_") -> {
                body.optJSONArray("items").objects().mapNotNull(WalkthroughParser::parseSummary)
                    .forEach { link(key, "walkthrough_${it.id}") }
                if (body.hasMorePages()) return false
            }
            key.startsWith("walkthrough_") -> {
                val walkthrough = WalkthroughParser.parse(body, 0L) ?: return false
                workId(walkthrough.summary.workId)?.let { link(workKey(it), key) }
                walkthrough.characters.mapNotNull { it.characterId }.forEach { link(key, "character_$it") }
            }
            key.startsWith("character_") -> {
                val character = CharacterGuideParser.parse(body, 0L) ?: return false
                val appearances = body.optJSONObject("appearances")
                if (appearances == null || appearances.hasMorePages()) incompleteCharacters += key
                recordImages(key, listOfNotNull(character.image))
                character.appearances.filter { it.medium.isEmpty() || it.medium == "galgame" }.forEach {
                    val work = workKey(it.workId)
                    link(work, key)
                    link(key, work)
                }
            }
            key.startsWith("vndb_") -> {
                val id = workId(body.optNonBlankString("id")) ?: return false
                aliases[key] = id
                link(workKey(id), key)
            }
        }
        return true
    }

    fun mayHaveUnknownLinks(retained: Set<String>): Boolean = retained.isNotEmpty() &&
        (incompleteCharacters.any { it in retained } || corruptEntries.any { key ->
            // Character appearances and walkthrough ownership can also create links from other entries.
            key in retained || key.startsWith("character_") || key.startsWith("walkthrough_")
        })

    fun hasUnknownImages(): Boolean = corruptEntries.any { it.startsWith("work_") || it.startsWith("character_") }

    fun hasUnknownBinding(game: ScanGame): Boolean =
        workId(game.nextmoeId) == null && vndbKey(game.vndbId)?.let { it !in aliases } == true

    fun reachableFrom(games: List<ScanGame>): Set<String> {
        val reachable = mutableSetOf<String>()
        val pending = ArrayDeque<String>()
        for (game in games) {
            val work = workId(game.nextmoeId) ?: aliases[vndbKey(game.vndbId)]
            work?.let { pending.add(workKey(it)) }
        }
        while (pending.isNotEmpty()) {
            val key = pending.removeFirst()
            if (reachable.add(key)) pending.addAll(links[key].orEmpty())
        }
        return reachable
    }

    fun imagesFrom(entries: Set<String>): Set<String> = entries.flatMapTo(HashSet()) { images[it].orEmpty() }

    private fun link(from: String, to: String) {
        if (from != to) links.getOrPut(from, ::mutableSetOf).add(to)
    }

    private fun recordImages(key: String, values: List<GuideImage>) {
        images[key] = values.mapTo(HashSet()) { guideImageFileName(it.url) }
    }

    private fun workKey(id: String): String = "work_$id"

    private fun workId(raw: String?): String? =
        raw?.trim()?.takeIf { it.length in 1..20 && it.all(Char::isDigit) }

    private fun vndbKey(raw: String?): String? =
        raw?.trim()?.removePrefix("v")?.takeIf { it.isNotEmpty() && it.all(Char::isDigit) }?.let { "vndb_v$it" }
}
