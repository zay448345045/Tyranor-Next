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
import org.json.JSONObject
import java.io.File

/** Run after the library write commits. The caller supplies the current library on its write queue. */
internal suspend fun cleanupRemovedBooks(
    context: Context,
    removed: List<ScanGame>,
    report: (Exception) -> Unit = { Log.w("BookGuideCleanup", "Could not clean up removed book data", it) },
    remaining: suspend () -> List<ScanGame>,
) = withContext(Dispatchers.IO) {
    attemptBookCleanup(report) {
        val retained = remaining()
        val retainedUris = retained.mapTo(HashSet(), ScanGame::uri)
        val targets = removed.filterNot { it.uri in retainedUris }
        for (game in targets) {
            currentCoroutineContext().ensureActive()
            attemptBookCleanup(report) { LocalGuideStore.removeAndWait(context, game.uri) }
        }
        if (targets.isNotEmpty()) {
            val coroutine = currentCoroutineContext()
            removeUnusedCatalogEntries(context.filesDir, context.cacheDir, targets, retained, coroutine::ensureActive)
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
    var imagesToRemove = emptySet<String>()
    GuideDiskCache(filesDir, cacheDir).removeEntries(
        select = { entries ->
            val index = CatalogReferences(entries, checkActive)
            // An unresolved VNDB-only binding could still refer to a candidate work.
            if (retained.any(index::hasUnknownBinding)) return@removeEntries emptySet()
            val candidates = index.reachableFrom(removed)
            val kept = index.reachableFrom(retained)
            val deleted = entries.keys.intersect(candidates - kept)
            imagesToRemove = index.imagesFrom(deleted) - index.imagesFrom(entries.keys - deleted)
            checkActive()
            deleted
        },
        afterRemove = {
            checkActive()
            CoverImageCache.deleteGuideImages(filesDir, cacheDir, imagesToRemove)
        },
    )
}

private class CatalogReferences(entries: Map<String, String>, checkActive: () -> Unit) {
    private val links = mutableMapOf<String, MutableSet<String>>()
    private val images = mutableMapOf<String, Set<String>>()
    private val aliases = mutableMapOf<String, String>()

    init {
        for ((key, raw) in entries) {
            checkActive()
            val body = JSONObject(raw).getJSONObject("body")
            when {
                key.startsWith("work_") -> {
                    val work = requireNotNull(WorkGuideParser.parse(body, 0L))
                    link(key, workKey(work.workId))
                    work.characters.forEach { link(key, "character_${it.id}") }
                    work.relations.filter { it.medium.isEmpty() || it.medium == "galgame" }
                        .forEach { link(key, workKey(it.workId)) }
                    recordImages(key, listOfNotNull(work.cover) + work.screenshots + work.characters.mapNotNull { it.image })
                }
                key.startsWith("walkthroughs_") -> {
                    val work = workKey(key.removePrefix("walkthroughs_"))
                    link(work, key)
                    body.optJSONArray("items").objects().mapNotNull(WalkthroughParser::parseSummary)
                        .forEach { link(key, "walkthrough_${it.id}") }
                }
                key.startsWith("walkthrough_") -> {
                    val walkthrough = requireNotNull(WalkthroughParser.parse(body, 0L))
                    workId(walkthrough.summary.workId)?.let { link(workKey(it), key) }
                    walkthrough.characters.mapNotNull { it.characterId }.forEach { link(key, "character_$it") }
                }
                key.startsWith("character_") -> {
                    val character = requireNotNull(CharacterGuideParser.parse(body, 0L))
                    recordImages(key, listOfNotNull(character.image))
                    character.appearances.filter { it.medium.isEmpty() || it.medium == "galgame" }.forEach {
                        val work = workKey(it.workId)
                        link(work, key)
                        link(key, work)
                    }
                }
                key.startsWith("vndb_") -> {
                    workId(body.optNonBlankString("id"))?.let {
                        aliases[key] = it
                        link(workKey(it), key)
                    }
                }
            }
        }
    }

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
