#!/usr/bin/env bash
# HarmonyOS 真实构建脚本（PR CI 与正式 Release 共用，保证流程一致）。
#
# 工具链获取策略（透明披露）：
#   1. 优先使用仓库变量 DEVECO_COMMAND_LINE_TOOLS_URL（华为下载中心官方直链）。
#   2. 缺省使用逐字节固定的官方包镜像（commandline-tools-linux-x64-5.0.5.200.zip，
#      与知名开源项目 k2-fsa/sherpa-onnx 官方 CI 使用同一镜像源），
#      下载后强制 SHA256 校验，字节不一致立即失败。
#   3. SDK 内嵌于 commandline-tools（官方文档：HarmonyOS SDK 已嵌入命令行工具）。
set -euo pipefail

CLT_URL="${DEVECO_COMMAND_LINE_TOOLS_URL:-https://huggingface.co/csukuangfj/harmonyos-commandline-tools/resolve/main/commandline-tools-linux-x64-5.0.5.200.zip}"
CLT_SHA256="${DEVECO_COMMAND_LINE_TOOLS_SHA256:-c9a9bcba9f6a924f46f038d7d51b7e627bbabf66c8ee91527809a1fdeb549620}"
CLT_VERSION="5.0.5.200"
CLT_EXPECT_SIZE="3239365076"
ZIP_DIR="${CLT_DIR:-$HOME/hos-clt}"
ZIP_FILE="$ZIP_DIR/commandline-tools-linux-x64-$CLT_VERSION.zip"
EXTRACT_ROOT="${CLT_EXTRACT_ROOT:-/opt/hos-clt}"

echo "=== [1/7] 工具链环境审计 ==="
java -version 2>&1 | head -1 || { echo "JDK 不可用"; exit 1; }
node --version || true
df -h / | tail -1

echo "=== [2/7] 获取 commandline-tools（含 SDK）==="
mkdir -p "$ZIP_DIR"
if [ ! -f "$ZIP_FILE" ]; then
  echo "下载: $CLT_URL"
  curl -SL --fail --retry 3 --connect-timeout 30 -o "$ZIP_FILE" "$CLT_URL"
fi
test -s "$ZIP_FILE"
echo "=== [3/7] 完整性校验（大小 + SHA256 逐字节固定）==="
ACTUAL_SIZE=$(stat -c%s "$ZIP_FILE")
echo "大小: $ACTUAL_SIZE (期望 $CLT_EXPECT_SIZE)"
if [ "$ACTUAL_SIZE" != "$CLT_EXPECT_SIZE" ]; then
  echo "✖ 文件大小与固定值不符"
  exit 1
fi
ACTUAL=$(sha256sum "$ZIP_FILE" | awk '{print $1}')
echo "实际  : $ACTUAL"
echo "期望  : $CLT_SHA256"
if [ "$ACTUAL" != "$CLT_SHA256" ]; then
  echo "✖ SHA256 不匹配：拒绝使用不可信的工具链包"
  exit 1
fi

echo "=== [4/7] 解压并校验官方包结构 ==="
mkdir -p "$EXTRACT_ROOT"
unzip -q -o "$ZIP_FILE" -d "$EXTRACT_ROOT"
CLT_HOME="$EXTRACT_ROOT/command-line-tools"
test -d "$CLT_HOME/bin" || { echo "✖ 缺少 bin 目录"; exit 1; }
test -d "$CLT_HOME/sdk/default" || { echo "✖ 缺少 sdk/default（SDK 未内嵌？）"; exit 1; }
test -d "$CLT_HOME/sdk/default/hms" || { echo "✖ 缺少 HarmonyOS(hms) SDK —— 不能用 OpenHarmony 冒充"; exit 1; }
test -d "$CLT_HOME/sdk/default/openharmony" || echo "（无 openharmony 目录，继续）"
if [ -f "$CLT_HOME/version.txt" ]; then echo "--- version.txt ---"; cat "$CLT_HOME/version.txt"; fi
ls "$CLT_HOME/sdk/default"

echo "=== [5/7] 配置构建环境 ==="
export DEVECO_SDK_HOME="$CLT_HOME/sdk"
export PATH="$CLT_HOME/bin:$PATH"
if [ -d "$CLT_HOME/tool/node/bin" ]; then
  export PATH="$CLT_HOME/tool/node/bin:$PATH"
fi
command -v hvigorw
command -v ohpm
echo "--- hvigorw -v ---"
hvigorw -v
echo "--- ohpm -v ---"
ohpm -v

echo "=== [6/7] 真实 Hvigor 编译（assembleHap）==="
cd "$GITHUB_WORKSPACE"
ohpm install
hvigorw assembleHap --mode module -p product=default -p buildMode=debug --no-daemon
# 退出码由 set -e 强制；构建失败不会继续执行

echo "=== [7/7] HAP 真实性验证 ==="
HAP=$(find entry/build -name '*.hap' -size +0 2>/dev/null | head -1)
if [ -z "${HAP:-}" ]; then
  echo "✖ 未找到生成的 HAP 文件"
  exit 1
fi
SIZE=$(stat -c%s "$HAP")
if [ "$SIZE" -lt 10000 ]; then
  echo "✖ HAP 过小（$SIZE 字节），疑似无效产物"
  exit 1
fi
# ZIP 魔数（HAP 是 zip 容器）
if [ "$(head -c 2 "$HAP")" != "PK" ]; then
  echo "✖ 非 ZIP 魔数，HAP 文件无效"
  exit 1
fi
# 容器内容检查（防改名伪装）
unzip -l "$HAP" | grep -E "module.json" > /dev/null || { echo "✖ HAP 缺少 module.json"; exit 1; }
unzip -l "$HAP" | grep -E "resources.index|pack.info" > /dev/null || { echo "✖ HAP 缺少资源清单"; exit 1; }
# CRC 全量校验
python3 - "$HAP" <<'PYEOF'
import sys, zipfile
zf = zipfile.ZipFile(sys.argv[1])
bad = zf.testzip()
if bad is not None:
    raise SystemExit('✖ CRC 校验失败: ' + bad)
names = zf.namelist()
print('HAP 容器条目数:', len(names))
for key in ('module.json',):
    assert any(n == key for n in names), '缺少 ' + key
print('✔ HAP 结构校验通过（ZIP 完整，含 module.json）')
PYEOF
echo "HAP_FILE=$HAP"
echo "HAP_SIZE=$SIZE"
echo "✔ HarmonyOS 真实编译成功：$HAP（$SIZE 字节，未签名 debug 包）"
