package com.tyranor.next.ui.game

/**
 * Room 搜索命中集返回时，判断「换成 Room 的结果」到底有没有改变正在显示的列表。
 *
 * 搜索框在等 Room 的那几帧先显示内存标题匹配的结果；命中集回来后再整表换成 Room 的过滤结果。
 * 绝大多数情况下两者是**同一批游戏、同一个次序、同一个 [ScanGame] 实例**（都从同一份
 * `sortedGames` 里筛出来），此时换成新 list 只会让下游 `remember(searchedGames, …)` 的键变化，
 * 整表重新筛选、卡片全部重组——正好落在最后一次按键的那一帧上。
 *
 * 两条判据都成立时返回 [memory]（沿用原 list 实例，下游一切不变），否则返回 `null` 表示必须换成新结果：
 *
 * - **元素按引用相等**：两侧都从同一份 `sortedGames` 里筛，同一款游戏就是同一个实例。
 *   只比 uri 不够——封面、标题、游玩状态逐条更新时实例会换，此时保留旧 list 会吞掉这次更新；
 * - **次序相同**：Room 命中集是集合语义，次序由 `sortedGames.filter` 决定，两侧同源即同序；
 *   一旦用户改了排序键，`sortedGames` 变了，这条比较自然失效。
 */
internal fun <T> reuseEquivalentSearchResult(memory: List<T>, room: List<T>): List<T>? =
    if (memory.size == room.size && memory.indices.all { index -> memory[index] === room[index] }) {
        memory
    } else {
        null
    }
