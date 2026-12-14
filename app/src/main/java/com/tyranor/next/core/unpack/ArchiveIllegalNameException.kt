package com.tyranor.next.core.unpack

import java.io.IOException

/**
 * 暂存时遇到无法安全落盘的名字（含控制字符），[IOException] 子类型。
 *
 * 与普通 IO 失败区分：这不是读写错误，而是来源文件/目录的名字本身不可用。
 * 调用方应映射为「文件名含控制字符」这类专门提示，让用户能自己去改来源名，
 * 而不是收到一句通用的「读写失败」。
 *
 * [name] 是原始名字（可能含控制字符，展示前由调用方决定如何转义）。
 */
class ArchiveIllegalNameException(val name: String) :
    IOException("Illegal name in staging: control character in \"$name\"")
