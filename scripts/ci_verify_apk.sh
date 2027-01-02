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
# 离线模型与第三方署名/许可必须随包（完全离线 + Apache-2.0/MIT/BSL-1.0 再分发要求）
# 注：先取完整清单再逐项 grep（避免 pipefail 下 grep -q 提前退出触发 unzip SIGPIPE 误报）
APK_LISTING="$(unzip -l "$APK")"
for f in "assets/ch_ppstructure_mobile_v2_SLANet.onnx" "assets/ch_PP-OCRv3_det_infer.onnx" \
         "assets/ch_PP-OCRv3_rec_infer.onnx" "assets/ch_ppocr_mobile_v2.0_cls_infer.onnx" \
         "assets/ppocr_keys_v1.txt" "assets/Apache-2.0.txt" "assets/MIT.txt" \
         "assets/BSL-1.0.txt" "assets/THIRD_PARTY.md"; do
  if ! grep -q "$f" <<<"$APK_LISTING"; then
    echo "APK 缺少随包资产: $f（离线模型或许可署名文件）"; exit 1
  fi
done
mkdir -p dist
OUT="dist/offline-table-converter-v${VERSION}-android-debug.apk"
cp "$APK" "$OUT"
sha256sum "$OUT" | tee "dist/offline-table-converter-v${VERSION}-android-debug.apk.sha256"
mkdir -p dist/android-xlsx-samples
cp android/core/build/xlsx-samples/*.xlsx dist/android-xlsx-samples/ 2>/dev/null || true
echo "✔ APK 验证通过: $OUT"
