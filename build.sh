#!/bin/sh
set -e
cd "$(dirname "$0")"
SDK=/root/android-sdk
BT=$SDK/build-tools/34.0.0
PLAT=$SDK/platforms/android-34/android.jar
Q="qemu-x86_64-static -L /root/x86root"

rm -rf build && mkdir -p build/gen build/classes build/dex

# 平台凭据从本地 .local_secrets 或环境变量注入，不写入源码
if [ -f .local_secrets ]; then . ./.local_secrets; fi
: "${AUTH_PUBKEY:?缺少 AUTH_PUBKEY：请设置环境变量或 .local_secrets}"
: "${ELEC_SIGN_KEY:=phAPI}"
if [ -z "${API_BASE:-}" ] && [ -z "${AUTH_BASIC_U:-}" ]; then
  echo "缺少 API_BASE 或 AUTH_BASIC_U：公开版请设置后端 API_BASE，本地直连请设置 AUTH_BASIC_U" >&2
  exit 1
fi
mkdir -p build/gen/com/ylzy/autosign
cat > build/gen/com/ylzy/autosign/Secrets.java <<JAVA
package com.ylzy.autosign;

final class Secrets {
    static final String API_BASE = "${API_BASE:-}";
    static final String BASIC_U = "${AUTH_BASIC_U:-}";
    static final String PUBKEY = "$AUTH_PUBKEY";
    static final String ELEC_KEY = "$ELEC_SIGN_KEY";
}
JAVA

echo "[1/6] 编译资源"
$Q $BT/aapt2 compile --dir res -o build/res.zip

echo "[2/6] 链接资源 + 生成 R.java"
$Q $BT/aapt2 link -o build/base.apk -I $PLAT \
  -A assets --manifest AndroidManifest.xml -R build/res.zip \
  --java build/gen --min-sdk-version 24 --target-sdk-version 34 --auto-add-overlay

echo "[2.5/6] 编译 Kotlin（dsh-go 桌宠源码）"
KOTLINC=/root/workspace/tools/kotlin/kotlinc/bin/kotlinc
$KOTLINC kotlin/PetWheelGeometry.kt kotlin/PetMenuView.kt kotlin/Support.kt kotlin/PetDshMenu.kt \
  -cp "$PLAT" -d build/classes 2>&1 | grep -vE 'warning:|^\s*\^|^\s*$' || true

echo "[3/6] 编译 Java"
CP="$PLAT:build/classes:$(ls libs/*.jar 2>/dev/null | tr '\n' ':')"
if ! javac -source 8 -target 8 -classpath "$CP" -encoding UTF-8 \
  -d build/classes $(find src build/gen -name '*.java') > build/javac.log 2>&1; then
  cat build/javac.log
  echo 'Java 编译失败' >&2
  exit 1
fi
grep -vE 'bootstrap class path|deprecat|unchecked|Note:' build/javac.log || true
test -f build/classes/com/ylzy/autosign/MainActivity.class || { echo 'Java 编译失败'; exit 1; }

echo "[4/6] dex"
java -cp $BT/lib/d8.jar com.android.tools.r8.D8 --lib $PLAT --min-api 24 \
  --output build/dex $(find build/classes -name '*.class') $(ls libs/*.jar 2>/dev/null)
(cd build/dex && zip -q -u ../base.apk classes.dex)

echo "[5/6] zipalign"
$Q $BT/zipalign -f 4 build/base.apk build/aligned.apk

echo "[6/6] 签名"
if [ -n "${KEMAO_KS_PASS:-}" ]; then
  KSPASS="$KEMAO_KS_PASS"
elif [ -f .keystore_pass ]; then
  KSPASS="$(cat .keystore_pass)"
else
  echo "缺少签名口令：请设置环境变量 KEMAO_KS_PASS 或创建 .keystore_pass 文件" >&2
  exit 1
fi
java -jar $BT/lib/apksigner.jar sign --ks huahuikuxie.keystore --ks-pass "pass:$KSPASS" \
  --key-pass "pass:$KSPASS" --out ylzy-autosign.apk build/aligned.apk

echo "完成: $(pwd)/ylzy-autosign.apk"
ls -lh ylzy-autosign.apk
