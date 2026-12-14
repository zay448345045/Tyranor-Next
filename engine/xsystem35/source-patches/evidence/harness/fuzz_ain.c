/*
 * `.ain` 加载器（0003）的畸形输入测试。
 *   1) 截断：0..20 逐字节 + 若干等分点 + 恰好全长
 *   2) 位翻转：整文件随机翻转若干位
 *   3) 长度字段极端值：前 SWEEP 字节内每个 4 字节对齐位置，依次写入极端值
 * ASan + UBSan 下运行；任何越界读写都会中止并打印。
 */
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <stdint.h>
#include <errno.h>
#include <sys/types.h>
#include <sys/wait.h>
#include <unistd.h>
#include "utfsjis.h"
#include "s39ain.h"
#include "stubs.h"

void resolve_module(S39AIN_DLLINF *dll) { (void)dll; }
void v_set_names(int count, char **names) { (void)count; (void)names; }
static int enc_locked;
void sys_setDefaultCharacterEncoding(CharacterEncoding e, bool locked) { (void)e; if (locked) enc_locked = 1; }
bool sys_isCharacterEncodingLocked(void) { return enc_locked != 0; }

#define MAXINPUT (4 * 1024 * 1024)
#define SWEEP    4096

static unsigned long long rng_state = 0x2545F4914F6CDD1DULL;
static unsigned rnd(void) {
    rng_state ^= rng_state << 13;
    rng_state ^= rng_state >> 7;
    rng_state ^= rng_state << 17;
    return (unsigned)(rng_state >> 32);
}

/*
 * ローダは offset 4 以降の各バイトを左に 2 ビット回転してから解析する
 * （s39ain_init の decode ループ）。だから「ファイルに書く値」は、狙った値の
 * 逆回転（右 2 ビット）にしておかないと、パーサには別の値が届く。
 * 例: 0x7fffffff をそのまま書くと 0xfdffffff(-33554433) になり、負数として
 * 弾かれるだけで「正の上限」を試したことにならない。
 */
static void encode_ain(uint8_t *buf, size_t len) {
    for (size_t i = 4; i < len; i++)
        buf[i] = (uint8_t)((buf[i] << 6) | (buf[i] >> 2));
}

/* 逆変換（右 2 ビット回転）: encode_ain の逆 */
static void decode_ain(uint8_t *buf, size_t len) {
    for (size_t i = 4; i < len; i++)
        buf[i] = (uint8_t)((buf[i] >> 6) | (buf[i] << 2));
}

/*
 * Writes the case to disk and fails loudly if the bytes did not land.
 *
 * A short write (full disk, quota, ENOSPC under /data/local/tmp) used to pass
 * silently: run_one() then parsed whatever the disk held instead of the case it
 * had just generated, and the run reported results for input it never tested.
 */
static void write_file(const char *path, const uint8_t *data, size_t len) {
    FILE *f = fopen(path, "wb");
    if (!f) { perror("fopen"); exit(2); }
    if (len && fwrite(data, 1, len, f) != len) {
        fprintf(stderr, "short write: %s\n", path);
        fclose(f);
        exit(2);
    }
    if (fflush(f) != 0 || ferror(f)) {
        fprintf(stderr, "write failed: %s\n", path);
        fclose(f);
        exit(2);
    }
    if (fclose(f) != 0) {
        fprintf(stderr, "close failed: %s\n", path);
        exit(2);
    }
}

static int run_one(const char *tmp, const uint8_t *data, size_t len) {
    write_file(tmp, data, len);
    S39AIN ain;
    memset(&ain, 0, sizeof ain);
    if (!s39ain_init(tmp, &ain))
        return 0;
    s39ain_reset(&ain);
    return 1;
}

/* The decoded image lives for the game lifetime; isolate one fuzz case per process. */
/* 把子进程捕获到的 stderr 回放到父进程：只在该用例异常时调用，正常用例的 loader WARNING 不刷屏。 */
static void dump_case_log(const char *err_path) {
    FILE *log = fopen(err_path, "r");
    if (!log)
        return;
    char buf[512];
    size_t got;
    fputs("---- captured stderr ----\n", stderr);
    while ((got = fread(buf, 1, sizeof buf, log)) > 0)
        fwrite(buf, 1, got, stderr);
    fputs("-------------------------\n", stderr);
    fclose(log);
}

static int run_one_isolated(const char *tmp, const uint8_t *data, size_t len) {
    char case_path[128];
    int n = snprintf(case_path, sizeof case_path, "%s.%ld", tmp, (long)getpid());
    if (n < 0 || (size_t)n >= sizeof case_path) {
        fprintf(stderr, "case path too long\n");
        return -1;
    }
    char err_path[160];
    n = snprintf(err_path, sizeof err_path, "%s.err", case_path);
    if (n < 0 || (size_t)n >= sizeof err_path) {
        fprintf(stderr, "case log path too long\n");
        return -1;
    }
    pid_t child = fork();
    if (child < 0) {
        perror("fork");
        return -1;
    }
    if (child == 0) {
        /* The loader WARNINGs on every rejected case; the parent keeps the counts.
         * Capture them per case instead of discarding: sanitizer reports go to the same
         * stream, and a run that dies of UB must not look like a clean accept/reject.
         * If redirecting fails the child must not fall back to the parent's stderr
         * (that would interleave warnings with the counters), so report as harness error. */
        if (freopen(err_path, "w", stderr) == NULL)
            _exit(12);
        int accepted = run_one(case_path, data, len);
        _exit(accepted ? 10 : 11);
    }

    int status;
    while (waitpid(child, &status, 0) < 0) {
        if (errno == EINTR)
            continue;
        perror("waitpid");
        return -1;
    }
    int result;
    if (!WIFEXITED(status)) {
        dump_case_log(err_path);
        fprintf(stderr, "case terminated abnormally (status=%d)\n", status);
        result = -1;
    } else if (WEXITSTATUS(status) == 10) {
        result = 1;
    } else if (WEXITSTATUS(status) == 11) {
        result = 0;
    } else {
        dump_case_log(err_path);
        fprintf(stderr, "case harness error (exit=%d)\n", WEXITSTATUS(status));
        result = -1;
    }
    /* 成功用例的两个临时文件立即回收；失败的保留成复现材料，并把路径打出来。 */
    if (result < 0)
        fprintf(stderr, "reproducer kept: %s (stderr: %s)\n", case_path, err_path);
    else {
        unlink(err_path);
        unlink(case_path);
    }
    return result;
}

int main(int argc, char **argv) {
    int rounds = argc > 1 ? atoi(argv[1]) : 400;
    const char *seed_path = argc > 2 ? argv[2] : "/sdcard/Test/escalayer/System39.ain";
    const char *tmp = "/data/local/tmp/mut.ain";

    FILE *f = fopen(seed_path, "rb");
    if (!f) { fprintf(stderr, "cannot open seed %s\n", seed_path); return 2; }
    uint8_t *seed = malloc(MAXINPUT);
    if (!seed) {
        fprintf(stderr, "cannot allocate seed buffer (%d bytes)\n", MAXINPUT);
        fclose(f);
        return 2;
    }
    size_t seedlen = fread(seed, 1, MAXINPUT, f);
    int read_err = ferror(f);
    /* fread 读满缓冲区时不会置 EOF：恰好 MAXINPUT 字节的种子不能用 feof 判超限，
     * 必须再取一个字节，只有真的多出数据才算超限。 */
    int too_long = 0;
    if (!read_err && seedlen == MAXINPUT && !feof(f)) {
        int extra = fgetc(f);
        if (extra != EOF)
            too_long = 1;
        else if (ferror(f))
            read_err = 1;
    }
    fclose(f);
    if (read_err) {
        fprintf(stderr, "read error on seed: %s\n", seed_path);
        free(seed);
        return 2;
    }
    if (too_long) {
        /* fread 只取前 MAXINPUT 字节；继续用截断前缀当"恰好全长"对照会误判 */
        fprintf(stderr, "seed larger than %d bytes: %s\n", MAXINPUT, seed_path);
        free(seed);
        return 2;
    }
    /* 種は「ファイルの中身」なので、そのまま使う。極値を仕込むときだけ decode 済みの
       イメージ上で書き換えてから encode_ain で戻す。 */
    if (seedlen == 0) {
        /* 空の種で位反転ループに入ると rnd() % seedlen で harness 自身が落ちる */
        fprintf(stderr, "seed is empty: %s\n", seed_path);
        free(seed);
        return 2;
    }
    printf("seed=%s bytes=%zu\n", seed_path, seedlen);

    uint8_t *work = malloc(MAXINPUT);
    if (!work) {
        fprintf(stderr, "cannot allocate work buffer (%d bytes)\n", MAXINPUT);
        free(seed);
        return 2;
    }
    int acc = 0, rej = 0;

    /* 1) 截断：0..20 逐字节，然后等分点，最后恰好全长 */
    for (size_t cut = 0; cut <= 20 && cut <= seedlen; cut++) {
        int result = run_one_isolated(tmp, seed, cut);
        if (result < 0) { free(seed); free(work); return 2; }
        if (result) acc++; else rej++;
    }
    size_t step = seedlen / 400 ? seedlen / 400 : 1;
    for (size_t cut = 21; cut < seedlen; cut += step) {
        int result = run_one_isolated(tmp, seed, cut);
        if (result < 0) { free(seed); free(work); return 2; }
        if (result) acc++; else rej++;
    }
    int full_result = run_one_isolated(tmp, seed, seedlen);
    if (full_result < 0) { free(seed); free(work); return 2; }
    if (full_result) acc++; else rej++;                      /* 恰好全长 */
    printf("truncation: accepted=%d rejected=%d (total %d, incl. 0..20 and full length)\n",
           acc, rej, acc + rej);

    /* 2) 位翻转 */
    acc = rej = 0;
    for (int r = 0; r < rounds; r++) {
        memcpy(work, seed, seedlen);
        int flips = 1 + (int)(rnd() % 24);
        for (int k = 0; k < flips; k++) {
            size_t pos = rnd() % seedlen;
            work[pos] ^= (uint8_t)(1u << (rnd() % 8));
        }
        int result = run_one_isolated(tmp, work, seedlen);
        if (result < 0) { free(seed); free(work); return 2; }
        if (result) acc++; else rej++;
    }
    printf("bitflip: rounds=%d accepted=%d rejected=%d\n", rounds, acc, rej);

    /* 3) 长度字段极端值：前 SWEEP 字节内每个 4 字节对齐位置 */
    static const uint32_t extremes[] = { 0, 1, 0x7f, 0x80, 0xff, 0x100, 0xffff, 0x7fffffff, 0xffffffffu };
    const size_t next = sizeof(extremes) / sizeof(extremes[0]);
    acc = rej = 0;
    size_t limit = seedlen < SWEEP ? seedlen : SWEEP;
    for (size_t pos = 16; pos + 4 <= limit; pos += 4) {
        for (size_t ei = 0; ei < next; ei++) {
            memcpy(work, seed, seedlen);
            /* ファイル → デコード済みイメージ → 極値を書く → エンコードして戻す。
               こうしないとパーサに狙った値が届かない。 */
            decode_ain(work, seedlen);
            memcpy(work + pos, &extremes[ei], 4);
            encode_ain(work, seedlen);
            int result = run_one_isolated(tmp, work, seedlen);
            if (result < 0) { free(seed); free(work); return 2; }
            if (result) acc++; else rej++;
        }
    }
    /* Count the offsets the loop actually visits: start 16, step 4, needs pos + 4 <= limit.
     * Counted by replaying the loop condition so the report cannot drift from the sweep. */
    size_t offsets = 0;
    for (size_t probe = 16; probe + 4 <= limit; probe += 4)
        offsets++;
    printf("length-table: offsets=%zu cases=%d accepted=%d rejected=%d\n",
           offsets, acc + rej, acc, rej);

    free(seed);
    free(work);
    printf("RESULT no crash under sanitizers\n");
    return 0;
}
