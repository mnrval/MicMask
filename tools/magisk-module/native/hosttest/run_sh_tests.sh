#!/bin/bash
# 主机跑 shpath / shhost 单测（Linux glibc；CXX 默认 clang++，可 CXX="zig c++" 或 CXX="python3 -m ziglang c++"）。
# 假库按两种哈希各编一份：GNU hash（v2 接口）与 SysV hash（v1 接口）。
set -e
cd "$(dirname "$0")"
CXX=${CXX:-clang++}; CC=${CC:-clang}
O=$(mktemp -d)
$CC -shared -fPIC -fvisibility=hidden -Wl,--hash-style=gnu fake_shadowhook.c -o $O/libshadowhook.so
$CC -shared -fPIC -fvisibility=hidden -DFAKE_V1 -Wl,--hash-style=sysv fake_shadowhook.c -o $O/libshadowhook_v1.so
$CXX -std=c++17 -O1 -Wall -Wextra -I.. shpath_test.cpp ../shhost.cpp -ldl -o $O/shpath_test
$O/shpath_test $O/libshadowhook.so $O/libshadowhook_v1.so
