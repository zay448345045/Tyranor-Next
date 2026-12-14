/* s39ain.c 依赖的报错入口：签名必须与 system.h 一致 */
#include <stdio.h>
#include <stdarg.h>
#include <stdlib.h>
#include "stubs.h"

/*
 * 本物の sys_error() は最後に exit(1) する（system.c）。NOMEMERR() はこれだけを呼び、
 * 呼び出し側は「戻らない」前提で次の行を書いている（s39ain.c の malloc 直後の memset など）。
 * ここで return すると、その前提が崩れて「OOM のあと NULL を触る」経路を作ってしまい、
 * ローダの欠陥に見える。実物と同じく落とす。
 */
int sys_error(char *format, ...) {
    va_list ap;
    va_start(ap, format);
    fputs("[sys_error] ", stderr);
    vfprintf(stderr, format, ap);
    va_end(ap);
    fputc('\n', stderr);
    exit(1);
}

void sys_message(int lv, char *format, ...) {
    va_list ap;
    if (lv > 1)          /* 只打印 warning 以上，避免 fuzz 刷屏 */
        return;
    va_start(ap, format);
    fputs("[sys_message] ", stderr);
    vfprintf(stderr, format, ap);
    va_end(ap);
}
