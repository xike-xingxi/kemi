#!/usr/bin/env bash
# 可密 一键构建脚本（Termux 上用 bash build.sh 调用亦可）
# 依赖：JDK 17+、android.jar、aapt2、d8、apksigner、zip；zipalign 有则用。
# 需 GNU grep/sed（Linux/Termux）。
set -eu
cd "$(dirname "$0")"
MIN_SDK=24

# ---- 参数 ----
BUMP=0
for arg in "$@"; do
  case "$arg" in
    --bump) BUMP=1 ;;
    *) echo "!! 不认识的参数：$arg（只支持 --bump）"; exit 1 ;;
  esac
done

# ---- 工具链预检（B2：先查齐再动手，别清了 build 才爆）----
for tool in javac aapt2 d8 apksigner zip grep sed; do
  command -v "$tool" >/dev/null 2>&1 || { echo "!! 缺工具：$tool，先装好再构建"; exit 1; }
done
HAS_ZIPALIGN=0
command -v zipalign >/dev/null 2>&1 && HAS_ZIPALIGN=1

# ---------------- 版本号 ----------------
# AndroidManifest.xml 的 versionName 是唯一真相源。
# versionCode = major*1000000 + minor*10000 + patch*100（每位 <100）。
VERSION_NAME=$(grep -oP 'android:versionName="\K[^"]+' AndroidManifest.xml | head -1)
[ -n "$VERSION_NAME" ] || { echo "!! 读不到 versionName"; exit 1; }

BUMP_PENDING=""
if [ "$BUMP" = "1" ]; then
  B_MAJOR=$(echo "$VERSION_NAME" | cut -d. -f1)
  B_MINOR=$(echo "$VERSION_NAME" | cut -d. -f2)
  B_PATCH=$(echo "$VERSION_NAME" | cut -d. -f3)
  [ -z "$B_PATCH" ] && B_PATCH=0
  B_PATCH=$(( B_PATCH + 1 ))
  if [ "$B_PATCH" -ge 10 ]; then
    B_PATCH=0; B_MINOR=$(( B_MINOR + 1 ))
    if [ "$B_MINOR" -ge 10 ]; then B_MINOR=0; B_MAJOR=$(( B_MAJOR + 1 )); fi
  fi
  BUMP_PENDING="$B_MAJOR.$B_MINOR.$B_PATCH"
  echo "版本 $VERSION_NAME -> $BUMP_PENDING（构建成功后才写入）"
  VERSION_NAME="$BUMP_PENDING"
fi

V_MAJOR=$(echo "$VERSION_NAME" | cut -d. -f1)
V_MINOR=$(echo "$VERSION_NAME" | cut -d. -f2)
V_PATCH=$(echo "$VERSION_NAME" | cut -d. -f3)
[ -z "$V_PATCH" ] && V_PATCH=0
for part in "$V_MAJOR" "$V_MINOR" "$V_PATCH"; do
  case "$part" in ''|*[!0-9]*) echo "!! 版本号每段必须是数字：$VERSION_NAME"; exit 1;; esac
  if [ "$part" -ge 100 ]; then echo "!! 版本号每段必须 <100：$VERSION_NAME"; exit 1; fi
done
VERSION_CODE=$(( V_MAJOR * 1000000 + V_MINOR * 10000 + V_PATCH * 100 ))
echo "版本 $VERSION_NAME (code $VERSION_CODE)"

# Manifest minSdk 与脚本单一来源比对（B8）
MANIFEST_MIN=$(grep -oP 'android:minSdkVersion="\K[0-9]+' AndroidManifest.xml | head -1 || true)
if [ -n "$MANIFEST_MIN" ] && [ "$MANIFEST_MIN" != "$MIN_SDK" ]; then
  echo "!! Manifest minSdk=$MANIFEST_MIN 与 build.sh MIN_SDK=$MIN_SDK 不一致"
  exit 1
fi

HERE="$(cd "$(dirname "$0")" && pwd)"
find_sdk() {
    for c in "$HERE/toolchain/android-35/android.jar" \
             "$HERE/../构建工具链/android-35/android.jar"; do
        [ -f "$c" ] && { echo "$c"; return; }
    done
    echo ""
}
# B1：ANDROID_JAR 优先，在判空之前应用
SDK="${ANDROID_JAR:-}"
[ -z "$SDK" ] && SDK="$(find_sdk)"
if [ -z "$SDK" ] || [ ! -f "$SDK" ]; then
    echo "找不到 android.jar。两个办法："
    echo "  A. 把 Android SDK 的 android.jar 放进 ./toolchain/android-35/"
    echo "  B. 设环境变量 ANDROID_JAR=/path/to/android.jar"
    exit 1
fi

OUT_DIR="$HERE"
find_ks() {
    for c in "$HERE/keys/kemi.keystore" \
             "$HERE/../签名/kemi.keystore"; do
        [ -f "$c" ] && { echo "$c"; return; }
    done
    echo ""
}
KS="$(find_ks)"
if [ -z "$KS" ]; then
    echo "找不到签名用的 keystore（不会自动生成新钥匙，免得签出装不上的包）。"
    echo "生成一个： keytool -genkeypair -keystore keys/kemi.keystore \\"
    echo "            -alias kemi -keyalg RSA -keysize 2048 -validity 10000"
    exit 1
fi
if [ -z "${KSPASS:-}" ] && [ -f "$HOME/.kemi_pass" ]; then
  # B4：口令文件权限必须 600
  PERM=$(stat -c %a "$HOME/.kemi_pass" 2>/dev/null || stat -f %Lp "$HOME/.kemi_pass" 2>/dev/null || echo "")
  if [ -n "$PERM" ] && [ "$PERM" != "600" ]; then
    echo "!! ~/.kemi_pass 权限是 $PERM，必须 chmod 600 ~/.kemi_pass"
    exit 1
  fi
  KSPASS="$(head -n 1 "$HOME/.kemi_pass" | tr -d '\r\n')"
fi
if [ -z "${KSPASS:-}" ]; then
  echo "缺签名口令，二选一："
  echo "  A. export KSPASS='你的口令'"
  echo "  B. 把口令写进 ~/.kemi_pass 并 chmod 600 ~/.kemi_pass"
  exit 1
fi
export KSPASS

# B7：旧产物先改名，失败不冒充新包
if [ -f "$OUT_DIR/可密.apk" ]; then mv "$OUT_DIR/可密.apk" "$OUT_DIR/可密.apk.prev"; fi

# B17：出包前跑单测。星语 D2 补修：Pending 组因缺依赖被跳过时
# 默认拦下出包（旧版跳过 41 项还照常签名），确需跳过须显式
# KEMI_ALLOW_SKIP_TESTS=1 放行并打印醒目警告。KEMI_SKIP_TESTS=1
# 是旧的全跳开关，保留但同样醒目警告，不许静默。
if [ "${KEMI_SKIP_TESTS:-}" = "1" ]; then
  echo "!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!"
  echo "!! 警告：KEMI_SKIP_TESTS=1，本次出包完全没跑单元测试  !!"
  echo "!! 这个包未经测试验证，确认要发再继续                  !!"
  echo "!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!"
elif [ -f run_tests.sh ]; then
  echo "=== 0/7 单元测试 ==="
  if [ "${KEMI_ALLOW_SKIP_TESTS:-}" = "1" ]; then
    echo "!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!"
    echo "!! 警告：KEMI_ALLOW_SKIP_TESTS=1，允许缺依赖时跳过    !!"
    echo "!! 部分测试（Pending 组）。被跳过的项数见下方汇总，    !!"
    echo "!! 这个包不是全量验证过的，确认要发再继续              !!"
    echo "!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!"
    bash run_tests.sh
  else
    if ! KEMI_REQUIRE_FULL_TESTS=1 bash run_tests.sh; then
      echo "!! 单元测试没跑全或有失败，出包拦下（见上方汇总）。"
      echo "   两条路："
      echo "   A. 补齐依赖后重跑：org.json jar 放 toolchain/org.json.jar"
      echo "      （或 ORG_JSON_JAR=路径）、android.jar 放"
      echo "      toolchain/android-35/android.jar（或 ANDROID_JAR=路径）"
      echo "   B. 确需跳过被缺依赖挡住的测试："
      echo "      KEMI_ALLOW_SKIP_TESTS=1 bash build.sh"
      exit 1
    fi
  fi
fi

echo "=== 1/7 清理 ==="
rm -rf build/all-classes build/apk build/gen
mkdir -p build/all-classes build/apk build/gen

echo "=== 2/7 处理资源（先生成 R.java）==="
aapt2 compile --dir res -o build/apk/res.zip
aapt2 link -I "$SDK" \
  --manifest AndroidManifest.xml \
  --java build/gen \
  --version-code "$VERSION_CODE" \
  --version-name "$VERSION_NAME" \
  --replace-version \
  -o build/apk/base.apk \
  build/apk/res.zip

echo "=== 3/7 编译 Java ==="
# B3 数组传文件列表，路径带空格不碎；B9 bootclasspath 按 android.jar 校验核心 API
mapfile -d '' JAVA_FILES < <(find src build/gen -name '*.java' -print0)
javac -encoding UTF-8 -source 8 -target 8 \
  -bootclasspath "$SDK" -classpath "$SDK" -d build/all-classes \
  "${JAVA_FILES[@]}"

echo "=== 4/7 生成 dex ==="
mapfile -d '' CLASS_FILES < <(find build/all-classes -name '*.class' -print0)
d8 --min-api "$MIN_SDK" --output build/apk "${CLASS_FILES[@]}"

echo "=== 5/7 组装 APK ==="
cp build/apk/base.apk build/apk/unsigned.apk
(cd build/apk && zip -q -0 -j unsigned.apk classes.dex)

echo "=== 6/7 对齐 ==="
if [ "$HAS_ZIPALIGN" = "1" ]; then
  zipalign -f -p 4 build/apk/unsigned.apk build/apk/aligned.apk
  mv build/apk/aligned.apk build/apk/unsigned.apk
  zipalign -c 4 build/apk/unsigned.apk
else
  echo "!! 没找到 zipalign，跳过对齐（APK 能装但启动多一层拷贝，建议装 build-tools）"
fi

echo "=== 7/7 签名 ==="
# B4：口令走环境变量，不进 argv
apksigner sign \
  --ks "$KS" --ks-pass env:KSPASS --key-pass env:KSPASS \
  --ks-key-alias kemi --min-sdk-version "$MIN_SDK" \
  --out build/apk/kemi.apk build/apk/unsigned.apk
apksigner verify --print-certs build/apk/kemi.apk
if command -v aapt2 >/dev/null 2>&1; then
  BADGING=$(aapt2 dump badging build/apk/kemi.apk | head -1 || true)
  echo "badging: $BADGING"
  case "$BADGING" in
    *"versionCode='$VERSION_CODE'"*"versionName='$VERSION_NAME'"*) ;;
    *) echo "!! 产物版本与预期不一致"; exit 1 ;;
  esac
fi

mkdir -p "$OUT_DIR"
cp build/apk/kemi.apk "$OUT_DIR/可密-$VERSION_NAME.apk"
cp build/apk/kemi.apk "$OUT_DIR/可密.apk"
rm -f "$OUT_DIR/可密.apk.prev"
if [ -n "$BUMP_PENDING" ]; then
  OLD_NAME=$(grep -oP 'android:versionName="\K[^"]+' AndroidManifest.xml | head -1)
  sed -i "s|android:versionName=\"$OLD_NAME\"|android:versionName=\"$BUMP_PENDING\"|" AndroidManifest.xml
  sed -i "s|android:versionCode=\"[0-9]*\"|android:versionCode=\"$VERSION_CODE\"|" AndroidManifest.xml
  sed -i "s|当前版本：\*\*[^*]*\*\*|当前版本：**$BUMP_PENDING**|" README.md || true
  echo "版本号已提交: $OLD_NAME -> $BUMP_PENDING (code $VERSION_CODE)"
fi

echo "构建成功  v$VERSION_NAME (code $VERSION_CODE)"
echo "-> $OUT_DIR/可密-$VERSION_NAME.apk"
ls -lh "$OUT_DIR/可密-$VERSION_NAME.apk"
if command -v sha256sum >/dev/null 2>&1; then sha256sum "$OUT_DIR/可密-$VERSION_NAME.apk"; fi
