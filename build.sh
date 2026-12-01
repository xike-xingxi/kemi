#!/data/data/com.dsh.android/files/termux/usr/bin/bash
# 可密 一键构建脚本
set -e
cd "$(dirname "$0")"

# ---------------- 版本号 ----------------
# 只有 AndroidManifest.xml 里的 versionName 是「唯一真相源」。
# versionCode 由它自动算出来，不用手动维护两个数。
# （Manifest 里也写了一份当前 versionCode，是为了不用本脚本打包时
#   不会打出 code=1 的包；--bump 成功后脚本会把新 code 一并写回。）
#
# 算法规矩：major * 1000000 + minor * 10000 + patch * 100
#   1.0.0  -> 1000000
#   1.0.1  -> 1000100
#   1.0.10 -> 1001000
#   1.1.0  -> 1010000
#
# 每一位都 < 100 时 versionCode 严格单调递增（系统靠它判断是不是升级），
# 而且跟 versionName 一一对应，不会出现「名字改了码没改」的情况。
# 用法：
#   bash build.sh          按当前 versionName 构建
#   bash build.sh --bump   先把末位 +1 再构建（每次改动都应该用这个）
VERSION_NAME=$(grep -oP 'android:versionName="\K[^"]+' AndroidManifest.xml | head -1)
if [ -z "$VERSION_NAME" ]; then
  echo "!! 读不到 versionName"
  exit 1
fi

BUMP_PENDING=""
if [ "$1" = "--bump" ]; then
  B_MAJOR=$(echo "$VERSION_NAME" | cut -d. -f1)
  B_MINOR=$(echo "$VERSION_NAME" | cut -d. -f2)
  B_PATCH=$(echo "$VERSION_NAME" | cut -d. -f3)
  [ -z "$B_PATCH" ] && B_PATCH=0

  # 十进制递增，不是字符串拼接：
  #   1.0.1 -> 1.0.2 ... -> 1.0.9 -> 1.1.0 -> 1.1.1 ...
  # 末位到 9 就进次位，次位到 9 就进主位。
  B_PATCH=$(( B_PATCH + 1 ))
  if [ "$B_PATCH" -ge 10 ]; then
    B_PATCH=0
    B_MINOR=$(( B_MINOR + 1 ))
    if [ "$B_MINOR" -ge 10 ]; then
      B_MINOR=0
      B_MAJOR=$(( B_MAJOR + 1 ))
    fi
  fi

  # 先只算出来，**不写回 Manifest**。
  # 构建失败（编译错误之类）不该占掉一个版本号。
  BUMP_PENDING="$B_MAJOR.$B_MINOR.$B_PATCH"
  echo "版本 $VERSION_NAME -> $BUMP_PENDING（构建成功后才写入）"
  VERSION_NAME="$BUMP_PENDING"
fi

V_MAJOR=$(echo "$VERSION_NAME" | cut -d. -f1)
V_MINOR=$(echo "$VERSION_NAME" | cut -d. -f2)
V_PATCH=$(echo "$VERSION_NAME" | cut -d. -f3)
[ -z "$V_PATCH" ] && V_PATCH=0
# versionCode 必须严格单调递增，且能和十进制版本号对上：
#   1.0.0 -> 1000000
#   1.0.9 -> 1000900
#   1.1.0 -> 1010000     ← 比 1.0.9 大
#   1.9.9 -> 1090900
#   2.0.0 -> 2000000
# 公式：major * 1000000 + minor * 10000 + patch * 100（每一位 < 100 才成立）。
VERSION_CODE=$(( V_MAJOR * 1000000 + V_MINOR * 10000 + V_PATCH * 100 ))
echo "版本 $VERSION_NAME (code $VERSION_CODE)"

# ---- 路径 ----
# 两套布局都支持：
#   A. 本地开发（源码在一个大目录里，工具链和签名在外层）
#   B. 克隆下来的仓库（工具链在 ./toolchain，签名的 keystore 由你放好）
HERE="$(cd "$(dirname "$0")" && pwd)"

find_sdk() {
    for c in "$HERE/toolchain/android-35/android.jar" \
             "$HERE/../构建工具链/android-35/android.jar"; do
        [ -f "$c" ] && { echo "$c"; return; }
    done
    echo ""
}
SDK="$(find_sdk)"
if [ -z "$SDK" ]; then
    echo "找不到 android.jar。两个办法："
    echo "  A. 把 Android SDK 的 android.jar 放进 ./toolchain/android-35/"
    echo "  B. 设环境变量 ANDROID_JAR=/path/to/android.jar"
    exit 1
fi
[ -n "$ANDROID_JAR" ] && SDK="$ANDROID_JAR"

# 输出到仓库根
OUT_DIR="$HERE"

# 签名文件：**不要提交到仓库**。自己生成一个放在 ./keys/kemi.keystore，
# 或者直接改这里指向你的 keystore。仓库里的 .gitignore 已经挡住 keys/。
find_ks() {
    for c in "$HERE/keys/kemi.keystore" \
             "$HERE/../签名/kemi.keystore"; do
        [ -f "$c" ] && { echo "$c"; return; }
    done
    echo ""
}
KS="$(find_ks)"
if [ -z "$KS" ]; then
    echo "找不到签名用的 keystore。"
    echo "生成一个： keytool -genkeypair -keystore keys/kemi.keystore \\"
    echo "            -alias kemi -keyalg RSA -keysize 2048 -validity 10000"
    exit 1
fi
# 签名口令：只从环境变量 KSPASS 或仓库外的 ~/.kemi_pass（权限 600）读。
# **脚本里绝不写默认值**——口令进仓库等于把签名钥匙贴在门上。
if [ -z "$KSPASS" ] && [ -f "$HOME/.kemi_pass" ]; then
  KSPASS="$(head -n 1 "$HOME/.kemi_pass" | tr -d '\r\n')"
fi
if [ -z "$KSPASS" ]; then
  echo "缺签名口令，二选一："
  echo "  A. export KSPASS='你的口令'"
  echo "  B. 把口令写进 ~/.kemi_pass 并 chmod 600 ~/.kemi_pass"
  exit 1
fi

echo "=== 1/7 清理 ==="
rm -rf build/all-classes build/apk build/gen
mkdir -p build/all-classes build/apk build/gen

echo "=== 2/7 编译 Java ==="
javac -encoding UTF-8 -source 8 -target 8 -nowarn \
  -classpath "$SDK" -d build/all-classes \
  $(find src -name "*.java")

echo "=== 3/7 处理资源 ==="
aapt2 compile --dir res -o build/apk/res.zip
aapt2 link -I "$SDK" \
  --manifest AndroidManifest.xml \
  --java build/gen \
  --version-code "$VERSION_CODE" \
  --version-name "$VERSION_NAME" \
  --replace-version \
  -o build/apk/base.apk \
  build/apk/res.zip

echo "=== 4/7 编译 R.java ==="
javac -encoding UTF-8 -source 8 -target 8 -nowarn \
  -classpath "$SDK" -d build/all-classes \
  $(find build/gen -name "*.java")

echo "=== 5/7 生成 dex ==="
d8 --min-api 24 --output build/apk \
  $(find build/all-classes -name "*.class")

echo "=== 6/7 组装 APK ==="
cp build/apk/base.apk build/apk/unsigned.apk
(cd build/apk && zip -q -j unsigned.apk classes.dex)

echo "=== 7/7 签名 ==="
if [ ! -f "$KS" ]; then
  echo "!!! 找不到签名文件: $KS"
  echo "!!! 现在生成一个新的（签名会变，装了旧版必须先卸载）"
  mkdir -p "$(dirname "$KS")"
  keytool -genkeypair -keystore "$KS" -alias kemi \
    -keyalg RSA -keysize 2048 -validity 10000 \
    -storepass "$KSPASS" -keypass "$KSPASS" \
    -dname "CN=Kemi, OU=Kemi, O=Kemi, L=CN, ST=CN, C=CN" >/dev/null 2>&1
fi

apksigner sign \
  --ks "$KS" --ks-pass "pass:$KSPASS" --key-pass "pass:$KSPASS" \
  --ks-key-alias kemi --min-sdk-version 24 \
  --out build/apk/kemi.apk build/apk/unsigned.apk

apksigner verify build/apk/kemi.apk

mkdir -p "$OUT_DIR"
cp build/apk/kemi.apk "$OUT_DIR/可密.apk"
echo
# 构建真的成功了，这时候才把新版本号写回 Manifest
if [ -n "$BUMP_PENDING" ]; then
  OLD_NAME=$(grep -oP 'android:versionName="\K[^"]+' AndroidManifest.xml | head -1)
  sed -i "s|android:versionName=\"$OLD_NAME\"|android:versionName=\"$BUMP_PENDING\"|" AndroidManifest.xml
  # versionCode 也同步写回，保持 Manifest 里那份是真的（不用本脚本打包时不至于打出 code=1）
  sed -i "s|android:versionCode=\"[0-9]*\"|android:versionCode=\"$VERSION_CODE\"|" AndroidManifest.xml
  echo "版本号已提交: $OLD_NAME -> $BUMP_PENDING (code $VERSION_CODE)"
fi

echo "构建成功  v$VERSION_NAME (code $VERSION_CODE)"
echo "-> $OUT_DIR/可密.apk"
ls -lh "$OUT_DIR/可密.apk"
