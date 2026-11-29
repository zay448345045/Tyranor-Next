package com.tyranor.next.theme

/**
 * 书笺分享图的纸色：导出成图片的固定画稿，不随外观主题与主题色变化（ARGB Int，直接给 android.graphics）。
 * 「封面色」「封面铺底」的纸按封面取色，这里给的是没有封面时的回落。
 *
 * - [paper] / [paperShade]：纸色与纸边压暗（暗角、渐变的另一端）；
 * - [ink] / [inkSoft]：正文墨色、次要墨色（标签、日期、页码）；
 * - [rule]：横线 / 格线；[fiber]：纸纹；[grain]：纸纹浓淡；[dark]：深色纸（点缀色与印泥换亮一档）。
 */
internal class NotesCardTone(
    val paper: Int,
    val paperShade: Int,
    val ink: Int,
    val inkSoft: Int,
    val rule: Int,
    val fiber: Int,
    val grain: Float,
    val dark: Boolean,
)

internal object NotesCardTones {
    /** 象牙宣纸。 */
    val Ivory = NotesCardTone(
        paper = 0xFFF6F0E4.toInt(), paperShade = 0xFFE3D5BC.toInt(), ink = 0xFF2C2622.toInt(), inkSoft = 0xFF84776A.toInt(),
        rule = 0xFFDCCEB6.toInt(), fiber = 0xFF7A6A55.toInt(), grain = 1f, dark = false,
    )

    /** 雪白（几乎无纹）。 */
    val Snow = NotesCardTone(
        paper = 0xFFFBFBF9.toInt(), paperShade = 0xFFE9E9E5.toInt(), ink = 0xFF22252B.toInt(), inkSoft = 0xFF858991.toInt(),
        rule = 0xFFE2E3E6.toInt(), fiber = 0xFF8C8F96.toInt(), grain = 0.35f, dark = false,
    )

    /** 樱粉信纸。 */
    val Sakura = NotesCardTone(
        paper = 0xFFFBF1F0.toInt(), paperShade = 0xFFEFD6D8.toInt(), ink = 0xFF3A2A2E.toInt(), inkSoft = 0xFF9A8189.toInt(),
        rule = 0xFFEED3D8.toInt(), fiber = 0xFFB08A93.toInt(), grain = 0.7f, dark = false,
    )

    /** 墨色纸。 */
    val Ink = NotesCardTone(
        paper = 0xFF1F1D23.toInt(), paperShade = 0xFF0E0D11.toInt(), ink = 0xFFEDE5D6.toInt(), inkSoft = 0xFFA0957F.toInt(),
        rule = 0xFF3B3741.toInt(), fiber = 0xFFFFFFFF.toInt(), grain = 0.5f, dark = true,
    )

    /** 封面铺底：模糊封面上压的那层暗色（没有封面时就是这张纸）。 */
    val Backdrop = NotesCardTone(
        paper = 0xFF17161B.toInt(), paperShade = 0xFF09090B.toInt(), ink = 0xFFF4EFE8.toInt(), inkSoft = 0xFFC0B7AB.toInt(),
        rule = 0x40FFFFFF, fiber = 0xFFFFFFFF.toInt(), grain = 0.4f, dark = true,
    )
}

/** 点缀色（浅色纸用深一档、深色纸用亮一档）、印泥与几样小件的固定色。 */
internal object NotesCardInks {
    const val VermilionLight = 0xFFC4553C.toInt()
    const val VermilionDark = 0xFFE07A5F.toInt()
    const val GoldLight = 0xFFA9823B.toInt()
    const val GoldDark = 0xFFCDAD6C.toInt()
    const val IndigoLight = 0xFF3E5A8C.toInt()
    const val IndigoDark = 0xFF9DB3DE.toInt()
    const val RoseLight = 0xFFC25E7A.toInt()
    const val RoseDark = 0xFFEBA1B5.toInt()

    /** 印泥（白文印的印面）与印文留白。 */
    const val Seal = 0xFFB4392A.toInt()
    const val SealOnDark = 0xFFB4442F.toInt()
    const val SealInk = 0xFFFFF5EC.toInt()

    /** 照片白边与和纸胶带。 */
    const val PhotoFrame = 0xFFFFFDF8.toInt()
    const val Tape = 0x8CE3C9A0.toInt()
}
