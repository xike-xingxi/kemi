#!/usr/bin/env bash
# 可密 一键构建脚本（Termux 上用 bash build.sh 调用亦可）
# 出包环境：JDK 17 LTS + android-35 的 android.jar +
# build-tools 35.0.1（aapt2/d8/zipalign/apksigner）+ org.json jar
# （单测 Pending 组用）。keystore/口令只在最后签名步需要。
#   bash build.sh                  全链出正式签名包
#   bash build.sh --unsigned-check 只跑到未签名检查（不可发布）
#   bash build.sh --bump           成功后 patch+1 写回版本号
# 需 GNU grep/sed（Linux/Termux）。
#
# 星D3 R8 评估结论（不引）：手写构建链没有 AGP 托管 R8，
# 混淆/收缩的收益（包体积）抵不过反射/序列化类名被改的
# 风险与维护成本；d8 --release 去调试信息已做。图标体积
# 属待议星P7，不在本批。
# 星D6 NewApi 残留：bootclasspath 是 API35，javac 不做
# NewApi 检查——新 API 必须 SDK_INT 门控 + 代码审查，
# 修通 build.sh 不等于有 API 兼容保障，真机验收覆盖。
set -eu
cd "$(dirname "$0")"
MIN_SDK=24

# ---- 参数 ----
BUMP=0
UNSIGNED_CHECK=0
for arg in "$@"; do
  case "$arg" in
    --bump) BUMP=1 ;;
    --unsigned-check) UNSIGNED_CHECK=1 ;;
    *) echo "!! 不认识的参数：$arg（只支持 --bump / --unsigned-check）"; exit 1 ;;
  esac
done
if [ "$BUMP" = "1" ] && [ "$UNSIGNED_CHECK" = "1" ]; then
  echo "!! --bump 与 --unsigned-check 不能同传（检查模式不改版本号）"
  exit 1
fi

# ---- 工具链预检（签名工具/钥匙后移，星D4/D5）----
# zipalign 改必需：旧版缺失只警告照常成功，未对齐包混进发布。
for tool in javac aapt2 d8 zip grep sed zipalign; do
  command -v "$tool" >/dev/null 2>&1 || {
    echo "!! 缺工具：$tool"
    echo "   装 Android build-tools 35.0.1 并把它的目录加进 PATH"
    echo "   （aapt2/d8/zipalign/apksigner 都在里面）"
    exit 1
  }
done
# org.json 在不在提前说清（Pending 组单测要用，缺了出包门会拦）
if [ -n "${ORG_JSON_JAR:-}" ] && [ -f "$ORG_JSON_JAR" ]; then
  echo "org.json: $ORG_JSON_JAR"
elif [ -f toolchain/org.json.jar ]; then
  echo "org.json: toolchain/org.json.jar"
else
  echo "org.json: 未找到（Pending 组单测会被跳过，出包门默认拦下；"
  echo "          放 toolchain/org.json.jar 或设 ORG_JSON_JAR=路径）"
fi

# ---------------- 版本号 ----------------
# AndroidManifest.xml 的 versionName 是唯一真相源。
# versionCode = major*1000000 + minor*10000 + patch*100（每位 <100）。
VERSION_NAME=$(grep -oP 'android:versionName="\K[^"]+' AndroidManifest.xml | head -1)
[ -n "$VERSION_NAME" ] || { echo "!! 读不到 versionName"; exit 1; }
MANIFEST_CODE=$(grep -oP 'android:versionCode="\K[0-9]+' AndroidManifest.xml | head -1 || true)

version_code_of() {
  local n="$1" a b c
  a=$(echo "$n" | cut -d. -f1); b=$(echo "$n" | cut -d. -f2); c=$(echo "$n" | cut -d. -f3)
  [ -z "$c" ] && c=0
  echo $(( a * 1000000 + b * 10000 + c * 100 ))
}
# 星D6：Manifest versionCode 必须与公式一致，漂移即停
# （aapt2 --replace-version 覆盖不回写，漂移会静默留存）
if [ -n "$MANIFEST_CODE" ]; then
  EXPECT_CODE=$(version_code_of "$VERSION_NAME")
  if [ "$MANIFEST_CODE" != "$EXPECT_CODE" ]; then
    echo "!! Manifest versionCode=$MANIFEST_CODE 与公式 $EXPECT_CODE"
    echo "   （versionName=$VERSION_NAME）不一致，先修 Manifest 再构建"
    exit 1
  fi
fi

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

# B17：出包前跑单测。星语 D2 补修：Pending 组因缺依赖被跳过时
# 默认拦下出包（旧版跳过 41 项还照常签名），确需跳过须显式
# KEMI_ALLOW_SKIP_TESTS=1 放行并打印醒目警告。KEMI_SKIP_TESTS=1
# 是旧的全跳开关，保留但同样醒目警告，不许静默。
# 签名口令此时还没读进来，单测子进程拿不到口令（星B3 诊断）。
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

# core-lambda-stubs：javac -source 8 生成 lambda 需要
# LambdaMetafactory 类在 bootclasspath 上，android.jar 里没有
# （运行时由 ART/d8 脱糖处理）。旧版缺它必 exit 3。
# 查找顺序：环境变量 -> android.jar 同目录 -> toolchain/ ->
# d8 同目录；都找不到就现场生成等价 stub（只给 javac 看，
# 守卫防它进 dex）。
find_stub() {
    if [ -n "${CORE_LAMBDA_STUBS_JAR:-}" ] && [ -f "$CORE_LAMBDA_STUBS_JAR" ]; then
        echo "$CORE_LAMBDA_STUBS_JAR"; return
    fi
    local sdk_dir d8_path d8_dir
    sdk_dir="$(dirname "$SDK")"
    d8_path="$(command -v d8 || true)"
    d8_dir=""
    [ -n "$d8_path" ] && d8_dir="$(dirname "$(readlink -f "$d8_path")")"
    for c in "$sdk_dir/core-lambda-stubs.jar" \
             "$HERE/toolchain/core-lambda-stubs.jar" \
             "$d8_dir/core-lambda-stubs.jar"; do
        [ -n "$c" ] && [ -f "$c" ] && { echo "$c"; return; }
    done
    echo ""
}
STUB_JAR="$(find_stub)"
if [ -n "$STUB_JAR" ]; then
  echo "core-lambda-stubs: $STUB_JAR"
  BOOT_CP="$SDK:$STUB_JAR"
else
  echo "core-lambda-stubs: 未找到，现场生成等价 stub（只给 javac 看）"
  mkdir -p build/lambda-stub-src/java/lang/invoke build/lambda-stub-classes
  cat > build/lambda-stub-src/java/lang/invoke/LambdaMetafactory.java <<'EOF'
package java.lang.invoke;
public class LambdaMetafactory {
    public static CallSite metafactory(MethodHandles.Lookup caller,
            String invokedName, MethodType invokedType,
            MethodType samMethodType, MethodHandle implMethod,
            MethodType instantiatedMethodType)
            throws LambdaConversionException {
        throw new LambdaConversionException("stub");
    }
    public static CallSite altMetafactory(MethodHandles.Lookup caller,
            String invokedName, MethodType invokedType, Object... args)
            throws LambdaConversionException {
        throw new LambdaConversionException("stub");
    }
}
EOF
  cat > build/lambda-stub-src/java/lang/invoke/SerializedLambda.java <<'EOF'
package java.lang.invoke;
import java.io.Serializable;
public final class SerializedLambda implements Serializable {
    private static final long serialVersionUID = 8025925345765570181L;
    private final Class<?> capturingClass;
    private final String functionalInterfaceClass;
    private final String functionalInterfaceMethodName;
    private final String functionalInterfaceMethodSignature;
    private final String implClass;
    private final String implMethodName;
    private final String implMethodSignature;
    private final int implMethodKind;
    private final String instantiatedMethodType;
    private final Object[] capturedArgs;
    public SerializedLambda(Class<?> capturingClass,
            String functionalInterfaceClass,
            String functionalInterfaceMethodName,
            String functionalInterfaceMethodSignature,
            int implMethodKind, String implClass,
            String implMethodName, String implMethodSignature,
            String instantiatedMethodType, Object[] capturedArgs) {
        this.capturingClass = capturingClass;
        this.functionalInterfaceClass = functionalInterfaceClass;
        this.functionalInterfaceMethodName = functionalInterfaceMethodName;
        this.functionalInterfaceMethodSignature = functionalInterfaceMethodSignature;
        this.implMethodKind = implMethodKind;
        this.implClass = implClass;
        this.implMethodName = implMethodName;
        this.implMethodSignature = implMethodSignature;
        this.instantiatedMethodType = instantiatedMethodType;
        this.capturedArgs = capturedArgs;
    }
    public Class<?> getCapturingClass() { return capturingClass; }
    public String getFunctionalInterfaceClass() { return functionalInterfaceClass; }
    public String getFunctionalInterfaceMethodName() { return functionalInterfaceMethodName; }
    public String getFunctionalInterfaceMethodSignature() { return functionalInterfaceMethodSignature; }
    public String getImplClass() { return implClass; }
    public String getImplMethodName() { return implMethodName; }
    public String getImplMethodSignature() { return implMethodSignature; }
    public int getImplMethodKind() { return implMethodKind; }
    public String getInstantiatedMethodType() { return instantiatedMethodType; }
    public int getCapturedArgCount() { return capturedArgs.length; }
    public Object getCapturedArg(int i) { return capturedArgs[i]; }
    private Object readResolve() { return this; }
}
EOF
  # java.lang.invoke 是 java.base 的包，普通编译会被模块
  # 系统拦下，必须 --patch-module 才能生成等价 stub
  javac -encoding UTF-8 --patch-module java.base=build/lambda-stub-src \
    -d build/lambda-stub-classes \
    build/lambda-stub-src/java/lang/invoke/LambdaMetafactory.java \
    build/lambda-stub-src/java/lang/invoke/SerializedLambda.java
  BOOT_CP="$SDK:build/lambda-stub-classes"
fi

echo "=== 3/7 编译 Java ==="
# B3 数组传文件列表，路径带空格不碎；B9 bootclasspath 按 android.jar 校验核心 API
mapfile -d '' JAVA_FILES < <(find src build/gen -name '*.java' -print0)
javac -encoding UTF-8 -source 8 -target 8 \
  -bootclasspath "$BOOT_CP" -classpath "$SDK" -d build/all-classes \
  "${JAVA_FILES[@]}"
# 守卫：lambda stub 绝不许进 all-classes/dex
if find build/all-classes -path '*java/lang/invoke*' -name '*.class' | grep -q .; then
  echo "!! lambda stub 混进了编译产物，停下排查"
  exit 1
fi

echo "=== 4/7 生成 dex ==="
mapfile -d '' CLASS_FILES < <(find build/all-classes -name '*.class' -print0)
# --lib 给 d8 完整类层级做脱糖/校验；--release 去调试信息（星D3）
d8 --min-api "$MIN_SDK" --lib "$SDK" --release \
  --output build/apk "${CLASS_FILES[@]}"

echo "=== 5/7 组装 APK ==="
cp build/apk/base.apk build/apk/unsigned.apk
(cd build/apk && zip -q -0 -j unsigned.apk classes.dex)

echo "=== 6/7 对齐 ==="
zipalign -f -p 4 build/apk/unsigned.apk build/apk/aligned.apk
mv build/apk/aligned.apk build/apk/unsigned.apk
zipalign -c 4 build/apk/unsigned.apk

if [ "$UNSIGNED_CHECK" = "1" ]; then
  echo "未签名检查通过：build/apk/unsigned.apk（不可安装/不可发布）"
  if command -v sha256sum >/dev/null 2>&1; then
    sha256sum build/apk/unsigned.apk
  fi
  exit 0
fi

echo "=== 7/7 签名 ==="
# 签名检查后移到这一步（星D4/D5）：缺 keystore/口令/apksigner
# 时 0-6 步已跑完，未签名产物在 build/apk/unsigned.apk，
# 旧正式包原样不动，绝不拿 unsigned 冒充正式包。
find_ks() {
    for c in "$HERE/keys/kemi.keystore" \
             "$HERE/../签名/kemi.keystore"; do
        [ -f "$c" ] && { echo "$c"; return; }
    done
    echo ""
}
KS="$(find_ks)"
SIGN_MISSING=""
command -v apksigner >/dev/null 2>&1 || SIGN_MISSING="$SIGN_MISSING apksigner（装 build-tools 35.0.1 并加进 PATH）"
[ -z "$KS" ] && SIGN_MISSING="$SIGN_MISSING keystore（放 keys/kemi.keystore；不会自动生成新钥匙，免得签出装不上的包）"
if [ -z "${KSPASS:-}" ] && [ -f "$HOME/.kemi_pass" ]; then
  # B4：口令文件权限必须 600
  PERM=$(stat -c %a "$HOME/.kemi_pass" 2>/dev/null || stat -f %Lp "$HOME/.kemi_pass" 2>/dev/null || echo "")
  if [ -n "$PERM" ] && [ "$PERM" != "600" ]; then
    echo "!! ~/.kemi_pass 权限是 $PERM，必须 chmod 600 ~/.kemi_pass"
    exit 2
  fi
  KSPASS="$(head -n 1 "$HOME/.kemi_pass" | tr -d '\r\n')"
fi
[ -z "${KSPASS:-}" ] && SIGN_MISSING="$SIGN_MISSING 签名口令（export KSPASS 或 ~/.kemi_pass chmod 600）"
if [ -n "$SIGN_MISSING" ]; then
  echo "!! 缺签名条件：$SIGN_MISSING"
  echo "   0-6 步已跑完，未签名产物在 build/apk/unsigned.apk"
  echo "   （不可安装/不可发布）。未生成正式包，版本号未改，"
  echo "   旧正式包原样未动。补齐签名条件后重跑 bash build.sh"
  exit 2
fi
export KSPASS
# B4：口令走环境变量，不进 argv
apksigner sign \
  --ks "$KS" --ks-pass env:KSPASS --key-pass env:KSPASS \
  --ks-key-alias kemi --min-sdk-version "$MIN_SDK" \
  --out build/apk/kemi.apk build/apk/unsigned.apk
CERT_OUT=$(apksigner verify --print-certs build/apk/kemi.apk)
echo "$CERT_OUT"
# 星D4：可选证书指纹校验（预期值由老大拍板后设环境变量，
# 不写死在脚本里）
if [ -n "${KEMI_EXPECT_CERT_SHA256:-}" ]; then
  GOT=$(echo "$CERT_OUT" | grep -oiP 'SHA-256 digest:\s*\K[0-9a-f:]+' | head -1 \
        | tr -d ':' | tr 'A-F' 'a-f' || true)
  if [ -z "$GOT" ]; then
    echo "!! apksigner 输出里没找到证书 SHA-256，停下排查"
    exit 1
  fi
  WANT=$(echo "$KEMI_EXPECT_CERT_SHA256" | tr -d ':' | tr 'A-F' 'a-f')
  if [ "$GOT" != "$WANT" ]; then
    echo "!! 签名证书 SHA-256 与预期不一致，停下排查（可能签错钥匙）"
    exit 1
  fi
  echo "证书指纹校验通过"
fi
BADGING=$(aapt2 dump badging build/apk/kemi.apk | head -1 || true)
echo "badging: $BADGING"
case "$BADGING" in
  *"versionCode='$VERSION_CODE'"*"versionName='$VERSION_NAME'"*) ;;
  *) echo "!! 产物版本与预期不一致"; exit 1 ;;
esac

# bump 写回 + 校验（星D9：sed 失败不许静默，写不进去就停，
# 此时旧正式包还没动）
if [ -n "$BUMP_PENDING" ]; then
  OLD_NAME=$(grep -oP 'android:versionName="\K[^"]+' AndroidManifest.xml | head -1)
  sed -i "s|android:versionName=\"$OLD_NAME\"|android:versionName=\"$BUMP_PENDING\"|" AndroidManifest.xml
  sed -i "s|android:versionCode=\"[0-9]*\"|android:versionCode=\"$VERSION_CODE\"|" AndroidManifest.xml
  sed -i "s|当前版本：\*\*[^*]*\*\*|当前版本：**$BUMP_PENDING**|" README.md
  grep -q "android:versionName=\"$BUMP_PENDING\"" AndroidManifest.xml \
    && grep -q "android:versionCode=\"$VERSION_CODE\"" AndroidManifest.xml \
    && grep -q "当前版本：\*\*$BUMP_PENDING\*\*" README.md \
    || { echo "!! 版本号写回校验失败（Manifest/README 没改成），停下手动修"; exit 1; }
  echo "版本号已提交: $OLD_NAME -> $BUMP_PENDING (code $VERSION_CODE)"
fi

mkdir -p "$OUT_DIR"
# 星D5：旧包改名 .prev 移到签名+校验全过、复制新包之前，
# 中途失败旧包原样还在，不冒充也不消失
if [ -f "$OUT_DIR/可密.apk" ]; then mv "$OUT_DIR/可密.apk" "$OUT_DIR/可密.apk.prev"; fi
cp build/apk/kemi.apk "$OUT_DIR/可密-$VERSION_NAME.apk"
cp build/apk/kemi.apk "$OUT_DIR/可密.apk"
rm -f "$OUT_DIR/可密.apk.prev"

echo "构建成功  v$VERSION_NAME (code $VERSION_CODE)"
echo "-> $OUT_DIR/可密-$VERSION_NAME.apk"
ls -lh "$OUT_DIR/可密-$VERSION_NAME.apk"
if command -v sha256sum >/dev/null 2>&1; then sha256sum "$OUT_DIR/可密-$VERSION_NAME.apk"; fi
