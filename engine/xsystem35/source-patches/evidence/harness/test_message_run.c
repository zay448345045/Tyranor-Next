/*
 * Deterministic checks for cjk_run_reads_as_gbk() (0007).
 *
 * The function decides whether one message run must be decoded as GBK while the
 * session encoding is still undecided. Its whole point is a guard: a GBK trail
 * byte that is ASCII would otherwise end the Shift_JIS run and hand the rest of
 * the text to the command parser. So the cases below are written as "what must
 * stay Shift_JIS" as much as "what must switch".
 *
 * Build and run on a device (aarch64, ASan+UBSan; see README.md here):
 *   "${CC[@]}" -O1 -g -w -fsanitize=address,undefined -I"$WORK" -I"$WORK/config" \
 *       -o test_message_run test_message_run.c "$WORK/utfsjis.c" -lm
 *   adb push test_message_run /data/local/tmp/
 *   adb shell "ASAN_OPTIONS=detect_leaks=0 /data/local/tmp/test_message_run"
 */

#include <stdio.h>
#include <string.h>
#include <stdint.h>

#include "utfsjis.h"

static int failures;

static void check(const char *name, const uint8_t *bytes, size_t len, int expect) {
	int actual = cjk_run_reads_as_gbk(bytes, len) ? 1 : 0;
	if (actual != expect) {
		fprintf(stderr, "FAIL %s: expected %d, got %d\n", name, expect, actual);
		failures++;
		return;
	}
	printf("ok   %-52s -> %s\n", name, actual ? "GBK" : "Shift_JIS");
}

static void check_str(const char *name, const char *s, int expect) {
	check(name, (const uint8_t *)s, strlen(s), expect);
}

int main(void) {
	/* Two GBK characters whose trail byte is ASCII, each followed by more text,
	 * plus GB2312 text with punctuation: the verdict is a confident YES. */
	check_str("ascii-trail x2 + GB2312 + punctuation",
		"\xb0\x41\xc2\x42\xd6\xd0\xce\xc4\xba\xba\xd7\xd6\xa3\xac", 1);

	/* No punctuation: the verdict stays inconclusive, but the run is clean GBK
	 * while Shift_JIS rejects FD 93, which is evidence enough. */
	check_str("ascii-trail x2 + shift_jis-invalid pair",
		"\xb0\x41\xc2\x42\xfd\x93", 1);

	/* Both signals at once. */
	check_str("ascii-trail x2 + GB2312 + punctuation + invalid pair",
		"\xb0\x41\xc2\x42\xd6\xd0\xce\xc4\xba\xba\xd7\xd6\xa3\xac\xfd\x93", 1);

	/* Only one ambiguous pair: not enough to override Shift_JIS. */
	check_str("single ambiguous pair",
		"\xb0\x41\xd6\xd0\xce\xc4\xba\xba\xd7\xd6\xa3\xac", 0);

	/* An ambiguous pair directly followed by an ASCII byte cannot be told apart
	 * from a command, so the run must stay Shift_JIS. */
	check_str("ambiguous pair then ASCII command",
		"\xb0\x41\x41\xd6\xd0\xce\xc4\xa3\xac", 0);

	/* Ambiguous pair at the very end of the run: nothing proves it is text. */
	check_str("ambiguous pair at end",
		"\xd6\xd0\xce\xc4\xba\xba\xd7\xd6\xa3\xac\xb0\x41", 0);

	/* Japanese half-width kana followed by ASCII digits: the bytes look like
	 * ambiguous pairs, but GBK cannot parse them, so it must stay Shift_JIS.
	 * This is the regression that would corrupt ordinary Japanese text. */
	check_str("hankaku kana + ASCII digits", "\xca\xde\xc4\x31\xc8\x32", 0);

	/* Shift_JIS half-width kana run: every byte is 0xA1..0xDF but the following
	 * byte is another kana, so no pair is ambiguous. */
	check_str("shift_jis hankaku kana", "\xb1\xb2\xb3\xb4\xb5\xb6\xb7\xb8", 0);

	/* Plain ASCII never reaches this function in the engine, but it must not
	 * claim GBK either. */
	check_str("ascii", "HP: 100", 0);
	check_str("ascii first byte", "A\xd6\xd0\xce\xc4", 0);

	/* Odd length: the last lead has no trail, so pairing is incomplete. */
	check_str("odd length", "\xd6\xd0\xce\xc4\xba", 0);

	/* Trail below 0x40 is not a GBK trail at all. */
	check_str("invalid trail", "\xd6\x10\xce\xc4\xba\xba\xd7\xd6", 0);

	/* Empty input. */
	check("empty", (const uint8_t *)"", 0, 0);
	check("null", NULL, 0, 0);

	/* Over the internal buffer: refuse rather than truncate. */
	uint8_t big[600];
	for (size_t i = 0; i + 1 < sizeof(big); i += 2) {
		big[i] = 0xd6;
		big[i + 1] = 0xd0;
	}
	check("oversized run", big, sizeof(big), 0);

	/* An ASCII space inside a GBK sentence must not end the analysis: skip it and
	 * keep pairing, otherwise every sentence with a space keeps the old split. */
	check_str("space inside a GBK run",
		"\xb0\x41 \xc2\x42\xd6\xd0\xce\xc4\xba\xba\xa3\xac", 1);

	/* GBK text with only high trails: no Shift_JIS split to guard against, so
	 * the per-message override stays off (the global probe decides that case). */
	check_str("GB2312 only, nothing ambiguous", "\xd6\xd0\xce\xc4\xba\xba\xd7\xd6\xa3\xac", 0);

	if (failures) {
		fprintf(stderr, "%d failure(s)\n", failures);
		return 1;
	}
	printf("all message-run cases passed\n");
	return 0;
}
