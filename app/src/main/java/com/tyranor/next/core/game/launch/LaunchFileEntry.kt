package com.tyranor.next.core.game.launch

/**
 * 游戏目录内的一个文件：名称 + 体积，「启动文件」候选与自动挑选共用。
 *
 * 真实路径 File 直读与 SAF 枚举都转成它，过滤、排序与回显只认这一种输入；SAF provider 不报体积时为 0。
 */
data class LaunchFileEntry(val name: String, val size: Long)
