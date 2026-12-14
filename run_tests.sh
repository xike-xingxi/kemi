#!/usr/bin/env bash
# 一键跑全部单测并汇总。纯 JVM 组不需要 Android；
# VaultStoreTest 用临时生成的最小 Context 桩编译纯 File 核心；
# PendingSaveTest/PendingTest 需要 org.json + android.jar，缺了明确报跳过。
set -u
cd "$(dirname "$0")"
JAVAC="${JAVA_HOME:+$JAVA_HOME/bin/}javac"
JAVA="${JAVA_HOME:+$JAVA_HOME/bin/}java"
command -v "$JAVAC" >/dev/null 2>&1 || { echo "找不到 javac（装 JDK 17+ 或设 JAVA_HOME）"; exit 1; }
OUT="$(mktemp -d)"
trap 'rm -rf "$OUT"' EXIT
TOTAL_PASS=0; TOTAL_FAIL=0; FAILED_CLASSES=""

run_class() {
  echo "--- $1 ---"
  LOG="$OUT/$1.log"
  if "$JAVA" -Dfile.encoding=UTF-8 -Dstdout.encoding=UTF-8 -Dstderr.encoding=UTF-8 -cp "$2" "com.kemi.vault.$1" 2>&1 | tee "$LOG"; then :; else FAILED_CLASSES="$FAILED_CLASSES $1"; fi
  LINE=$(grep '=====' "$LOG" | tail -1)
  [ -z "$LINE" ] && LINE=$(grep -E "^$1:" "$LOG" | tail -1)
  P=$(echo "$LINE" | grep -o '[0-9]\+' | head -1); F=$(echo "$LINE" | grep -o '[0-9]\+' | tail -1)
  TOTAL_PASS=$((TOTAL_PASS + ${P:-0})); TOTAL_FAIL=$((TOTAL_FAIL + ${F:-0}))
}

echo "== 编译纯 JVM 源码 =="
mapfile -t PURE_SRC < <(grep -rlL 'import android\|import org.json' src --include='*.java')
PURE_TESTS="CryptoTest VaultTest GenTest DomainTest QrTest TotpTest AutofillMatchTest PasteParserTest ExtraTest"
TEST_FILES=""
for t in $PURE_TESTS; do TEST_FILES="$TEST_FILES test/com/kemi/vault/$t.java"; done
"$JAVAC" -encoding UTF-8 -d "$OUT/classes" "${PURE_SRC[@]}" $TEST_FILES || exit 1
for t in $PURE_TESTS; do run_class "$t" "$OUT/classes"; done

echo "== VaultStore 纯 File 核心（最小 Context 桩）=="
mkdir -p "$OUT/stub/android/content"
cat > "$OUT/stub/android/content/Context.java" <<'EOF'
package android.content;
import java.io.File;
public class Context {
    public File getFilesDir() { return new File("."); }
}
EOF
if "$JAVAC" -encoding UTF-8 -cp "$OUT/classes" -d "$OUT/classes" \
    "$OUT/stub/android/content/Context.java" \
    src/com/kemi/vault/data/VaultStore.java \
    test/com/kemi/vault/VaultStoreTest.java; then
  run_class VaultStoreTest "$OUT/classes"
else
  echo "VaultStoreTest 编译失败"; FAILED_CLASSES="$FAILED_CLASSES VaultStoreTest"
fi

echo "== 需 org.json/android.jar 的测试 =="
ORG_JSON=""
for c in toolchain/org.json.jar toolchain/json.jar "${ORG_JSON_JAR:-}"; do
  [ -n "$c" ] && [ -f "$c" ] && ORG_JSON="$c" && break
done
ANDROID_JAR_FILE="${ANDROID_JAR:-toolchain/android-35/android.jar}"
if [ -n "$ORG_JSON" ] && [ -f "$ANDROID_JAR_FILE" ]; then
  mapfile -t ALL_SRC < <(find src -name '*.java')
  if "$JAVAC" -encoding UTF-8 -cp "$ANDROID_JAR_FILE:$ORG_JSON" -d "$OUT/all" \
      "${ALL_SRC[@]}" test/com/kemi/vault/PendingSaveTest.java test/com/kemi/vault/PendingTest.java; then
    run_class PendingSaveTest "$OUT/all:$ORG_JSON"
    run_class PendingTest "$OUT/all:$ORG_JSON"
  else
    echo "Pending 组编译失败"; FAILED_CLASSES="$FAILED_CLASSES Pending"
  fi
else
  echo "跳过 PendingSaveTest(7) + PendingTest(18)：缺 org.json jar 或 android.jar"
  echo "（把 org.json jar 放 toolchain/org.json.jar、android.jar 放 toolchain/android-35/ 后可跑）"
fi

echo
echo "===== 汇总：通过 $TOTAL_PASS / 失败 $TOTAL_FAIL ====="
if [ -n "$FAILED_CLASSES" ] || [ "$TOTAL_FAIL" -gt 0 ]; then
  echo "失败类：$FAILED_CLASSES"; exit 1
fi
