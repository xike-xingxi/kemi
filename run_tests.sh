#!/usr/bin/env bash
# 一键跑全部单测并汇总。纯 JVM 组不需要 Android；
# VaultStoreTest 用临时生成的最小 Context 桩编译纯 File 核心；
# PendingSaveTest/PendingTest 需要 org.json + android.jar，缺了明确报跳过。
#
# 星语 D1/D2 补修（测试门禁两道漏洞）：
#   - 测试类崩溃/非零退出/没有汇总行，一律判失败、脚本非零退出
#     （旧版管道接 tee 没开 pipefail，崩溃记 0/0 还 exit 0）。
#   - Pending 组因缺依赖跳过时，汇总明示跳过项数与缺什么；
#     KEMI_REQUIRE_FULL_TESTS=1 时跳过即非零退出（build.sh 出包
#     默认带这个门，确需跳过用 KEMI_ALLOW_SKIP_TESTS=1 放行）。
set -u
cd "$(dirname "$0")"
JAVAC="${JAVA_HOME:+$JAVA_HOME/bin/}javac"
JAVA="${JAVA_HOME:+$JAVA_HOME/bin/}java"
command -v "$JAVAC" >/dev/null 2>&1 || { echo "找不到 javac（装 JDK 17+ 或设 JAVA_HOME）"; exit 1; }
OUT="$(mktemp -d)"
trap 'rm -rf "$OUT"' EXIT
TOTAL_PASS=0; TOTAL_FAIL=0; FAILED_CLASSES=""
SKIPPED_COUNT=0; SKIPPED_WHAT=""

run_class() {
  echo "--- $1 ---"
  LOG="$OUT/$1.log"
  "$JAVA" -Dfile.encoding=UTF-8 -Dstdout.encoding=UTF-8 -Dstderr.encoding=UTF-8 -cp "$2" "com.kemi.vault.$1" 2>&1 | tee "$LOG"
  RC=${PIPESTATUS[0]}
  LINE=$(grep '=====' "$LOG" | tail -1)
  [ -z "$LINE" ] && LINE=$(grep -E "^$1:" "$LOG" | tail -1)
  P=$(echo "$LINE" | grep -o '[0-9]\+' | head -1); F=$(echo "$LINE" | grep -o '[0-9]\+' | tail -1)
  TOTAL_PASS=$((TOTAL_PASS + ${P:-0})); TOTAL_FAIL=$((TOTAL_FAIL + ${F:-0}))
  if [ "$RC" -ne 0 ]; then
    echo "!! $1 退出码 $RC（崩溃或断言失败），判失败"
    FAILED_CLASSES="$FAILED_CLASSES $1"
  elif [ -z "$LINE" ]; then
    echo "!! $1 没有汇总行（跑一半没了？），判失败"
    FAILED_CLASSES="$FAILED_CLASSES $1"
  elif [ "${F:-0}" -gt 0 ]; then
    FAILED_CLASSES="$FAILED_CLASSES $1"
  elif [ "$(( ${P:-0} + ${F:-0} ))" -eq 0 ]; then
    echo "!! $1 汇总 0 项，等于没跑，判失败"
    FAILED_CLASSES="$FAILED_CLASSES $1"
  fi
}

# 星D9：测试名单自动发现断言——test 目录新增 *Test.java
# 忘加名单会漏跑，名单外/名单内对不上直接判失败。
# 辅助类（非 *Test）不在断言范围。
KNOWN_TESTS="LinkedAccountsTest NavGeometryTest NavAnimStateTest HealthCheckTest CryptoTest VaultTest GenTest DomainTest QrTest TotpTest AutofillMatchTest PasteParserTest ExtraTest V3Test XingyuFixTest VaultStoreTest PendingSaveTest PendingTest"
for f in test/com/kemi/vault/*Test.java; do
  t=$(basename "$f" .java)
  case " $KNOWN_TESTS " in
    *" $t "*) ;;
    *) echo "!! 新测试类 $t 没加进 run_tests.sh 名单，漏跑风险，判失败"
       echo "   把它加进 PURE_TESTS 或对应组，并更新 KNOWN_TESTS"
       exit 1 ;;
  esac
done
for t in $KNOWN_TESTS; do
  [ -f "test/com/kemi/vault/$t.java" ] || {
    echo "!! 名单里的 $t 文件不存在，判失败"; exit 1; }
done

echo "== 编译纯 JVM 源码 =="
mapfile -t PURE_SRC < <(grep -rlL 'import android\|import org.json' src --include='*.java')
PURE_TESTS="LinkedAccountsTest NavGeometryTest NavAnimStateTest HealthCheckTest CryptoTest VaultTest GenTest DomainTest QrTest TotpTest AutofillMatchTest PasteParserTest ExtraTest V3Test XingyuFixTest"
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
  MISSING=""
  [ -z "$ORG_JSON" ] && MISSING="$MISSING org.json jar（放 toolchain/org.json.jar 或设 ORG_JSON_JAR）"
  [ ! -f "$ANDROID_JAR_FILE" ] && MISSING="$MISSING android.jar（放 toolchain/android-35/android.jar 或设 ANDROID_JAR）"
  # 跳过数动态数：check( 出现次数减定义行，避免硬编码漂移
  PS_N=$(( $(grep -c 'check(' test/com/kemi/vault/PendingSaveTest.java) - 1 ))
  PT_N=$(( $(grep -c 'check(' test/com/kemi/vault/PendingTest.java) - 1 ))
  SKIPPED_COUNT=$(( PS_N + PT_N ))
  SKIPPED_WHAT="PendingSaveTest($PS_N) + PendingTest($PT_N)，缺：$MISSING"
  echo "跳过 $SKIPPED_WHAT"
fi

echo
if [ "$SKIPPED_COUNT" -gt 0 ]; then
  echo "===== 汇总：通过 $TOTAL_PASS / 失败 $TOTAL_FAIL / 跳过 $SKIPPED_COUNT（$SKIPPED_WHAT）====="
else
  echo "===== 汇总：通过 $TOTAL_PASS / 失败 $TOTAL_FAIL / 跳过 0 ====="
fi
if [ -n "$FAILED_CLASSES" ] || [ "$TOTAL_FAIL" -gt 0 ]; then
  echo "失败类：$FAILED_CLASSES"; exit 1
fi
if [ "$SKIPPED_COUNT" -gt 0 ] && [ "${KEMI_REQUIRE_FULL_TESTS:-}" = "1" ]; then
  echo "!! 有 $SKIPPED_COUNT 项测试因缺依赖被跳过，KEMI_REQUIRE_FULL_TESTS=1 要求跑全，判失败"
  echo "   补依赖：$SKIPPED_WHAT"
  echo "   确需跳过：KEMI_ALLOW_SKIP_TESTS=1 bash build.sh（出包时显式放行）"
  exit 2
fi
