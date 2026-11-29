package com.tyranor.next.ui.game

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import com.tyranor.next.R
import com.tyranor.next.core.game.guide.CharacterGuide
import com.tyranor.next.core.game.guide.GuideBucket
import com.tyranor.next.core.game.guide.GuideCredit
import com.tyranor.next.core.game.guide.GuideImage
import com.tyranor.next.core.game.guide.GuidePopularity
import com.tyranor.next.core.game.guide.GuideRating
import com.tyranor.next.core.game.guide.GuideResult
import com.tyranor.next.core.game.guide.LocalGuideCandidate
import com.tyranor.next.core.game.guide.LocalGuideStore
import com.tyranor.next.core.game.guide.WorkGuide
import com.tyranor.next.core.game.guide.WorkGuideService
import com.tyranor.next.core.game.guide.loadGuideEntry
import com.tyranor.next.theme.CurrentBookPaperPalette
import com.tyranor.next.theme.SecondaryTextColor
import com.tyranor.next.theme.ShelfBookMarker
import com.tyranor.next.theme.TextColor
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.tyranor.next.ui.common.AppAlertDialog
import com.tyranor.next.ui.common.ByteFormats
import com.tyranor.next.ui.common.DialogTextButton
import com.tyranor.next.ui.common.motion.BlurCrossfade
import com.tyranor.next.ui.common.motion.MotionHaptics
import com.tyranor.next.ui.common.motion.pressSquish
import com.tyranor.next.ui.common.motion.shelfBookMarker
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.NumberFormat
import java.time.MonthDay
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs

/**
 * 读本里点开的小页：评分与人气、全部制作人员、截图大图、角色、关联作品。每一页都是一个 [AppAlertDialog]，
 * 在书里经 `LocalAppDialogHost` 翻成书的下一页；在一页上再点开别的（角色 → 出场作品）就再往后翻一页，
 * 返回一次翻回一页。[key] 用来去重：已经翻开的同一页再点一次，就翻回到它那一页。
 */
internal sealed interface ReaderDetail {
    val key: String

    data object Ratings : ReaderDetail {
        override val key = "ratings"
    }

    data object Staff : ReaderDetail {
        override val key = "staff"
    }

    data class Screens(val start: Int) : ReaderDetail {
        override val key = "screens"
    }

    data class Character(val id: String, val name: String) : ReaderDetail {
        override val key = "character:$id"
    }

    data class Work(val id: String, val title: String) : ReaderDetail {
        override val key = "work:$id"
    }

    /** 从游戏目录挑一个 txt 导入成攻略。 */
    data object LocalPicker : ReaderDetail {
        override val key = "local-picker"
    }

    /** 导入攻略的章节目录：点一章翻到它的第一页。 */
    data object LocalContents : ReaderDetail {
        override val key = "local-contents"
    }

    /** 移除导入的攻略前确认一下。 */
    data object LocalRemove : ReaderDetail {
        override val key = "local-remove"
    }
}

@Composable
internal fun ShelfBookReaderDetailPage(reader: ShelfBookReader, detail: ReaderDetail) {
    if (detail == ReaderDetail.LocalRemove) {
        LocalGuideRemovePage(reader)
        return
    }
    val work = reader.work as? ReaderLoad.Ready
    val guide = work?.value
    // 评分 / 制作人员 / 截图翻的是这本书的资料：资料没了（换绑、重来）这一页也跟着合上
    val needsGuide = detail is ReaderDetail.Ratings || detail is ReaderDetail.Staff || detail is ReaderDetail.Screens
    if (needsGuide && guide == null) {
        LaunchedEffect(detail) { reader.closeDetail(detail) }
        return
    }
    val title = when (detail) {
        ReaderDetail.Ratings -> stringResource(R.string.game_book_ratings_title)
        ReaderDetail.Staff -> stringResource(R.string.game_book_staff_title)
        is ReaderDetail.Screens -> stringResource(R.string.game_book_about_screens)
        is ReaderDetail.Character -> detail.name
        is ReaderDetail.Work -> detail.title
        ReaderDetail.LocalPicker -> stringResource(R.string.game_book_local_pick_title)
        ReaderDetail.LocalContents -> stringResource(R.string.game_book_local_contents)
        ReaderDetail.LocalRemove -> ""
    }
    AppAlertDialog(
        onDismissRequest = { reader.closeDetail(detail) },
        title = {
            Text(title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
        },
        text = {
            if (detail is ReaderDetail.Screens && work != null) {
                ScreensPage(work.value.screenshots, detail.start) { WorkDetailFooter(reader, work) }
            } else Column(Modifier.fillMaxWidth().padding(bottom = 12.dp)) {
                when (detail) {
                    ReaderDetail.Ratings -> guide?.let { RatingsPage(it) }
                    ReaderDetail.Staff -> guide?.let { StaffPage(it) }
                    is ReaderDetail.Screens -> Unit
                    is ReaderDetail.Character -> CharacterPage(reader, detail)
                    is ReaderDetail.Work -> WorkPeekPage(reader, detail)
                    ReaderDetail.LocalPicker -> LocalGuidePickerPage(reader)
                    ReaderDetail.LocalContents -> LocalGuideContentsPage(reader)
                    ReaderDetail.LocalRemove -> Unit
                }
                if (needsGuide && work != null) {
                    WorkDetailFooter(reader, work)
                }
            }
        },
        confirmButton = {},
        showButtonRow = false,
        textScrollEnabled = detail !is ReaderDetail.Screens,
    )
}

// ============================================================================================
// 导入的 txt 攻略：选文件 / 章节目录 / 移除确认
// ============================================================================================

/**
 * 游戏目录里的 txt：像攻略的排前面；超过上限或空文件的灰着、不能点。点一个就导入，成功后翻回攻略栏（导入在读本的作用域里跑完）。
 */
@Composable
private fun LocalGuidePickerPage(reader: ShelfBookReader) {
    val context = LocalContext.current.applicationContext
    val limit = ByteFormats.formatBinarySize(LocalGuideStore.MAX_BYTES)
    val candidates by produceState<List<LocalGuideCandidate>?>(initialValue = null, reader.game.uri) {
        value = LocalGuideStore.findCandidates(context, reader.game)
    }
    ReaderNote(stringResource(R.string.game_book_local_pick_hint, limit))
    when (val list = candidates) {
        null -> ReaderWaiting(stringResource(R.string.game_book_local_pick_loading))
        else -> if (list.isEmpty()) {
            Text(
                stringResource(R.string.game_book_local_pick_empty),
                style = ReaderBody,
                color = SecondaryTextColor,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().padding(top = 18.dp, start = 8.dp, end = 8.dp),
            )
        } else {
            Spacer(Modifier.height(8.dp))
            val busy = reader.importingPath
            list.forEach { candidate ->
                val importable = !candidate.tooLarge && !candidate.empty
                val folder = candidate.relativePath.substringBeforeLast('/', "").takeIf { it.isNotEmpty() }
                val size = candidate.size.takeIf { it >= 0L }?.let(ByteFormats::formatBinarySize)
                val subtitle = when {
                    candidate.tooLarge -> stringResource(R.string.game_book_local_too_large, limit)
                    candidate.empty -> stringResource(R.string.game_book_local_empty_file)
                    else -> listOfNotNull(folder?.let { "$it/" }, size).joinToString(" · ")
                }
                ReaderEntryRow(
                    title = candidate.relativePath.substringAfterLast('/'),
                    subtitle = subtitle,
                    trailing = if (busy == candidate.relativePath) stringResource(R.string.game_book_local_importing) else null,
                    onClick = if (importable && busy == null) {
                        { reader.importLocalGuide(candidate) { reader.closeDetail(ReaderDetail.LocalPicker) } }
                    } else {
                        null
                    },
                    modifier = if (importable) Modifier else Modifier.alpha(LOCAL_DISABLED_ALPHA),
                )
            }
        }
    }
}

/** 章节目录：每章从第几页起、几页；正在读的那一章标出来。点一章翻到它的第一页并翻回攻略栏。 */
@Composable
private fun LocalGuideContentsPage(reader: ShelfBookReader) {
    val context = LocalContext.current.applicationContext
    val uri = reader.game.uri
    val slot by remember(uri) { LocalGuideStore.observe(context, uri) }.collectAsStateWithLifecycle(initialValue = null)
    val current = slot ?: return
    val guide = current.guide
    if (guide == null) {
        // 攻略被移除了：目录也合上
        LaunchedEffect(Unit) { reader.closeDetail(ReaderDetail.LocalContents) }
        return
    }
    val sections = guide.document.sections
    Text(
        stringResource(R.string.game_book_local_contents_title, sections.size, guide.document.pages.size),
        style = ReaderBody,
        color = SecondaryTextColor,
        modifier = Modifier.padding(bottom = 6.dp),
    )
    val opening = stringResource(R.string.game_book_local_opening)
    val reading = stringResource(R.string.game_book_local_reading)
    val leader = SecondaryTextColor.copy(alpha = 0.55f)
    // 像书前的目录：章号、章名、引导点、起始页码；正在读的那一章章号印成墨色
    sections.forEachIndexed { index, section ->
        val here = guide.page in section.firstPage until section.firstPage + section.pageCount
        val interaction = remember { MutableInteractionSource() }
        Row(
            Modifier
                .fillMaxWidth()
                .heightIn(min = 40.dp)
                .shelfBookMarker(interaction, ShelfBookMarker)
                .clickable(interactionSource = interaction, indication = null, role = Role.Button) {
                    LocalGuideStore.rememberPage(context, uri, section.firstPage)
                    reader.closeDetail(ReaderDetail.LocalContents)
                }
                .padding(vertical = 4.dp)
                .semantics(mergeDescendants = true) { if (here) stateDescription = reading },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                (index + 1).toString().padStart(2, '0'),
                style = ReaderBody,
                color = if (here) ReaderLink else SecondaryTextColor,
                modifier = Modifier.width(LOCAL_CONTENTS_NUMBER_WIDTH),
            )
            ShelfBookLeaderLine(
                title = section.title ?: opening,
                trailing = (section.firstPage + 1).toString(),
                leader = leader,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

/** 移除前确认：只删本机副本。按钮照书页约定先翻回再执行。 */
@Composable
private fun LocalGuideRemovePage(reader: ShelfBookReader) {
    AppAlertDialog(
        onDismissRequest = { reader.closeDetail(ReaderDetail.LocalRemove) },
        title = { Text(stringResource(R.string.game_book_local_remove_title), style = MaterialTheme.typography.titleMedium) },
        text = {
            Text(
                stringResource(R.string.game_book_local_remove_message),
                style = ReaderBody,
                color = SecondaryTextColor,
            )
        },
        confirmButton = {
            DialogTextButton(
                text = stringResource(R.string.game_book_local_remove),
                contentColor = MaterialTheme.colorScheme.error,
                onClick = {
                    reader.closeDetail(ReaderDetail.LocalRemove)
                    reader.removeLocalGuide()
                },
            )
        },
        dismissButton = {
            DialogTextButton(
                text = stringResource(R.string.common_cancel),
                onClick = { reader.closeDetail(ReaderDetail.LocalRemove) },
            )
        },
    )
}

// ============================================================================================
// 评分与人气
// ============================================================================================

/** 全部评分来源（按 Bangumi / VNDB / 批评空间… 的顺序）：分数、人数、排名、标准差与投票分布；下面是人气。 */
@Composable
private fun RatingsPage(guide: WorkGuide) {
    val ratings = remember(guide) { orderedRatings(guide.ratings) }
    ratings.forEachIndexed { index, rating ->
        if (index > 0) PageHairline()
        RatingBlock(rating)
    }
    val locale = LocalConfiguration.current.locales[0] ?: Locale.ROOT
    val rows = guide.popularity.mapNotNull { p -> popularityLabel(p)?.let { it to p.value } }
    if (rows.isNotEmpty()) {
        ReaderSectionLabel(stringResource(R.string.game_book_popularity))
        val format = remember(locale) { NumberFormat.getIntegerInstance(locale) }
        val leader = SecondaryTextColor.copy(alpha = 0.55f)
        rows.forEach { (label, value) ->
            ShelfBookLeaderLine(
                title = label,
                trailing = format.format(value),
                leader = leader,
                modifier = Modifier.fillMaxWidth().heightIn(min = 30.dp).padding(vertical = 3.dp),
            )
        }
    }
}

/** 评分页的来源顺序：常用的三家在前，其余按接口原序。 */
internal fun orderedRatings(ratings: List<GuideRating>): List<GuideRating> {
    val order = listOf("bangumi", "vndb", "erogamescape", "nextmoe", "dlsite", "howlongtobeat")
    return ratings.distinctBy { it.source }
        .sortedBy { order.indexOf(it.source).let { i -> if (i < 0) order.size else i } }
}

@Composable
private fun RatingBlock(rating: GuideRating) {
    val parts = buildList {
        add(stringResource(R.string.game_book_votes, rating.votes))
        rating.rank?.let { add(stringResource(R.string.game_book_rank, it)) }
        rating.stdev?.let { add(stringResource(R.string.game_book_ratings_stdev, formatScore(it))) }
    }
    Column(Modifier.fillMaxWidth().padding(vertical = 8.dp).semantics(mergeDescendants = true) { }) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom) {
            Text(ratingSourceLabel(rating.source), style = ReaderStrong, color = SecondaryTextColor, modifier = Modifier.weight(1f))
            Text(formatScore(rating.score), style = ReaderValue, color = TextColor)
        }
        Text(parts.joinToString(" · "), style = ReaderBody, color = SecondaryTextColor)
        if (rating.distribution.size >= 2) RatingHistogram(rating, Modifier.padding(top = 8.dp))
    }
}

/**
 * 投票分布：一档一根柱，高度按票数（最高的那档顶满），分数所在的那一档用朱砂色，其余用古铜墨。
 * 档不多时每根柱下面印分数，多了只印两头。静态的，不做动画。
 */
@Composable
private fun RatingHistogram(rating: GuideRating, modifier: Modifier = Modifier) {
    val buckets = remember(rating) { filledDistribution(rating) }
    val max = buckets.maxOf { it.count }.coerceAtLeast(1)
    val hit = remember(buckets, rating.score) { buckets.indices.minByOrNull { abs(buckets[it].score - rating.score) } ?: -1 }
    val ink = CurrentBookPaperPalette.dangerInk
    val bar = ReaderLink.copy(alpha = 0.42f)
    Column(modifier.fillMaxWidth()) {
        Canvas(Modifier.fillMaxWidth().height(RATING_CHART_HEIGHT)) {
            val count = buckets.size
            val gap = minOf(3.dp.toPx(), ((size.width - count) / (count - 1).coerceAtLeast(1)).coerceAtLeast(0f))
            val width = (size.width - gap * (count - 1)) / count
            val minBar = 1.5.dp.toPx()
            val radius = CornerRadius(1.5.dp.toPx())
            buckets.forEachIndexed { i, bucket ->
                if (bucket.count <= 0) return@forEachIndexed
                val h = (bucket.count.toFloat() / max * size.height).coerceAtLeast(minBar)
                drawRoundRect(
                    color = if (i == hit) ink else bar,
                    topLeft = Offset(i * (width + gap), size.height - h),
                    size = Size(width, h),
                    cornerRadius = radius,
                )
            }
        }
        if (buckets.size <= RATING_LABELLED_BUCKETS) {
            Row(Modifier.fillMaxWidth().padding(top = 2.dp), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                buckets.forEach { bucket ->
                    Text(
                        formatBucket(bucket.score),
                        style = ReaderBody,
                        color = SecondaryTextColor.copy(alpha = 0.8f),
                        textAlign = TextAlign.Center,
                        maxLines = 1,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        } else {
            Row(Modifier.fillMaxWidth().padding(top = 2.dp)) {
                Text(formatBucket(buckets.first().score), style = ReaderBody, color = SecondaryTextColor.copy(alpha = 0.8f))
                Spacer(Modifier.weight(1f))
                Text(formatBucket(buckets.last().score), style = ReaderBody, color = SecondaryTextColor.copy(alpha = 0.8f))
            }
        }
    }
}

/**
 * 接口的分布是稀疏的（没人投的分没有档）：十分制补齐 1–10，百分制按各档的公约数（至少 5）补齐 0–100，
 * 柱子的位置与宽度就和分数对得上；对不齐（有小数、档距太碎）时原样返回。
 */
internal fun filledDistribution(rating: GuideRating): List<GuideBucket> {
    val buckets = rating.distribution
    if (buckets.isEmpty() || buckets.any { it.score != kotlin.math.floor(it.score) }) return buckets
    val scores = buckets.map { it.score.toInt() }
    val top = maxOf(scores.max(), kotlin.math.ceil(rating.score).toInt())
    val start: Int
    val end: Int
    val step: Int
    if (top <= 10) {
        start = 1
        end = 10
        step = 1
    } else {
        start = 0
        end = 100
        step = scores.fold(100) { acc, v -> gcd(acc, v) }.coerceAtLeast(5)
    }
    if (scores.any { it < start || it > end || (it - start) % step != 0 }) return buckets
    val byScore = buckets.associateBy { it.score.toInt() }
    return (start..end step step).map { s -> byScore[s] ?: GuideBucket(s.toDouble(), 0) }
}

private tailrec fun gcd(a: Int, b: Int): Int = if (b == 0) kotlin.math.abs(a) else gcd(b, a % b)

/** 分布档的分数：整数不带小数点。 */
internal fun formatBucket(score: Double): String =
    if (score == kotlin.math.floor(score)) score.toLong().toString() else String.format(Locale.ROOT, "%.1f", score)

@Composable
private fun popularityLabel(p: GuidePopularity): String? {
    val metric = popularityLabelResource(p.metric) ?: return null
    return ratingSourceLabel(p.source) + " · " + stringResource(metric)
}

internal fun popularityLabelResource(metric: String): Int? = when (metric) {
    "bgm_wish" -> R.string.game_book_pop_wish
    "bgm_collect" -> R.string.game_book_pop_collect
    "bgm_doing" -> R.string.game_book_pop_doing
    "bgm_on_hold" -> R.string.game_book_pop_on_hold
    "bgm_dropped" -> R.string.game_book_pop_dropped
    "favorites" -> R.string.game_book_pop_favorites
    else -> null
}

// ============================================================================================
// 制作人员
// ============================================================================================

/** 全部制作人员：一个职务一节，名字去掉括注别名后连成一段；声优放在最后。 */
@Composable
private fun StaffPage(guide: WorkGuide) {
    val separator = stringResource(R.string.game_book_list_separator)
    val groups = remember(guide) { orderedCredits(guide.credits) }
    groups.forEach { credit ->
        ReaderSectionLabel(creditRoleLabel(credit))
        Text(
            creditNames(credit.names, credit.names.size, separator),
            style = ReaderBody.copy(lineHeight = 1.6.em),
            color = TextColor,
        )
    }
}

internal fun orderedCredits(credits: List<GuideCredit>): List<GuideCredit> {
    val order = listOf(
        "director", "producer", "scenario", "illustration", "character-design", "music", "composer",
        "theme-song-performance", "program", "translator",
    )
    val last = listOf("other-staff", "voice-actor")
    return credits.sortedBy { credit ->
        when (credit.roleKey) {
            in order -> order.indexOf(credit.roleKey)
            in last -> order.size + 100 + last.indexOf(credit.roleKey)
            else -> order.size
        }
    }
}

@Composable
private fun creditRoleLabel(credit: GuideCredit): String = when (credit.roleKey) {
    "director" -> stringResource(R.string.game_book_fact_director)
    "scenario" -> stringResource(R.string.game_book_fact_scenario)
    "illustration" -> stringResource(R.string.game_book_fact_art)
    "music" -> stringResource(R.string.game_book_fact_music)
    "character-design" -> stringResource(R.string.game_book_role_character_design)
    "composer" -> stringResource(R.string.game_book_role_composer)
    "voice-actor" -> stringResource(R.string.game_book_role_voice)
    "program" -> stringResource(R.string.game_book_role_program)
    "producer" -> stringResource(R.string.game_book_role_producer)
    "theme-song-performance" -> stringResource(R.string.game_book_role_theme_song)
    "translator" -> stringResource(R.string.game_book_role_translator)
    "other-staff" -> stringResource(R.string.game_book_role_other)
    else -> credit.roleName
}

// ============================================================================================
// 截图
// ============================================================================================

/** 截图大图可进入全屏查看。翻张仍走上 / 下一张按钮和缩略图。 */
@Composable
private fun ScreensPage(images: List<GuideImage>, start: Int, footer: @Composable () -> Unit) {
    var index by rememberSaveable { mutableIntStateOf(start) }
    var selectedUrl by rememberSaveable { mutableStateOf(images.getOrNull(start)?.url) }
    if (images.isEmpty()) {
        Column(Modifier.fillMaxWidth().padding(bottom = 12.dp)) { footer() }
        return
    }
    val current = retainedScreenshotIndex(images, selectedUrl, index)
    val currentImage = images[current]
    SideEffect {
        index = current
        selectedUrl = currentImage.url
    }
    val viewer = LocalShelfScreenshotViewer.current
    val leaf = LocalShelfBookBackTarget.current
    val viewDescription = stringResource(R.string.game_book_share_viewer_open)
    fun select(next: Int) {
        index = next
        selectedUrl = images[next].url
    }
    fun go(to: Int) {
        val next = to.coerceIn(0, images.lastIndex)
        if (next == current) return
        MotionHaptics.perform(MotionHaptics.Kind.Tick)
        select(next)
    }
    val rows = remember(images) { images.chunked(SCREEN_THUMBS_PER_ROW) }
    LazyColumn(
        modifier = Modifier.fillMaxWidth(),
        contentPadding = PaddingValues(bottom = 12.dp),
    ) {
        item {
            BlurCrossfade(currentImage, Modifier.fillMaxWidth()) { image ->
                val aspect = screenAspect(image)
                val bitmap = rememberGuideImage(image.url, aspect, CoverDecodeTier.FLOW_LARGE)
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(aspect)
                        .then(
                            if (image == currentImage && viewer != null && leaf != null) {
                                Modifier.pressSquish()
                                    .clickable(interactionSource = null, indication = null, role = Role.Button) {
                                        viewer.open(leaf, ShelfScreenshotSession(images, current, bitmap.value, ::select))
                                    }
                                    .semantics { contentDescription = viewDescription }
                            } else Modifier,
                        ),
                ) {
                    ReaderPicture(bitmap = bitmap, modifier = Modifier.matchParentSize())
                }
            }
        }
        item {
            Row(Modifier.fillMaxWidth().padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                ReaderLink(
                    stringResource(R.string.game_book_screens_prev),
                    onClick = { go(current - 1) },
                    enabled = current > 0,
                    chevron = false,
                    backChevron = true,
                )
                Spacer(Modifier.weight(1f))
                Text(
                    stringResource(R.string.game_book_share_viewer_page, current + 1, images.size),
                    style = ReaderStrong,
                    color = SecondaryTextColor,
                )
                Spacer(Modifier.weight(1f))
                ReaderLink(stringResource(R.string.game_book_screens_next), onClick = { go(current + 1) }, enabled = current < images.lastIndex)
            }
        }
        items(rows.size) { row ->
            val chunk = rows[row]
            Row(Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                chunk.forEachIndexed { col, image ->
                    val i = row * SCREEN_THUMBS_PER_ROW + col
                    val selected = i == current
                    val imageNumber = stringResource(R.string.game_book_share_viewer_page, i + 1, images.size)
                    val shape = remember { RoundedCornerShape(4.dp) }
                    Box(
                        Modifier
                            .weight(1f)
                            .aspectRatio(16f / 9f)
                            .pressSquish(enabled = !selected)
                            .selectable(
                                selected = selected,
                                interactionSource = null,
                                indication = null,
                                role = Role.Tab,
                                onClick = { go(i) },
                            )
                            .semantics { contentDescription = imageNumber }
                            .then(if (selected) Modifier.border(1.5.dp, CurrentBookPaperPalette.dangerInk.copy(alpha = 0.85f), shape) else Modifier)
                            .padding(if (selected) 2.dp else 0.dp),
                    ) {
                        ReaderPicture(url = image.url, aspect = 16f / 9f, modifier = Modifier.fillMaxWidth().aspectRatio(16f / 9f))
                    }
                }
                repeat(SCREEN_THUMBS_PER_ROW - chunk.size) { Spacer(Modifier.weight(1f)) }
            }
        }
        item { footer() }
    }
}

internal fun retainedScreenshotIndex(images: List<GuideImage>, selectedUrl: String?, previousIndex: Int): Int {
    if (images.getOrNull(previousIndex)?.url == selectedUrl && selectedUrl != null) return previousIndex
    val matching = images.indexOfFirst { it.url == selectedUrl }
    return if (matching >= 0) matching else previousIndex.coerceIn(0, images.lastIndex.coerceAtLeast(0))
}

internal fun screenAspect(image: GuideImage): Float =
    (if (image.width > 0 && image.height > 0) image.width.toFloat() / image.height else 16f / 9f).coerceIn(1f, 2.4f)

// ============================================================================================
// 角色
// ============================================================================================

/** 角色与关联作品共用的页内加载、重试和刷新。 */
@Composable
private fun <T : Any> CatalogDetail(
    reader: ShelfBookReader,
    id: String,
    cached: () -> T?,
    fetchedAt: (T) -> Long,
    fetch: () -> GuideResult<T>,
    isPartial: (T) -> Boolean = { false },
    content: @Composable (T) -> Unit,
) {
    val scope = rememberCoroutineScope()
    var state by remember(id) { mutableStateOf<ReaderLoad<T>>(ReaderLoad.Loading) }

    suspend fun load(previous: T?) {
        val result = withContext(Dispatchers.IO) { loadGuideEntry(previous != null, cached, fetch) }
        state = when (result) {
            is GuideResult.Success -> {
                if (previous != null && isPartial(result.value)) reader.showRefreshFailure()
                ReaderLoad.Ready(if (previous != null && !isPartial(previous) && isPartial(result.value)) previous else result.value)
            }
            is GuideResult.Failure -> if (previous == null) {
                ReaderLoad.Failed(result.error)
            } else {
                reader.showRefreshFailure()
                ReaderLoad.Ready(previous)
            }
        }
    }

    LaunchedEffect(id) { load(previous = null) }
    when (val current = state) {
        ReaderLoad.Idle, ReaderLoad.Loading -> ReaderWaiting(stringResource(R.string.game_book_reader_loading))
        is ReaderLoad.Failed -> ReaderFailure(current.error, enabled = true, onRetry = {
            if (state is ReaderLoad.Failed) {
                state = ReaderLoad.Loading
                scope.launch { load(previous = null) }
            }
        })
        is ReaderLoad.Ready -> {
            content(current.value)
            ReaderSourceFooter(
                sources = emptyList(),
                fetchedAt = fetchedAt(current.value),
                refreshing = current.refreshing,
                enabled = true,
                onRefresh = {
                    val ready = state as? ReaderLoad.Ready
                    if (ready != null && !ready.refreshing) {
                        state = ready.copy(refreshing = true)
                        scope.launch { load(previous = ready.value) }
                    }
                },
            )
        }
    }
}

@Composable
private fun CharacterPage(reader: ShelfBookReader, detail: ReaderDetail.Character) {
    val context = LocalContext.current.applicationContext
    CatalogDetail(
        reader = reader,
        id = detail.id,
        cached = { WorkGuideService.cachedCharacter(context, detail.id) },
        fetchedAt = { it.fetchedAt },
        fetch = { WorkGuideService.fetchCharacter(context, detail.id) },
        isPartial = { it.appearanceError != null },
    ) { CharacterContent(it, reader) }
}

/**
 * 角色页：立绘 + 名字（译名 / 原名 / 罗马字 / 别名）+ 声优 → 资料（性别、生日、身高、血型）→ 特征（按分类一行）
 * → 简介 → 出场作品（点开看那部作品）→ 外部页面。
 */
@Composable
private fun CharacterContent(character: CharacterGuide, reader: ShelfBookReader) {
    val langs = readerLanguages()
    val separator = stringResource(R.string.game_book_list_separator)
    val primary = characterDisplayName(character.name, langs)
    val original = character.name.original.value.takeIf { it != primary }
    val latin = character.name.translations["ja"]?.value
        ?.takeIf { value -> value.all { it.code < 0x250 } && value != primary }
    val currentWork = reader.currentWorkId
    val voices = remember(character, currentWork) {
        (character.appearances.firstOrNull { it.workId == currentWork } ?: character.appearances.firstOrNull { it.voices.isNotEmpty() })
            ?.voices.orEmpty()
    }
    val imageAspect = character.image?.takeIf { it.width > 0 && it.height > 0 }
        ?.let { it.width.toFloat() / it.height }?.coerceIn(0.55f, 1.3f) ?: CHARACTER_PORTRAIT_ASPECT
    Row(Modifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.Top) {
        ReaderPicture(
            url = character.image?.url,
            aspect = imageAspect,
            placeholder = primary.take(1),
            modifier = Modifier.width(CHARACTER_PORTRAIT_WIDTH).aspectRatio(imageAspect),
        )
        // 名字已经印在这一页的标题上，这里只印原名 / 罗马字 / 声优 / 别名
        Column(Modifier.weight(1f).padding(start = 12.dp)) {
            original?.let { Text(it, style = ReaderStrong, color = TextColor) }
            latin?.let { Text(it, style = ReaderBody, color = SecondaryTextColor) }
            if (voices.isNotEmpty()) {
                Text(
                    stringResource(R.string.game_book_about_cv, creditNames(voices, 3, separator)),
                    style = ReaderBody,
                    color = SecondaryTextColor,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
            val aliases = character.aliases.map { it.value }.filter { it != primary && it != original && it != latin }
            if (aliases.isNotEmpty()) {
                Text(
                    stringResource(R.string.game_book_char_aliases, aliases.take(4).joinToString(separator)),
                    style = ReaderBody,
                    color = SecondaryTextColor,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
        }
    }
    CharacterProfile(character)
    if (character.traits.isNotEmpty()) {
        ReaderSectionLabel(stringResource(R.string.game_book_char_traits))
        val groups = remember(character, langs) {
            character.traits.groupBy { it.group.original.value }.entries.take(CHARACTER_TRAIT_GROUPS)
                .map { (_, traits) ->
                    traits.first().group.pick(langs).value to traits.map { it.name.pick(langs).value }.distinct()
                }
        }
        groups.forEach { (group, names) ->
            Row(Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
                Text(group, style = ReaderStrong, color = SecondaryTextColor, modifier = Modifier.width(CHARACTER_TRAIT_LABEL_WIDTH))
                Text(names.take(CHARACTER_TRAITS_PER_GROUP).joinToString(separator), style = ReaderBody, color = TextColor, modifier = Modifier.weight(1f))
            }
        }
    }
    character.intro(langs)?.let { ReaderIntro(it) }
    if (character.appearances.isNotEmpty()) {
        ReaderSectionLabel(stringResource(R.string.game_book_char_appearances))
        character.appearances.take(CHARACTER_APPEARANCES).forEach { appearance ->
            val title = appearance.title.pick(langs, allowMachine = false).value
            val role = when (appearance.role) {
                "main" -> stringResource(R.string.game_book_char_role_main)
                "secondary" -> stringResource(R.string.game_book_char_role_side)
                else -> stringResource(R.string.game_book_char_role_appears)
            }
            val sub = listOfNotNull(mediumLabel(appearance.medium), role, appearance.releaseDate?.take(4)).joinToString(" · ")
            val here = appearance.workId == currentWork
            ReaderEntryRow(
                title = title,
                subtitle = sub,
                trailing = if (here) stringResource(R.string.game_book_char_this_work) else null,
                onClick = if (here || !browsableMedium(appearance.medium)) {
                    null
                } else {
                    { reader.openDetail(ReaderDetail.Work(appearance.workId, title)) }
                },
            )
        }
    }
}

@Composable
private fun CharacterProfile(character: CharacterGuide) {
    val locale = LocalConfiguration.current.locales[0] ?: Locale.ROOT
    val birthdayPattern = stringResource(R.string.game_book_char_birthday_pattern)
    val birthday = remember(character.birthday, locale, birthdayPattern) {
        character.birthday?.let { formatBirthday(it, locale, birthdayPattern) }
    }
    val rows = buildList {
        when (character.gender) {
            "female" -> R.string.game_book_char_female
            "male" -> R.string.game_book_char_male
            "other" -> R.string.game_book_char_other
            else -> null
        }?.let { add(stringResource(R.string.game_book_char_gender) to stringResource(it)) }
        birthday?.let { add(stringResource(R.string.game_book_char_birthday) to it) }
        character.heightCm?.let { add(stringResource(R.string.game_book_char_height) to stringResource(R.string.game_book_char_height_value, it)) }
        character.bloodType?.let {
            add(stringResource(R.string.game_book_char_blood) to stringResource(R.string.game_book_char_blood_value, it.uppercase(Locale.ROOT)))
        }
    }
    if (rows.isEmpty()) return
    ReaderSectionLabel(stringResource(R.string.game_book_char_profile))
    val leader = SecondaryTextColor.copy(alpha = 0.55f)
    rows.forEach { (label, value) ->
        ShelfBookLeaderLine(
            title = label,
            trailing = value,
            leader = leader,
            modifier = Modifier.fillMaxWidth().heightIn(min = 30.dp).padding(vertical = 3.dp),
        )
    }
}

/** 生日 `MM-DD`：按界面语言的月日格式印（[pattern] 来自 `game_book_char_birthday_pattern`，如「1月6日」「Jan 6」）。 */
internal fun formatBirthday(value: String, locale: Locale, pattern: String): String? {
    val day = runCatching { MonthDay.parse("--$value") }.getOrNull() ?: return null
    return runCatching { DateTimeFormatter.ofPattern(pattern, locale).format(day) }.getOrNull()
}

// ============================================================================================
// 关联作品速览
// ============================================================================================

@Composable
private fun WorkPeekPage(reader: ShelfBookReader, detail: ReaderDetail.Work) {
    if (detail.id == reader.currentWorkId) {
        LaunchedEffect(reader) { reader.ensureWork() }
        when (val work = reader.work) {
            ReaderLoad.Idle, ReaderLoad.Loading -> ReaderWaiting(stringResource(R.string.game_book_reader_loading))
            is ReaderLoad.Failed -> ReaderFailure(work.error, onRetry = reader::retryWork, enabled = true)
            is ReaderLoad.Ready -> {
                WorkPeekContent(work.value)
                WorkDetailFooter(reader, work)
            }
        }
        return
    }
    val context = LocalContext.current.applicationContext
    CatalogDetail(
        reader = reader,
        id = detail.id,
        cached = { WorkGuideService.cachedWork(context, detail.id) },
        fetchedAt = { it.fetchedAt },
        fetch = { WorkGuideService.fetchWork(context, detail.id) },
        content = { WorkPeekContent(it) },
    )
}

@Composable
private fun WorkDetailFooter(reader: ShelfBookReader, work: ReaderLoad.Ready<WorkGuide>) {
    ReaderSourceFooter(
        sources = emptyList(),
        fetchedAt = work.value.fetchedAt,
        refreshing = work.refreshing,
        enabled = true,
        onRefresh = reader::refreshWork,
    )
}

/** 关联作品速览：封面 + 书名 / 原名 → 评分 → 作品资料 → 简介 → 标签 → 外部页面。 */
@Composable
private fun WorkPeekContent(guide: WorkGuide) {
    val langs = readerLanguages()
    val separator = stringResource(R.string.game_book_list_separator)
    val title = guide.title.pick(langs, allowMachine = false).value
    val original = guide.title.original.value.takeIf { it != title }
    val coverAspect = guide.cover?.takeIf { it.width > 0 && it.height > 0 }
        ?.let { it.width.toFloat() / it.height }?.coerceIn(0.5f, 1.6f) ?: 0.75f
    Row(Modifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.Top) {
        ReaderPicture(
            url = guide.cover?.url,
            aspect = coverAspect,
            placeholder = title.take(1),
            modifier = Modifier.width(WORK_PEEK_COVER_WIDTH).aspectRatio(coverAspect),
        )
        // 书名已经是这一页的标题：这里印原名，再印一行「年份 · 品牌」
        Column(Modifier.weight(1f).padding(start = 12.dp)) {
            original?.let { Text(it, style = ReaderStrong, color = TextColor) }
            val brand = guide.companies.firstOrNull { it.role in setOf("developer", "brand", "circle") }?.name
            val line = listOfNotNull(guide.releaseDate?.take(4), brand).joinToString(" · ")
            if (line.isNotEmpty()) {
                Text(line, style = ReaderBody, color = SecondaryTextColor, modifier = Modifier.padding(top = 2.dp))
            }
        }
    }
    val ratings = remember(guide) { featuredRatings(guide.ratings) }
    if (ratings.isNotEmpty()) ReaderRatingStrip(ratings, Modifier.padding(top = 12.dp))
    ReaderFacts(guide, separator)
    guide.intro(langs)?.let { ReaderIntro(it) }
    if (guide.tags.isNotEmpty()) ReaderTags(guide.tags, enabled = true)
}

// ============================================================================================
// 共用小件
// ============================================================================================

/** 一行可点开的条目：标题 / 副标题，行尾是说明或 ›，按下荧光笔划过（[onClick] 为 null 时只是一行字）。 */
@Composable
internal fun ReaderEntryRow(
    title: String,
    subtitle: String?,
    trailing: String?,
    onClick: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val interaction = remember { MutableInteractionSource() }
    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = 44.dp)
            .then(
                if (onClick != null) {
                    Modifier
                        .shelfBookMarker(interaction, ShelfBookMarker)
                        .clickable(interactionSource = interaction, indication = null, role = Role.Button, onClick = onClick)
                } else {
                    Modifier
                },
            )
            .padding(vertical = 5.dp)
            .semantics(mergeDescendants = true) { },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = ReaderStrong, color = TextColor, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (!subtitle.isNullOrEmpty()) {
                Text(subtitle, style = ReaderBody, color = SecondaryTextColor, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        when {
            trailing != null -> Text(trailing, style = ReaderBody, color = SecondaryTextColor, modifier = Modifier.padding(start = 8.dp))
            onClick != null -> ShelfBookChevron(color = SecondaryTextColor, modifier = Modifier.padding(start = 8.dp))
        }
    }
}

/** 目录里能查到作品详情的媒介：galgame（接口没给媒介时也按 galgame 试）。动画、漫画等查不到，不给点。 */
internal fun browsableMedium(medium: String): Boolean = medium.isEmpty() || medium == "galgame"

/** 非 galgame 的作品标一下媒介（动画 / 漫画 / 小说…）；galgame 不标。 */
@Composable
internal fun mediumLabel(medium: String): String? = when (medium) {
    "anime" -> stringResource(R.string.game_book_medium_anime)
    "manga" -> stringResource(R.string.game_book_medium_manga)
    "novel" -> stringResource(R.string.game_book_medium_novel)
    "doujin_game" -> stringResource(R.string.game_book_medium_doujin)
    "music" -> stringResource(R.string.game_book_fact_music)
    "asmr" -> "ASMR"
    else -> null
}

@Composable
private fun PageHairline() {
    Box(Modifier.fillMaxWidth().height(0.6.dp).padding(horizontal = 2.dp)) {
        Canvas(Modifier.fillMaxWidth().height(0.6.dp)) {
            drawRect(TextColor.copy(alpha = 0.10f))
        }
    }
}

private const val LOCAL_DISABLED_ALPHA = 0.45f
private val LOCAL_CONTENTS_NUMBER_WIDTH = 34.dp
private const val SCREEN_THUMBS_PER_ROW = 4
private const val RATING_LABELLED_BUCKETS = 11
private const val CHARACTER_PORTRAIT_ASPECT = 0.82f
private const val CHARACTER_TRAIT_GROUPS = 10
private const val CHARACTER_TRAITS_PER_GROUP = 8
private const val CHARACTER_APPEARANCES = 20
private val RATING_CHART_HEIGHT = 56.dp
private val CHARACTER_PORTRAIT_WIDTH = 96.dp
private val CHARACTER_TRAIT_LABEL_WIDTH = 72.dp
private val WORK_PEEK_COVER_WIDTH = 84.dp
