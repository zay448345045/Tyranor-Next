package com.tyranor.next.ui.common

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri

/**
 * 把几张图片交给系统分享面板（发给聊天软件、存进别的应用…）。这是离开应用、交给别的应用处理，
 * 不是应用里的页面；书打开期间也只允许经这里分享导出的图片，不拉起应用自己的 Activity。
 * 没有能接收图片的应用时返回 false。
 */
internal fun shareImages(context: Context, uris: List<Uri>, title: String): Boolean {
    if (uris.isEmpty()) return false
    val send = if (uris.size == 1) {
        Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, uris.first())
    } else {
        Intent(Intent.ACTION_SEND_MULTIPLE).putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(uris))
    }
    send.type = "image/png"
    // 授权要挂在 ClipData 上，经过选择器转交给目标应用时才带得过去
    send.clipData = ClipData.newRawUri(null, uris.first()).apply { uris.drop(1).forEach { addItem(ClipData.Item(it)) } }
    send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    val chooser = Intent.createChooser(send, title)
    if (context !is android.app.Activity) chooser.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    return try {
        context.startActivity(chooser)
        true
    } catch (_: ActivityNotFoundException) {
        false
    }
}
