# 可密（Kemi）

一个**完全不联网**的本地密码箱。数据加密存在手机本地，主密码本身不落盘、不上任何服务器；
开指纹解锁时，主密码经 Android Keystore 加密后托管在本机（见下）。

包名：`com.kemi.vault`
当前版本：**1.7.7**

## 为什么是「完全本地」

市面上的密码管理器基本都要注册账号、同步云端。可密反过来做：

- 没有服务器，没有账号，没有同步
- 库文件就是一个加密文件，想搬走就复制走
- 断网也能用，飞行模式下照样开

代价是换手机要手动导一次（设置 → 导出加密库）。

## 加密

```
主密码
  └─ PBKDF2-HMAC-SHA256（新库 600,000 次迭代，随机盐；老库按文件头记录的次数开，改主密码时自动升到不低于 600,000）
       └─ 派生 256 位密钥
            └─ AES-256-GCM 加密整个库
```

- 库文件头有 magic `KEMIVAULT`，格式不对直接拒读
- GCM 自带认证，改动一个字节就会解不开，不会静默出错
- 主密码忘了就打不开，没有任何后门——包括作者

## 功能

| | |
|---|---|
| 字段分类 | 登录 / 银行卡 / 身份 / 笔记，可自定义增删改（自定义分类目前不随备份/二维码传递，见已知限制） |
| 多账号 | 同站多条记录按站点分组折叠；一条记录也可关联邮箱/手机号等账号 |
| 密码生成 | 随机字符（长度/字符集/排除易混）或短语模式，记住上次选项 |
| 动态验证码 | TOTP（Base32 密钥，可带算法/位数/周期参数），实时出码 |
| 自动填充 | 系统级 Autofill Service；需先在可密里解锁、填充前确认，别的 App 登录时可用 |
| 二维码传递 | 把一条记录编成二维码（含 TOTP 密钥，不含密码历史、自定义分类名）；载荷是明文，别经聊天软件发；接收方用任意扫码工具扫出文字，在可密主页「导入」里粘贴导入 |
| 指纹 / 人脸解锁 | 走 Android Keystore 托管加密后的主密码；也可被设备锁屏密码替代（见已知限制） |
| 剪贴板保护 | 默认开启，复制后 30 秒自动清空（可在设置改） |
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
test/           单元测试，247 项（纯 JVM 222 项 + 需 org.json/android.jar 的 25 项）
```

## 构建

没有 Gradle。直接用 `aapt2` + `javac` + `d8` + `apksigner` 拼出来，
速度快，依赖少，一个脚本搞定。

### 需要

- JDK 17+
- Android SDK 的 `android.jar`（API 35）
- `aapt2`、`d8`、`apksigner`、`zipalign`（在 build-tools 里）
- `zip`、`keytool`（生成签名时）
- GNU grep/sed（Linux/Termux；脚本用了 GNU 写法）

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

产物在仓库根目录：`可密-<版本>.apk`（另有一份 `可密.apk` 副本），构建末尾打印 SHA-256。
出包前默认先跑 `run_tests.sh`，`KEMI_SKIP_TESTS=1 bash build.sh` 可跳过。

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

一键跑（汇总计数，缺 org.json/android.jar 时明确报跳过 Pending 组）：

```bash
bash run_tests.sh
```

| 测试类 | 项数 | 说明 |
|---|---|---|
| CryptoTest | 31 | 加密 + PBKDF2 已知向量 |
| VaultTest | 37 | 存储与序列化、改密迭代升级/回滚 |
| GenTest | 25 | 密码生成 |
| DomainTest | 30 | 域名处理 |
| QrTest | 18 | 二维码编码 |
| TotpTest | 21 | TOTP（RFC 6238 向量 + otpauth 解析） |
| AutofillMatchTest | 16 | 自动填充站点匹配 |
| PasteParserTest | 15 | 粘贴识别 + CSV 导入（表头/TOTP 列/密码空格） |
| ExtraTest | 22 | 1.7.7 新增逻辑（搜索/合并/域名/TOTP/坏输入等） |
| VaultStoreTest | 7 | 原子写/.bak/大小上限（纯 File 核心） |
| PendingSaveTest | 7 | 待确认暂存序列化与加密链路（需 org.json + android.jar） |
| PendingTest | 18 | 二维码载荷编解码（需 org.json + android.jar） |

合计 **247 项**；其中纯 JVM 组 222 项 2026-12-14 实跑全过，
Pending 组 25 项需把 org.json jar 放 `toolchain/org.json.jar`、
android.jar 放 `toolchain/android-35/` 后由 run_tests.sh 一并跑。

## 已知限制

- **自动填充只认标准登录表单**。有的 App 用自定义控件，系统拿不到字段信息，就填不了。
- **不支持选指纹还是人脸**。Android 的 `BiometricManager` 只有强度等级
  （`BIOMETRIC_STRONG` / `WEAK` / `DEVICE_CREDENTIAL`），没有区分模态的接口，
  弹哪个由系统决定，App 管不到。
- **不支持多设备同步**。这是设计取舍，不是没做完。
- **换手机要手动导出导入**，没有云备份。
- **自定义分类不随备份/二维码走**：换机后自定义分类条目会落到默认分类，分类需重建（随库传递排在条目格式 v3 一版做）。
- **指纹解锁可被设备锁屏密码替代**：系统允许时，输锁屏 PIN 也能开；主密码别忘，换指纹录入后指纹托管失效。

## 安装

从 `release/` 里拿 APK 直接装。需要 Android 24（7.0）以上（Manifest minSdk 24；README 旧版写的 26 已更正）。

注意：`release/` 里目前仍是 1.7.4 的 APK，尚未包含 1.7.5 / 1.7.6 / 1.7.7 的源码改动（本机无签名 keystore，未塞错签包）；
新包打出后会同步到这里并更新下面的哈希。

`release/` 里 1.7.4 APK 的 SHA-256（装之前可核对，确认成品没被换过）：

```
069974df5762ea327a9419bf977f3790e94f20b3cde4293cbbf421a254a08553
```

自动填充要在系统设置里手动开启一次：
`设置 → 系统 → 语言和输入法 → 自动填充服务 → 可密`
