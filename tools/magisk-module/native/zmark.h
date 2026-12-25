// MicMask — GPL-3.0-or-later
// Zygisk 阶段标记（开机 / 进程内供音诊断用）：追加一行到 /dev/micmask/zyg。loader 与后端共用。
// post-fs-data.sh 建这个文件（0666，micmask_shm 标签，sepolicy 允许 zygote 与 appdomain 追加写），
// service.sh 收进诊断目录 cur/zyg.txt。单次 open+write+close，文件超过 64 KB 不再写。
// 行格式：<unix 秒> <pid> <内容>
#pragma once
#include <cstdarg>
#include <cstdio>
#include <ctime>
#include <fcntl.h>
#include <sys/stat.h>
#include <unistd.h>

namespace mm {
constexpr const char* ZYG_MARK = "/dev/micmask/zyg";

inline void zmark(const char* fmt, ...) __attribute__((format(printf, 1, 2)));
inline void zmark(const char* fmt, ...) {
    int fd = open(ZYG_MARK, O_WRONLY | O_APPEND | O_CLOEXEC);
    if (fd < 0) return;
    struct stat st {};
    if (fstat(fd, &st) != 0 || st.st_size > 65536) { close(fd); return; }
    char b[320];
    int n = snprintf(b, sizeof(b), "%ld %d ", long(time(nullptr)), int(getpid()));
    if (n < 0) n = 0;
    va_list ap;
    va_start(ap, fmt);
    int m = vsnprintf(b + n, sizeof(b) - size_t(n), fmt, ap);
    va_end(ap);
    if (m > 0) n += m;
    if (n > int(sizeof(b)) - 2) n = int(sizeof(b)) - 2;
    b[n++] = '\n';
    ssize_t w = write(fd, b, size_t(n));
    (void)w;
    close(fd);
}

/** CLOCK_MONOTONIC 毫秒（耗时统计用） */
inline long long monoMs() {
    timespec ts{};
    clock_gettime(CLOCK_MONOTONIC, &ts);
    return (long long)ts.tv_sec * 1000 + ts.tv_nsec / 1000000;
}
/** CLOCK_MONOTONIC 微秒 */
inline long long monoUs() {
    timespec ts{};
    clock_gettime(CLOCK_MONOTONIC, &ts);
    return (long long)ts.tv_sec * 1000000 + ts.tv_nsec / 1000;
}
}  // namespace mm
