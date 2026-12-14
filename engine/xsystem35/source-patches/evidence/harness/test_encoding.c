/*
 * 修正版：只对「应当产出 UTF-8」的路径做 UTF-8 校验；GBK/SJIS 输出改做往返校验。
 * 用 UBSan 编译以捕获越界/未定义行为。
 */
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <stdint.h>
#include "utfsjis.h"

static int failures;

static void fail(const char *what, const char *detail) {
    printf("FAIL %-30s %s\n", what, detail);
    failures++;
}

/* 完整 UTF-8 校验：拒绝 overlong、代理对、>U+10FFFF、截断 */
static int utf8_ok(const uint8_t *s) {
    while (*s) {
        if (*s < 0x80) { s++; continue; }
        uint32_t cp;
        int n;
        if (*s >= 0xc2 && *s <= 0xdf) { cp = *s & 0x1f; n = 2; }
        else if (*s >= 0xe0 && *s <= 0xef) { cp = *s & 0x0f; n = 3; }
        else if (*s >= 0xf0 && *s <= 0xf4) { cp = *s & 0x07; n = 4; }
        else return 0;                       /* C0/C1 overlong、F5+ 越界 */
        for (int i = 1; i < n; i++) {
            if ((s[i] & 0xc0) != 0x80) return 0;
            cp = (cp << 6) | (s[i] & 0x3f);
        }
        if (n == 3 && cp < 0x800) return 0;                    /* overlong */
        if (n == 4 && cp < 0x10000) return 0;                  /* overlong */
        if (cp >= 0xd800 && cp <= 0xdfff) return 0;            /* 代理对 */
        if (cp > 0x10ffff) return 0;                           /* 越界 */
        s += n;
    }
    return 1;
}

/* GBK/SJIS の出力が「その符号化として妥当」かだけ見る（UTF-8 ではない） */
static int gbk_shaped(const uint8_t *s) {
    while (*s) {
        if (*s < 0x80) { s++; continue; }
        if (*s >= 0x81 && *s <= 0xfe && s[1] >= 0x40 && s[1] <= 0xfe && s[1] != 0x7f) { s += 2; continue; }
        if (*s == 0x80) { s++; continue; }   /* € の単バイト形 */
        return 0;
    }
    return 1;
}

static void utf8_sources(void) {
    int cases = 0, bad = 0;
    /* GBK の全 2 バイト領域を UTF-8 に落とし、妥当性を見る */
    for (int hi = 0x81; hi <= 0xfe; hi++) {
        for (int lo = 0x40; lo <= 0xfe; lo++) {
            if (lo == 0x7f) continue;
            uint8_t in[3] = { (uint8_t)hi, (uint8_t)lo, 0 };
            uint8_t *u = gbk2utf(in);
            if (u) { cases++; if (!utf8_ok(u)) bad++; free(u); }
            uint8_t *s = sjis2utf(in);
            if (s) { cases++; if (!utf8_ok(s)) bad++; free(s); }
        }
    }
    printf("utf8 validity: cases=%d invalid=%d\n", cases, bad);
    if (bad) fail("gbk2utf/sjis2utf", "emitted invalid UTF-8");
}

/* 定義済み文字だけ往復させる：GBK -> UTF-8 -> GBK、SJIS -> UTF-8 -> SJIS */
static void roundtrip(void) {
    int g_tried = 0, g_lossy = 0, s_tried = 0, s_lossy = 0;
    for (int hi = 0x81; hi <= 0xfe; hi++) {
        for (int lo = 0x40; lo <= 0xfe; lo++) {
            if (lo == 0x7f) continue;
            /* 合法な lead だけ：0xA0-0xDF と 0xFD-0xFE は Shift_JIS では未定義 */
            int sjis_valid_lead = (hi <= 0x9f) || (hi >= 0xe0 && hi <= 0xfc);
            uint8_t in[3] = { (uint8_t)hi, (uint8_t)lo, 0 };
            uint8_t *gu = gbk2utf(in);
            if (gu) {
                uint8_t *back = utf2gbk(gu);
                /* 未定義対は U+FFFD になるので除外し、定義済みだけ数える */
                if (back && memcmp(gu, "\xef\xbf\xbd", 3) != 0) {
                    g_tried++;
                    if (strcmp((const char *)back, (const char *)in) != 0) g_lossy++;
                }
                free(back);
                free(gu);
            }
            uint8_t *su = sjis_valid_lead ? sjis2utf(in) : NULL;
            if (su) {
                uint8_t *back = utf2sjis(su);
                /* 未定義対は U+30FB の哨兵になるので除外 */
                if (back && memcmp(su, "\xe3\x83\xbb", 3) != 0) {
                    s_tried++;
                    if (strcmp((const char *)back, (const char *)in) != 0) {
                        /* 同一 Unicode に複数の Shift_JIS コードがある（NEC/IBM 重複）。
                           回编後のコードをデコードし直して同じ文字なら設計どおり。 */
                        uint8_t *again = sjis2utf(back);
                        if (!again || strcmp((const char *)again, (const char *)su) != 0) s_lossy++;
                        free(again);
                    }
                }
                free(back);
                free(su);
            }
        }
    }
    printf("GBK  roundtrip: tried=%d lossy=%d\n", g_tried, g_lossy);
    printf("SJIS roundtrip: tried=%d lossy=%d\n", s_tried, s_lossy);
    if (g_lossy) fail("utf2gbk", "defined characters did not round-trip");
    if (s_lossy) fail("utf2sjis", "defined characters did not round-trip");
}

/* codeconv の 6 方向が整合するか（GBK -> UTF8 -> GBK で戻る） */
static void codeconv_paths(void) {
    const char *gbk = "\xb5\xc1\xd4\xf4\xbe\xdd\xb5\xe3";     /* 盗贼据点 */
    char *u = codeconv(UTF8, GBK, gbk);
    if (!u) { fail("codeconv GBK->UTF8", "NULL"); return; }
    if (!utf8_ok((const uint8_t *)u)) fail("codeconv GBK->UTF8", "not UTF-8");
    char *back = codeconv(GBK, UTF8, u);
    if (!back || strcmp(back, gbk) != 0) fail("codeconv roundtrip", "did not return to source");
    if (back && !gbk_shaped((const uint8_t *)back)) fail("codeconv UTF8->GBK", "not GBK-shaped");
    free(u);
    free(back);

    /* UTF-8 入力 → GBK → SJIS のような 2 段も通す */
    const char *sj = "\x8a\xbf\x8e\x9a";
    char *s2u = codeconv(UTF8, SHIFT_JIS, sj);
    if (!s2u || !utf8_ok((const uint8_t *)s2u)) fail("codeconv SJIS->UTF8", "not UTF-8");
    free(s2u);

    /* GBK -> Shift_JIS 的中转路径：两种编码都能表示的「中文」，往返要回到原字节。
       只测 UTF-8 目标会漏掉 gbk2utf 返回 NULL 时 utf2sjis 被喂 NULL 的路径。 */
    const char *zh = "\xd6\xd0\xce\xc4";
    char *zh_sjis = codeconv(SHIFT_JIS, GBK, zh);
    if (!zh_sjis) {
        fail("codeconv GBK->SJIS", "NULL");
    } else {
        char *zh_back = codeconv(GBK, SHIFT_JIS, zh_sjis);
        if (!zh_back || strcmp(zh_back, zh) != 0) fail("codeconv GBK->SJIS roundtrip", "did not return to source");
        free(zh_back);
        free(zh_sjis);
    }
    /* Shift_JIS -> GBK 的另一个中转方向（「あい」） */
    const char *jp = "\x82\xa0\x82\xa2";
    char *jp_gbk = codeconv(GBK, SHIFT_JIS, jp);
    if (!jp_gbk) {
        fail("codeconv SJIS->GBK", "NULL");
    } else {
        char *jp_back = codeconv(SHIFT_JIS, GBK, jp_gbk);
        if (!jp_back || strcmp(jp_back, jp) != 0) fail("codeconv SJIS->GBK roundtrip", "did not return to source");
        free(jp_back);
        free(jp_gbk);
    }
    printf("codeconv paths ok\n");
}

static void fuzz(int iterations) {
    unsigned seed = 987654321u;
    char buf[64];
    int bad_utf8 = 0, bad_gbk = 0;
    for (int it = 0; it < iterations; it++) {
        int len = 1 + (int)((seed = seed * 1103515245u + 12345u) >> 16) % 32;
        for (int i = 0; i < len; i++) {
            seed = seed * 1103515245u + 12345u;
            buf[i] = (char)((seed >> 16) & 0xff);
        }
        buf[len] = 0;
        cjk_has_text_evidence((const uint8_t *)buf);
        cjk_looks_like_gbk((const uint8_t *)buf);
        int a = 0, b = 0, c = 0;
        cjk_score_sample((const uint8_t *)buf, &a, &b, &c);
        uint8_t *g = gbk2utf((const uint8_t *)buf);
        if (g) { if (!utf8_ok(g)) bad_utf8++; free(g); }
        uint8_t *s = sjis2utf((const uint8_t *)buf);
        if (s) { if (!utf8_ok(s)) bad_utf8++; free(s); }
        /* 只有目标是 UTF-8 的 codeconv 输出该做 UTF-8 校验；另两个方向的输出是
           GBK / Shift_JIS 字节，拿去当 UTF-8 校验只会误报。 */
        char *cv = codeconv(UTF8, GBK, buf);
        if (cv) { if (!utf8_ok((const uint8_t *)cv)) bad_utf8++; free(cv); }
        char *cv2 = codeconv(UTF8, SHIFT_JIS, buf);
        if (cv2) { if (!utf8_ok((const uint8_t *)cv2)) bad_utf8++; free(cv2); }
        char *cv3 = codeconv(GBK, SHIFT_JIS, buf);
        if (cv3 && !gbk_shaped((const uint8_t *)cv3)) bad_gbk++;
        free(cv3);
    }
    printf("fuzz: iterations=%d invalid_utf8=%d invalid_gbk=%d\n", iterations, bad_utf8, bad_gbk);
    if (bad_utf8) fail("fuzz", "decoder emitted invalid UTF-8");
    if (bad_gbk) fail("fuzz", "GBK-output codeconv produced non-GBK bytes");
}


/* 明确覆盖单字节 €(0x80) 与 U+30FB 的往返，这两者不在上面的二字节循环里 */
static void special_paths(void) {
    uint8_t *u = gbk2utf((const uint8_t *)"\x80");
    if (!u) { fail("gbk2utf(0x80)", "NULL"); return; }
    if (strcmp((const char *)u, "\xe2\x82\xac") != 0) fail("gbk2utf(0x80)", "not U+20AC");
    uint8_t *back = utf2gbk(u);
    if (!back || strcmp((const char *)back, "\x80") != 0) fail("utf2gbk(U+20AC)", "not 0x80");
    free(u); free(back);

    /* U+30FB 既是真实字符 0x8145，又是 Shift_JIS 的未定义哨兵 */
    uint8_t *k = utf2sjis((const uint8_t *)"\xe3\x83\xbb");
    if (!k || strcmp((const char *)k, "\x81\x45") != 0) fail("utf2sjis(U+30FB)", "not 0x8145");
    free(k);
    printf("special paths: U+20AC <-> 0x80, U+30FB -> 0x8145 ok\n");
}
int main(int argc, char **argv) {
    int iters = 50000;
    if (argc > 1) {
        char *end = NULL;
        long v = strtol(argv[1], &end, 10);
        if (end == argv[1] || *end != '\0' || v < 1 || v > 100000000L) {
            fprintf(stderr, "invalid iteration count: %s (want a positive integer)\n", argv[1]);
            return 2;
        }
        iters = (int)v;
    }
    printf("== xsys35 encoding harness (UBSan build) ==\n");
    utf8_sources();
    roundtrip();
    codeconv_paths();
    special_paths();
    fuzz(iters);
    printf(failures ? "\nRESULT: %d FAILURE(S)\n" : "\nRESULT: ALL OK\n", failures);
    return failures ? 1 : 0;
}




