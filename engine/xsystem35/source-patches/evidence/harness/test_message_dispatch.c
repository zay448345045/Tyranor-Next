/* Exercise the patched production message() byte consumer, not a copy of it. */
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

#include "cmd_check.c"

#ifdef main
#undef main
#endif

NACTINFO harness_nact;
NACTINFO *nact = &harness_nact;
const uint8_t *sl_sco;
int sl_sco_size;
int sl_index;

static int probe_claim_results[4];
static int probe_claim_calls;
static int probe_claimed;
static int encoding_set_calls;
static char captured_message[1024];
static int captured_message_calls;

int sl_getcAt(int address) {
	if (address < 0 || address >= sl_sco_size)
		return -1;
	return sl_sco[address];
}

void sl_ungetc(void) {
	if (sl_index <= 0)
		abort();
	sl_index--;
}

void sl_getc_overrun(void) {
	fputs("unexpected scenario overrun\n", stderr);
	exit(2);
}

bool sys_isCharacterEncodingLocked(void) {
	return false;
}

bool sys_claimEncodingProbe(bool title) {
	if (title)
		abort();
	int call = probe_claim_calls++;
	/* 生产实现一旦认领成功就把该探测点的 *done 置位，同一次 message() 里后续认领必然失败。
	 * 替身必须同样单调，否则「先失败后成功」这种生产不可达的顺序也能通过测试。 */
	if (probe_claimed)
		return false;
	if (call < 4 && probe_claim_results[call] != 0) {
		probe_claimed = 1;
		return true;
	}
	return false;
}

void sys_setDefaultCharacterEncoding(CharacterEncoding encoding, bool locked) {
	if (locked)
		abort();
	encoding_set_calls++;
	nact->encoding = encoding;
}

void sys_addMsg(const char *str) {
	size_t len = strlen(str);
	if (len >= sizeof(captured_message))
		abort();
	memcpy(captured_message, str, len + 1);
	captured_message_calls++;
}

void sys_message(int level, char *format, ...) {
	(void)level;
	(void)format;
}

void sys_error(char *format, ...) {
	fprintf(stderr, "unexpected fatal path: %s\n", format);
	exit(2);
}

static void reset(const uint8_t *bytes, size_t len, CharacterEncoding encoding,
		int first_claim, int second_claim) {
	if (len > 1024 || len > 0x7fffffff)
		abort();
	sl_sco = bytes;
	sl_sco_size = (int)len;
	sl_index = 0;
	memset(&harness_nact, 0, sizeof(harness_nact));
	harness_nact.encoding = encoding;
	probe_claim_results[0] = first_claim;
	probe_claim_results[1] = second_claim;
	probe_claim_results[2] = 0;
	probe_claim_results[3] = 0;
	probe_claim_calls = 0;
	probe_claimed = 0;
	encoding_set_calls = 0;
	captured_message[0] = '\0';
	captured_message_calls = 0;
}

static int expect(const char *name, const uint8_t *input, size_t input_len,
		CharacterEncoding start_encoding, int first_claim, int second_claim,
		const uint8_t *want_message, size_t want_message_len,
		CharacterEncoding want_encoding, int want_claim_calls,
		int want_set_calls, int want_command) {
	reset(input, input_len, start_encoding, first_claim, second_claim);
	int first = sl_getc();
	message(first);
	int ok = 1;
	if (captured_message_calls != 1 || strlen(captured_message) != want_message_len ||
		memcmp(captured_message, want_message, want_message_len) != 0) {
		fprintf(stderr, "FAIL %s: message bytes/length differ\n", name);
		ok = 0;
	}
	if (sl_index != (int)want_message_len) {
		fprintf(stderr, "FAIL %s: cursor=%d expected=%zu\n", name, sl_index, want_message_len);
		ok = 0;
	}
	if (nact->encoding != want_encoding || probe_claim_calls != want_claim_calls ||
		encoding_set_calls != want_set_calls) {
		fprintf(stderr, "FAIL %s: encoding=%d claims=%d sets=%d\n", name,
			nact->encoding, probe_claim_calls, encoding_set_calls);
		ok = 0;
	}
	if (sl_getc() != want_command || sl_index != (int)want_message_len + 1) {
		fprintf(stderr, "FAIL %s: dispatcher byte/cursor differs\n", name);
		ok = 0;
	}
	if (ok)
		printf("ok   %s\n", name);
	return ok;
}

int main(void) {
	uint8_t undecided_then_euro_command[512];
	uint8_t expected_claimed_message[511];
	static const uint8_t gbk_evidence_prefix[] = {
		0xb0, 0x41, 0xc2, 0x42, 0xd6, 0xd0, 0xce, 0xc4,
		0xba, 0xba, 0xd7, 0xd6, 0xa3, 0xac
	};
	static const uint8_t already_gbk[] = {0x80, 0x5d};
	static const uint8_t only_euro[] = {0x80};
	static const uint8_t gbk_pair_then_command[] = {0xd6, 0xd0, 0x5d};
	static const uint8_t gbk_pair[] = {0xd6, 0xd0};
	static const uint8_t first_sjis_byte[] = {0xb0};
	int failures = 0;
	memcpy(undecided_then_euro_command, gbk_evidence_prefix,
		sizeof(gbk_evidence_prefix));
	for (size_t i = sizeof(gbk_evidence_prefix); i < 510; i += 2) {
		undecided_then_euro_command[i] = 0xd6;
		undecided_then_euro_command[i + 1] = 0xd0;
	}
	undecided_then_euro_command[510] = 0x80;
	undecided_then_euro_command[511] = 0x5d;
	memcpy(expected_claimed_message, undecided_then_euro_command,
		sizeof(expected_claimed_message));

	failures += !expect("claimed undecided run keeps 0x5d after single-byte 0x80",
		undecided_then_euro_command, sizeof(undecided_then_euro_command),
		SHIFT_JIS, 1, 0, expected_claimed_message, sizeof(expected_claimed_message),
		GBK, 1, 1, 0x5d);
	failures += !expect("already-GBK 0x80 keeps 0x5d command",
		already_gbk, sizeof(already_gbk), GBK, 1, 1, only_euro, sizeof(only_euro),
		GBK, 0, 0, 0x5d);
	failures += !expect("GBK double-byte pair keeps following command",
		gbk_pair_then_command, sizeof(gbk_pair_then_command), GBK, 1, 1,
		gbk_pair, sizeof(gbk_pair), GBK, 0, 0, 0x5d);
	failures += !expect("failed probe claims do not switch undecided session",
		undecided_then_euro_command, sizeof(undecided_then_euro_command),
		SHIFT_JIS, 0, 0, first_sjis_byte, sizeof(first_sjis_byte),
		SHIFT_JIS, 2, 0, 0x41);

	if (failures != 0) {
		fprintf(stderr, "%d message-dispatch case(s) failed\n", failures);
		return 1;
	}
	puts("all production message-dispatch cases passed");
	return 0;
}
