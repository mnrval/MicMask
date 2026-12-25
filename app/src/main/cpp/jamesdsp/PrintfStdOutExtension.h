/* MicMask 自写的替代头（GPL-3.0）：jdspController.c 在 JDSP4Linux 中引用 PrintfStdOutExtension.h 把 printf / 安卓日志重定向到桌面端；
 * Android 上直接用 NDK 的 liblog，因此这里只引入 <android/log.h>。 */
#ifndef MICMASK_PRINTF_STDOUT_EXTENSION_H
#define MICMASK_PRINTF_STDOUT_EXTENSION_H
#include <android/log.h>
#endif
