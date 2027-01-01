#!/usr/bin/env bash
# Android APK 验证：非空、apksigner 签名有效、包名正确、无 INTERNET 权限、SHA256；并整理 Kotlin 生成的 XLSX 样本。
set -euo pipefail
cd "$(dirname "$0")/.."
VERSION=$(python3 - <<'PY'
import json, re
text = open('AppScope/app.json5', encoding='utf-8').read()
text = re.sub(r'//.*$', '', text, flags=re.M)
print(json.loads(text)['app']['versionName'])
PY
)
BUILD_TOOLS="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-$HOME/Android/Sdk}}/build-tools"
BT=$(ls -d "$BUILD_TOOLS"/* | sort -V | tail -1)
APKS=$(find android/app/build/outputs/apk -name '*.apk' -size +1k)
test -n "$APKS" || { echo "未找到非空 APK"; exit 1; }
APK=$(echo "$APKS" | head -1)
echo "== APK: $APK ($(stat -c %s "$APK") bytes)"
"$BT/apksigner" verify --print-certs "$APK"
"$BT/aapt2" dump badging "$APK" | tee /tmp/badging.txt
grep -q "package: name='com.oitx.tableconverter'" /tmp/badging.txt
grep -q "platformBuildVersionName" /tmp/badging.txt
if grep -q "android.permission.INTERNET" /tmp/badging.txt; then
  echo "APK 申请了 INTERNET 权限，违反完全离线要求"; exit 1
fi
if unzip -l "$APK" | grep -qiE "lib.*play-services|lib.*com.google.android.gms"; then
  echo "APK 不应依赖 Google Play 服务"; exit 1
fi
mkdir -p dist
OUT="dist/offline-table-converter-v${VERSION}-android-debug.apk"
cp "$APK" "$OUT"
sha256sum "$OUT" | tee "dist/offline-table-converter-v${VERSION}-android-debug.apk.sha256"
mkdir -p dist/android-xlsx-samples
cp android/core/build/xlsx-samples/*.xlsx dist/android-xlsx-samples/ 2>/dev/null || true
echo "✔ APK 验证通过: $OUT"
