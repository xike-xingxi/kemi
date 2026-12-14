# 可密（Kemi）

一个**完全不联网**的本地密码箱。数据加密存在手机本地，主密码只在解锁时用一次，
不存任何地方，不上任何服务器。

包名：`com.kemi.vault`
当前版本：**1.7.6**

## 为什么是「完全本地」

市面上的密码管理器基本都要注册账号、同步云端。可密反过来做：

- 没有服务器，没有账号，没有同步
- 库文件就是一个加密文件，想搬走就复制走
- 断网也能用，飞行模式下照样开

代价是换手机要手动导一次（设置 → 导出加密库）。

## 加密

```
主密码
  └─ PBKDF2-HMAC-SHA256（310,000 次迭代，随机盐）
       └─ 派生 256 位密钥
            └─ AES-256-GCM 加密整个库
```

- 库文件头有 magic `KEMIVAULT`，格式不对直接拒读
- GCM 自带认证，改动一个字节就会解不开，不会静默出错
- 主密码忘了就打不开，没有任何后门——包括作者

## 功能

| | |
|---|---|
| 字段分类 | 登录 / 银行卡 / 身份，可自定义增删改 |
| 多账号 | 同一条记录可以挂多个账号，按分组折叠 |
| 密码生成 | 可调长度和字符集 |
| 动态验证码 | TOTP（Base32 密钥），实时出六位码 |
| 自动填充 | 系统级 Autofill Service，别的 App 登录时直接用 |
| 二维码传递 | 把一条记录编成二维码（含 TOTP 密钥）；接收方用任意扫码工具扫出文字，在可密主页「导入」里粘贴导入 |
| 指纹 / 人脸解锁 | 走 Android Keystore，密钥由系统托管 |
| 剪贴板保护 | 复制密码后自动清空 |
| 背景 | 五套代码绘制的渐变，不需要图片资源 |

## 目录

```
src/com/kemi/vault/
├── crypto/     加密核心（PBKDF2 / AES-GCM / Keystore 托管）
├── data/       数据模型与存储
├── ui/         全部界面（手写原生 View，无 Compose / 无 androidx）
├── autofill/   自动填充服务
├── qr/         二维码编码器
├── transfer/   二维码载荷格式
└── util/       域名解析等工具

res/            资源（配色、图标、主题）
test/           单元测试，192 项
```

## 构建

没有 Gradle。直接用 `aapt2` + `javac` + `d8` + `apksigner` 拼出来，
速度快，依赖少，一个脚本搞定。

### 需要

- JDK 17+
- Android SDK 的 `android.jar`（API 35）
- `aapt2`、`d8`、`apksigner`（在 build-tools 里）

### 准备 `android.jar`

```bash
mkdir -p toolchain/android-35
cp $ANDROID_HOME/platforms/android-35/android.jar toolchain/android-35/
```

或者直接指定：

```bash
export ANDROID_JAR=/path/to/android.jar
```

### 准备签名

**仓库里不含 keystore**，自己生成一个：

```bash
mkdir -p keys
keytool -genkeypair -keystore keys/kemi.keystore \
        -alias kemi -keyalg RSA -keysize 2048 -validity 10000
```

口令只从两个地方读，**脚本里没有默认值**（口令写进仓库等于公开）：

```bash
export KSPASS='你的口令'        # 方式一：环境变量
# 方式二：把口令写进 ~/.kemi_pass 并 chmod 600 ~/.kemi_pass
```

两个都没有，构建会直接停下来报错。

### 出包

```bash
bash build.sh          # 版本号不变
bash build.sh --bump   # 版本号 +1（十进制进位）
```

产物在仓库根目录的 `可密.apk`。

### 版本号规则

小数位按 100 位进位，不是常见的 10000：

```
1.5.9 -> 1.6.0 -> 1.6.1
```

对应 versionCode：

```
1.6.0 = 1 * 1000000 + 6 * 10000 + 0 * 100 = 1060000
```

这样 `1.9.9 -> 2.0.0` 也是严格递增的，不会因为进位规则错了装不上。

## 测试

纯 JVM 测试（不需要 Android 环境；PendingTest 需要 org.json 的 jar 在 classpath 上）：

```bash
java com.kemi.vault.CryptoTest        # 加密 + PBKDF2 已知向量（31 项）
java com.kemi.vault.VaultTest         # 存储与序列化（26 项）
java com.kemi.vault.GenTest           # 密码生成（25 项）
java com.kemi.vault.DomainTest        # 域名处理（30 项）
java com.kemi.vault.QrTest            # 二维码编码（18 项）
java com.kemi.vault.TotpTest          # TOTP（RFC 6238 向量 + otpauth 解析，21 项）
java com.kemi.vault.AutofillMatchTest # 自动填充站点匹配（16 项）
java com.kemi.vault.PendingSaveTest   # 待确认暂存的序列化与加密链路（7 项）
java com.kemi.vault.PendingTest       # 二维码载荷编解码（18 项）
```

合计 **192 项**（2026-12-01 实跑全过），全绿才算过。

## 已知限制

- **自动填充只认标准登录表单**。有的 App 用自定义控件，系统拿不到字段信息，就填不了。
- **不支持选指纹还是人脸**。Android 的 `BiometricManager` 只有强度等级
  （`BIOMETRIC_STRONG` / `WEAK` / `DEVICE_CREDENTIAL`），没有区分模态的接口，
  弹哪个由系统决定，App 管不到。
- **不支持多设备同步**。这是设计取舍，不是没做完。
- **换手机要手动导出导入**，没有云备份。

## 安装

从 `release/` 里拿 APK 直接装。首次需要 Android 26（8.0）以上。

注意：`release/` 里目前仍是 1.7.4 的 APK，尚未包含 1.7.5 / 1.7.6 的源码改动；
新包打出后会同步到这里并更新下面的哈希。

`release/` 里 1.7.4 APK 的 SHA-256（装之前可核对，确认成品没被换过）：

```
069974df5762ea327a9419bf977f3790e94f20b3cde4293cbbf421a254a08553
```

自动填充要在系统设置里手动开启一次：
`设置 → 系统 → 语言和输入法 → 自动填充服务 → 可密`
