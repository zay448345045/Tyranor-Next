/* 三態判定の意味論チェック：GBK は YES、日本語は NO/未決、曖昧例は既知の限界 */
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <stdint.h>
#include "utfsjis.h"

static int fails;

static void show(const char *label, const char *bytes, int expect) {
    CjkVerdict v = cjk_gbk_verdict((const uint8_t *)bytes);
    const char *name = v == CJK_VERDICT_YES ? "YES" : v == CJK_VERDICT_NO ? "NO" : "INCONCLUSIVE";
    const char *exp = expect == CJK_VERDICT_YES ? "YES" : expect == CJK_VERDICT_NO ? "NO" : "INCONCLUSIVE";
    int ok = (v == expect);
    if (!ok) fails++;
    printf("%-34s verdict=%-13s expect=%-13s %s\n", label, name, exp, ok ? "" : "  <-- MISMATCH");
}

int main(void) {
    /* 実在の GBK 台詞（句読点あり / 長い）→ YES を期待 */
    show("GBK 盗贼据点。", "\xb5\xc1\xd4\xf4\xbe\xdd\xb5\xe3\xa1\xa3", CJK_VERDICT_YES);
    show("GBK 旅人走进了酒馆(无标点)", "\xc2\xc3\xc8\xcb\xd7\xdf\xbd\xf8\xc1\xcb\xbe\xc6\xb9\xdd", CJK_VERDICT_INCONCLUSIVE);
    show("GBK ext 龘龜x2", "\xfd\x93\xfd\x94\xfd\x93\xfd\x94", CJK_VERDICT_YES);

    /* 短くて句読点なしの GBK（复审で「11/17 が判らない」と指摘された類）→ 未決を期待 */
    show("GBK 是（1字）", "\xca\xc7", CJK_VERDICT_INCONCLUSIVE);
    show("GBK 好的（2字）", "\xba\xc3\xb5\xc4", CJK_VERDICT_INCONCLUSIVE);
    show("GBK 开门（2字）", "\xbf\xaa\xc3\xc5", CJK_VERDICT_INCONCLUSIVE);

    /* 日本語（SJIS 全角漢字・かな）→ YES にしない */
    show("SJIS 漢字", "\x8a\xbf\x8e\x9a", CJK_VERDICT_INCONCLUSIVE);
    show("SJIS あいう", "\x82\xa0\x82\xa2\x82\xa4", CJK_VERDICT_INCONCLUSIVE);
    show("SJIS 長文", "\x82\xb1\x82\xea\x82\xcd\x93\xfa\x96\x7b\x8c\xea\x82\xcc\x95\xb6\x82\xc5\x82\xb7\x81\x42", CJK_VERDICT_INCONCLUSIVE);

    /* 合法 UTF-8 でも「GBK ではない」と確定しない：GBK の「谢谢」= D0 BB D0 BB は
       合法 UTF-8（「лл」）でもある。確定 NO にすると、これが第一句の GBK 作品が
       永久に判定できなくなる。 */
    show("GBK 谢谢(=合法UTF8)", "\xd0\xbb\xd0\xbb", CJK_VERDICT_INCONCLUSIVE);

    /* 拡張区＋低 trail（0x40-0x7E）は GB2312 らしくないだけで、GBK ではない証拠ではない */
    show("GBK ext + low trail", "\xfd\x93\xfd\x94\xb0\x41", CJK_VERDICT_INCONCLUSIVE);
    show("GBK ext + 中文", "\xfd\x93\xfd\x94\xd6\xd0\xce\xc4", CJK_VERDICT_YES);

    /* NO 分支本身要固定住：没有文字证据的输入在证据门就被拒，但判定器对
       「GBK 明确出错」仍必须回 NO。若这里退化成 INCONCLUSIVE，NO 的认领路径
       就再也不会被走到。 */
    show("invalid bytes (NO path)", "\xff\xff\xff\xff", CJK_VERDICT_NO);

    /* 既知の限界：半角仮名は GBK 漢字とバイト域が重なり、確信を持って YES になる */
    printf("\n-- known limitation (documented, not fixed) --\n");
    CjkVerdict hard = cjk_gbk_verdict((const uint8_t *)"\xca\xdb\xca\xdb\xca\xdb\xa1\xa3");
    printf("%-34s verdict=%s\n", "SJIS halfwidth ﾊﾛﾊﾛﾊﾛ｡｣",
           hard == CJK_VERDICT_YES ? "YES (misjudged)" : hard == CJK_VERDICT_NO ? "NO" : "INCONCLUSIVE");

    printf("\nRESULT: %d mismatch(es)\n", fails);
    return fails ? 1 : 0;
}

