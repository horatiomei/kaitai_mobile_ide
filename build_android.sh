#!/usr/bin/env bash
# 在 x86_64 Linux / macOS 上打包安卓 APK
# 注意:
#   * 需要 Flutter SDK 3.47.9(flet 1.1.3 精确锁定)+ JDK17 + Android SDK
#   * ARM64 Linux 手机沙箱无法构建(官方 Flutter 无 arm64 linux 版),
#     请改用 .github/workflows/build-apk.yml 在 GitHub Actions 云端打包:
#       git push 后到 Actions 页面点 "Build APK" -> Run workflow,
#       或推 v* 标签自动构建并发布 Release
set -e
cd "$(dirname "$0")"
pip install -r requirements.txt
flet build apk --project kaitai_ide_mobile \
  --org com.example \
  --product "Kaitai IDE Mobile" \
  --description "Kaitai Struct binary parser IDE for Android"
echo "APK 输出见 ./build/apk/"
