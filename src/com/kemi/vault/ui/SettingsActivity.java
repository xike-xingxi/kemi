package com.kemi.vault.ui;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.graphics.Color;
import android.net.Uri;
import android.os.Bundle;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import com.kemi.vault.App;
import com.kemi.vault.Prefs;
import com.kemi.vault.data.Vault;
import com.kemi.vault.data.VaultStore;

import java.io.OutputStream;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * 设置页：自动锁定、剪贴板清除、导出导入、改主密码、锁定。
 */
public class SettingsActivity extends Activity {

    private static final int REQ_EXPORT = 1001;
    private static final int REQ_IMPORT = 1002;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().setFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE,
                android.view.WindowManager.LayoutParams.FLAG_SECURE);
        buildUi();
    }

    @Override
    protected void onResume() {
        super.onResume();
        // 离开太久的话，这里已经被锁了，直接送回解锁页
        if (App.get().requireReauthIfNeeded()) {
            startActivity(new android.content.Intent(this,
                    com.kemi.vault.ui.UnlockActivity.class));
            finish();
            return;
        }
        buildUi();
    }

    @Override
    protected void onPause() {
        super.onPause();
        App.get().onEnterBackground();
    }

    private LinearLayout outer;

    private void buildUi() {
        ScrollView scroll = new ScrollView(this);
        LinearLayout root = Ui.column(this);
        int pad = Ui.dp(this, 18);
        root.setPadding(pad, Ui.dp(this, 4), pad, Ui.dp(this, 32));
        scroll.addView(root, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // 顶栏：固定在滚动区外面
        TextView back = Ui.text(this, "‹ 返回", 15f, Ui.TEXT_ON_BG_DIM);
        back.setTypeface(back.getTypeface(), android.graphics.Typeface.BOLD);
        back.setPadding(0, Ui.dp(this, 8), Ui.dp(this, 16), Ui.dp(this, 8));
        Ui.pressable(back);
        back.setOnClickListener(v -> finish());
        View topWrap = Ui.topBar(this, back, "设置", null);
        topWrap.setPadding(pad, Ui.dp(this, 16), pad, Ui.dp(this, 8));

        root.addView(Ui.spacer(this, 6));

        // ---- 自动填充 ----
        root.addView(sectionTitle("自动填充"));

        LinearLayout af = Ui.card(this);

        boolean enabled = isAutofillEnabled();
        addSwitchRow(af, "启用自动填充", enabled, (v, checked) -> {
            // 开关只负责跳转系统设置，真正的开关在系统那边。
            // 这里不能自己存个标志就完事——系统不开，服务根本不会被调用。
            openAutofillSettings();
        });
        addDivider(af);

        TextView afHint = Ui.text(this,
            enabled
                ? "已开启。在别的 APP 登录时，输入框上方会多一个「可密」的选项。"
                : "点上面的开关，在系统列表里选「可密」并授权，之后登录别的 APP 就能一键填账号密码。",
            12f, enabled ? Ui.TEXT_DIM : Ui.WARN);
        afHint.setPadding(0, Ui.dp(this, 6), 0, Ui.dp(this, 8));
        afHint.setLineSpacing(0, 1.35f);
        af.addView(afHint);

        addDivider(af);

        int pendingCount = new com.kemi.vault.autofill.PendingSave(this).count();
        addChoiceRow(af, "待确认的记录",
            pendingCount > 0 ? pendingCount + " 条待看" : "无",
            v -> startActivity(new android.content.Intent(this, PendingActivity.class)));

        root.addView(af);

        root.addView(Ui.spacer(this, 20));

        // ---- 安全 ----
        root.addView(sectionTitle("安全"));

        LinearLayout sec = Ui.card(this);
        addChoiceRow(sec, "验证时机",
            Prefs.reauthModeName(this, Prefs.getReauthMode(this)),
            v -> showReauthDialog());
        addDivider(sec);
        addSwitchRow(sec, "复制后自动清空剪贴板",
            Prefs.isClipboardClearEnabled(this),
            (v, checked) -> {
                Prefs.setClipboardClearEnabled(this, checked);
            });
        addDivider(sec);
        addChoiceRow(sec, "剪贴板清空延时",
            Prefs.getClipboardClearSeconds(this) + " 秒",
            v -> showClipboardDelayDialog());

        // 指纹解锁。**不再用任何判定挡着**：
        // 之前用 canAuthenticate==SUCCESS 当门槛，这台机器上一路返回不成功，
        // 结果整行开关直接消失，连试都试不了。
        // 现在开关永远显示，能不能用等点了才知道 —— 那一步会有明确提示。
        addDivider(sec);
        boolean bioOn = com.kemi.vault.crypto.BiometricVault.isEnabled(this);
        addSwitchRow(sec, bioName(), bioOn, (v, checked) -> {
            if (checked) {
                enableBiometric();
            } else {
                com.kemi.vault.crypto.BiometricVault.disable(this);
                buildUi();
                toast("指纹解锁已关闭");
            }
            // 界面按真实存储状态回弹一次。
            // 开关控件点一下自己就会变绿，但那只是视觉，
            // 真正「开没开」要看 PREF_BLOB 有没有存下来。
            // 不刷新的话会出现「开关是开、实际没开」的假象。
            //
            // 用 findViewById(android.R.id.content) 发延迟任务，
            // 而不是用 v —— buildUi() 会把 v 从视图树里摘掉，
            // 挂在一个已经被移除的 View 上的 postDelayed 不一定还会跑。
            final View host = findViewById(android.R.id.content);
            if (host != null) {
                host.postDelayed(new Runnable() {
                    @Override
                    public void run() {
                        buildUi();
                    }
                }, 300);
            }
        });

        // 修改主密码属于「安全」，不是「数据」——
        // 它是换钥匙，跟导出导入那种搬运数据的动作不是一回事
        addDivider(sec);
        addChoiceRow(sec, "修改主密码", "", v -> showChangePasswordDialog());

        root.addView(sec);

        root.addView(Ui.spacer(this, 20));

        // ---- 数据 ----
        root.addView(sectionTitle("数据"));

        LinearLayout data = Ui.card(this);
        addChoiceRow(data, "导出加密库", "发给新手机或电脑", v -> exportVault());
        addDivider(data);
        addChoiceRow(data, "导入加密库", "从文件合并或覆盖", v -> importVault());
        root.addView(data);

        root.addView(Ui.spacer(this, 20));

        // ---- 外观 ----
        root.addView(sectionTitle("外观"));

        LinearLayout look = Ui.card(this);
        String wpName = Wallpaper.name(Prefs.getWallpaper(this));
        addChoiceRow(look, "背景", wpName, v -> showWallpaperPicker());
        root.addView(look);

        root.addView(Ui.spacer(this, 20));

        // ---- 字段管理 ----
        // 宝宝要的：在设置里能改字段名、删字段，改完所有记录同步。
        // 记录里存的是字段 id 不是名字，所以改名天然同步 —— 不用遍历数据。
        root.addView(sectionTitle("字段"));

        LinearLayout fieldCard = Ui.card(this);
        addChoiceRow(fieldCard, "管理字段", "改名 / 删除", v -> showFieldManager());
        root.addView(fieldCard);

        root.addView(Ui.spacer(this, 20));

        // ---- 关于 ----
        // 版本号挪到「关于」标题这一行的右边，跟标题同一排。
        // 数字直接用 APK 里的 versionName，构建时自动变，不用手改。
        String ver = currentVersion();
        LinearLayout aboutHead = Ui.row(this);
        aboutHead.setGravity(Gravity.CENTER_VERTICAL);
        aboutHead.addView(sectionTitle("关于"));
        aboutHead.addView(Ui.flexible(this));
        TextView verTv = Ui.text(this, "v" + ver, 12f, Ui.TEXT_DIM);
        verTv.setPadding(0, 0, Ui.dp(this, 4), Ui.dp(this, 8));
        aboutHead.addView(verTv);
        root.addView(aboutHead);

        LinearLayout about = Ui.card(this);

        // 原来的「版本 → 数字」整行清掉，换成开发者署名
        LinearLayout devRow = Ui.row(this);
        devRow.setGravity(Gravity.CENTER_VERTICAL);
        devRow.addView(Ui.text(this, "开发者：", 14f, Ui.TEXT_DIM));
        devRow.addView(Ui.text(this, "星稀挚爱沈小可", 14f, Ui.TEXT));
        devRow.setPadding(0, Ui.dp(this, 8), 0, Ui.dp(this, 8));
        about.addView(devRow);

        addDivider(about);

        TextView cryptoInfo = Ui.text(this,
            "加密方式\n主密码 → PBKDF2-HMAC-SHA256（31 万次）→ AES-256-GCM\n\n"
            + "库文件里除了盐和迭代次数，其余全是密文。\n"
            + "主密码不会存在任何地方，只在解锁时用一次。",
            12f, Ui.TEXT_DIM);
        cryptoInfo.setPadding(0, Ui.dp(this, 10), 0, Ui.dp(this, 6));
        cryptoInfo.setLineSpacing(0, 1.35f);
        about.addView(cryptoInfo);

        root.addView(about);

        root.addView(Ui.spacer(this, 26));

        // ---- 锁定按钮 ----
        TextView lockBtn = Ui.secondaryButton(this, "立即锁定");
        Ui.pressable(lockBtn);
        lockBtn.setOnClickListener(v -> {
            App.get().lock();
            Intent i = new Intent(this, UnlockActivity.class);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
            startActivity(i);
            finish();
        });
        root.addView(lockBtn, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        outer = Ui.pinnedTop(this, topWrap, scroll);
        outer.setBackground(com.kemi.vault.ui.Wallpaper.create(this,
                com.kemi.vault.ui.Wallpaper.current(this)));
        setContentView(outer);
        Ui.applySystemBarInsets(outer);
        Ui.useLightSystemBarIcons(this);
    }

    /** 系统当前选中的自动填充服务是不是可密 */
    private boolean isAutofillEnabled() {
        try {
            if (android.os.Build.VERSION.SDK_INT < 26) return false;
            android.view.autofill.AutofillManager am =
                getSystemService(android.view.autofill.AutofillManager.class);
            if (am == null) return false;
            return am.hasEnabledAutofillServices();
        } catch (Exception e) {
            return false;
        }
    }

    /**
     * 跳到系统的自动填充设置页。
     * 这一步必须用户自己选，APP 没有权限替用户打开。
     */
    private void openAutofillSettings() {
        try {
            Intent i;
            if (android.os.Build.VERSION.SDK_INT >= 26) {
                i = new Intent(android.provider.Settings.ACTION_REQUEST_SET_AUTOFILL_SERVICE);
                i.setData(android.net.Uri.parse("package:" + getPackageName()));
            } else {
                i = new Intent(android.provider.Settings.ACTION_SETTINGS);
            }
            startActivity(i);
            Toast.makeText(this, "在列表里选「可密」", Toast.LENGTH_LONG).show();
        } catch (Exception e) {
            // 有些系统没有这个 Action，退到通用设置页
            try {
                startActivity(new Intent(android.provider.Settings.ACTION_SETTINGS));
                Toast.makeText(this, "请到「语言和输入」里找自动填充", Toast.LENGTH_LONG).show();
            } catch (Exception e2) {
                Toast.makeText(this, "这个系统找不到自动填充设置", Toast.LENGTH_LONG).show();
            }
        }
    }

    /** 当前版本号，从 APK 里读，不写死 */
    private String currentVersion() {
        try {
            String v = getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
            return v == null || v.isEmpty() ? "?" : v;
        } catch (Exception e) {
            return "?";
        }
    }

    /**
     * 这条设置叫什么，按设备实际情况来。
     *
     * 原来写死「指纹解锁」，但系统用的是 BIOMETRIC_STRONG，
     * 指纹和人脸都算，实际弹哪个由系统定 —— 有脸的人看到「指纹解锁」
     * 会以为自己开的只是指纹。
     */
    private String bioName() {
        try {
            android.content.pm.PackageManager pm = getPackageManager();
            boolean face = pm.hasSystemFeature("android.hardware.biometrics.face");
            boolean finger = pm.hasSystemFeature("android.hardware.fingerprint");
            if (face && finger) return "指纹 / 人脸解锁";
            if (face) return "人脸解锁";
            if (finger) return "指纹解锁";
        } catch (Exception ignored) {
        }
        return "生物识别解锁";
    }

    private TextView sectionTitle(String s) {
        // 分区标题没有气泡托底，白字 + 加粗 + 阴影
        TextView t = Ui.labelOnBg(this, s, 12f);
        t.setPadding(Ui.dp(this, 4), 0, 0, Ui.dp(this, 8));
        return t;
    }

    private void addDivider(LinearLayout parent) {
        View d = new View(this);
        d.setBackgroundColor(0x26FFFFFF);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(this, 1));
        lp.topMargin = Ui.dp(this, 2);
        lp.bottomMargin = Ui.dp(this, 2);
        parent.addView(d, lp);
    }

    /**
     * 打开指纹解锁。
     *
     * 为什么这里要问一次主密码：App 里只缓存了「派生后的密钥」，
     * 早就把主密码擦掉了（这是有意的）。而指纹托管需要主密码原文，
     * 所以只能请用户再输一次。输完立刻擦掉。
     */
    /**
     * 打开指纹解锁。
     *
     * 流程看着绕，但顺序不能改：
     *   1. 请用户输一次主密码（要验对，也要拿到明文去加密）
     *   2. 用 Keystore 密钥 init 出一个待认证的 Cipher
     *   3. 弹指纹框，把 Cipher 交进去
     *   4. 认证通过 → 系统把解锁好的 Cipher 还回来 → 这时候才能加密
     *
     * 第 2 步和第 4 步的顺序是关键。先加密再认证会抛
     * UserNotAuthenticatedException——这就是之前「开不了」的真正原因。
     */
    private void enableBiometric() {
        final EditText[] inOut = new EditText[1];
        final android.widget.LinearLayout inRow = Ui.passwordRow(this, "当前主密码", inOut);
        final EditText input = inOut[0];
        inRow.setPadding(Ui.dp(this, 20), Ui.dp(this, 8),
                Ui.dp(this, 20), Ui.dp(this, 8));

        new android.app.AlertDialog.Builder(this, Ui.dialogTheme(this))
                .setTitle("开启指纹解锁")
                .setMessage("输一次当前主密码，之后就能用指纹进来了。")
                .setView(inRow)
                .setNegativeButton("取消", null)
                .setPositiveButton("开启", (d, w) -> {
                    String pw = input.getText().toString();
                    if (pw.isEmpty()) {
                        toast("没输入密码");
                        return;
                    }
                    final char[] cs = pw.toCharArray();
                    verifyThenEnroll(cs);
                })
                .show();
    }

    /** 先验密码对不对，再走指纹认证流程 */
    private void verifyThenEnroll(final char[] cs) {
        new Thread(() -> {
            String err = null;
            try {
                byte[] bytes = com.kemi.vault.data.VaultStore.read(this);
                if (bytes == null) {
                    err = "找不到库文件";
                } else {
                    // 拿 open 试一次，解不开就抛 WrongPasswordException
                    com.kemi.vault.data.Vault probe =
                            com.kemi.vault.data.Vault.open(bytes, cs.clone());
                    probe.lock();
                }
            } catch (com.kemi.vault.data.Vault.WrongPasswordException e) {
                err = "主密码不对";
            } catch (Exception e) {
                err = "出错了：" + e.getMessage();
            }

            final String finalErr = err;
            runOnUiThread(() -> {
                if (finalErr != null) {
                    com.kemi.vault.crypto.Crypto.wipe(cs);
                    buildUi();
                    toast(finalErr);
                    return;
                }
                startEnrollAuth(cs);
            });
        }).start();
    }

    /** 密码确认无误，现在走指纹认证 + 加密 */
    private void startEnrollAuth(final char[] cs) {
        if (!com.kemi.vault.crypto.BiometricPromptHelper.isAvailable()) {
            com.kemi.vault.crypto.Crypto.wipe(cs);
            toast("系统版本太低，不支持指纹");
            return;
        }

        final javax.crypto.Cipher cipher;
        try {
            cipher = com.kemi.vault.crypto.BiometricVault.prepareCipher(this);
        } catch (Exception e) {
            com.kemi.vault.crypto.Crypto.wipe(cs);
            buildUi();
            showBioError("准备密钥失败：" + com.kemi.vault.crypto.BiometricVault.describe(e));
            return;
        }

        com.kemi.vault.crypto.BiometricPromptHelper.show(
                this, "开启指纹解锁", "验证一下指纹，之后就用它进可密",
                cipher,
                new com.kemi.vault.crypto.BiometricPromptHelper.Callback() {
                    @Override
                    public void onSuccess(javax.crypto.Cipher unlocked) {
                        boolean ok = com.kemi.vault.crypto.BiometricVault
                                .saveWithCipher(SettingsActivity.this, cs, unlocked);
                        com.kemi.vault.crypto.Crypto.wipe(cs);
                        if (ok) {
                            toast("指纹解锁已开启");
                            buildUi();
                        } else {
                            showBioError(com.kemi.vault.crypto.BiometricVault.getLastError());
                        }
                    }

                    @Override
                    public void onFailed(String reason) {
                        com.kemi.vault.crypto.Crypto.wipe(cs);
                        buildUi();      // 让开关回到真实状态
                        if (reason != null && reason.contains("取消")) return;
                        showBioError(reason);
                    }
                });
    }

    /** 统一的错误弹窗，圆角走主题 */
    private void showBioError(String why) {
        if (why == null || why.isEmpty()) why = "未知原因";
        new android.app.AlertDialog.Builder(this, Ui.dialogTheme(this))
                .setTitle("指纹解锁没开成")
                .setMessage("底层报错：\n\n" + why)
                .setPositiveButton("知道了", null)
                .show();
    }

    /** 一句话提示。项目里没有现成的，自己弄一个 */
    private void toast(String msg) {
        android.widget.Toast.makeText(this, msg, android.widget.Toast.LENGTH_SHORT).show();
    }

    /**
     * 字段管理：列出所有字段，可以改名或删除。
     *
     * 改名不用动记录（记录存 id）。
     * 删除时会把该字段下的记录回退到「登录」，不会丢记录本身。
     */
    private void showFieldManager() {
        final java.util.List<com.kemi.vault.data.FieldStore.Field> fields =
                com.kemi.vault.data.FieldStore.all(this);

        // 这里本来是个列表：点一项再弹一层「改名 / 删除」。
        // 弹窗里套弹窗，点一个字段要两步才能问清楚它能干嘛，太绕。
        // 改成跟首页一样：每一项右边直接挂「改」「删」两个小按钮，
        // 一眼看全所有字段，一步就能动手。
        LinearLayout box = Ui.column(this);
        int pad = Ui.dp(this, 18);
        box.setPadding(pad, Ui.dp(this, 10), pad, Ui.dp(this, 6));

        for (int i = 0; i < fields.size(); i++) {
            final com.kemi.vault.data.FieldStore.Field f = fields.get(i);

            LinearLayout row = Ui.row(this);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(0, Ui.dp(this, 8), 0, Ui.dp(this, 8));

            LinearLayout nameBox = Ui.column(this);
            nameBox.addView(Ui.text(this, f.name, 14.5f, Ui.TEXT));
            if (f.builtin) {
                TextView tag = Ui.text(this, "内置", 10.5f, Ui.TEXT_DIM);
                tag.setPadding(0, Ui.dp(this, 1), 0, 0);
                nameBox.addView(tag);
            }
            row.addView(nameBox);
            row.addView(Ui.flexible(this));

            // 「改」
            TextView ren = Ui.text(this, "改", 12.5f, Ui.ACCENT);
            ren.setPadding(Ui.dp(this, 10), Ui.dp(this, 5), Ui.dp(this, 10), Ui.dp(this, 5));
            ren.setBackground(Ui.roundRectStroke(0x1FFFFFFF, 8, 0x40FFFFFF, 1, this));
            Ui.pressable(ren);
            ren.setOnClickListener(v -> showRenameFieldDialog(f));
            row.addView(ren);

            // 「删」——内置字段不给删，只留「改」
            if (!f.builtin) {
                TextView del = Ui.text(this, "删", 12.5f, Ui.DANGER);
                del.setPadding(Ui.dp(this, 10), Ui.dp(this, 5), Ui.dp(this, 10), Ui.dp(this, 5));
                del.setBackground(Ui.roundRectStroke(0x1FFFF0F0, 8, 0x59D06060, 1, this));
                Ui.pressable(del);
                del.setOnClickListener(v -> confirmDeleteField(f));
                LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT);
                dlp.leftMargin = Ui.dp(this, 8);
                row.addView(del, dlp);
            }

            box.addView(row);

            // 行分隔线
            if (i < fields.size() - 1) {
                View div = new View(this);
                div.setBackgroundColor(0x26FFFFFF);
                box.addView(div, new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(this, 1)));
            }
        }

        new AlertDialog.Builder(this, Ui.dialogTheme(this))
            .setTitle("管理字段")
            .setView(box)
            .setPositiveButton("新建", (d, w) -> showAddFieldDialog())
            .setNegativeButton("关闭", null)
            .show();
    }

    /** 某个字段可以做什么 */
    private void showFieldActions(final com.kemi.vault.data.FieldStore.Field f) {
        String[] actions = f.builtin
                ? new String[]{"改名"}
                : new String[]{"改名", "删除"};

        new AlertDialog.Builder(this, Ui.dialogTheme(this))
            .setTitle(f.name)
            .setItems(actions, (d, which) -> {
                if (which == 0) showRenameFieldDialog(f);
                else confirmDeleteField(f);
            })
            .setNegativeButton("取消", null)
            .show();
    }

    private void showRenameFieldDialog(final com.kemi.vault.data.FieldStore.Field f) {
        final EditText in = new EditText(this);
        Ui.disableAutofill(in);
        in.setText(f.name);
        in.setTextColor(Ui.TEXT);
        in.setTextSize(15f);
        in.setBackground(Ui.roundRect(Ui.SURFACE_2, 10, this));
        int p = Ui.dp(this, 12);
        in.setPadding(p, Ui.dp(this, 10), p, Ui.dp(this, 10));

        LinearLayout box = Ui.column(this);
        int bp = Ui.dp(this, 18);
        box.setPadding(bp, Ui.dp(this, 8), bp, Ui.dp(this, 8));
        TextView tip = Ui.text(this, "改名后，这个字段下的所有记录会自动跟着变。",
                12f, Ui.TEXT_DIM);
        tip.setPadding(0, 0, 0, Ui.dp(this, 10));
        box.addView(tip);
        box.addView(in);

        new AlertDialog.Builder(this, Ui.dialogTheme(this))
            .setTitle("改名")
            .setView(box)
            .setNegativeButton("取消", null)
            .setPositiveButton("改好", (d, w) -> {
                String name = in.getText().toString().trim();
                if (name.isEmpty()) {
                    Toast.makeText(this, "名字不能空", Toast.LENGTH_SHORT).show();
                    return;
                }
                // 改名也要查重：FieldStore.rename 本身不查重，
                // 不拦的话能改出两个同名字段，列表里根本分不清谁是谁
                for (com.kemi.vault.data.FieldStore.Field other
                        : com.kemi.vault.data.FieldStore.all(this)) {
                    if (!other.id.equals(f.id) && other.name.equalsIgnoreCase(name)) {
                        Toast.makeText(this, "这个名字已经有了", Toast.LENGTH_SHORT).show();
                        return;
                    }
                }
                com.kemi.vault.data.FieldStore.rename(this, f.id, name);
                refreshUi();
            })
            .show();
    }

    private void confirmDeleteField(final com.kemi.vault.data.FieldStore.Field f) {
        int count = countEntriesInField(f.id);
        new AlertDialog.Builder(this, Ui.dialogTheme(this))
            .setTitle("删除字段「" + f.name + "」")
            .setMessage(count > 0
                    ? "这个字段下有 " + count + " 条记录。删掉字段后，"
                      + "这些记录不会被删，会变成「登录」。"
                    : "这个字段下没有记录。")
            .setNegativeButton("取消", null)
            .setPositiveButton("删除", (d, w) -> {
                com.kemi.vault.data.FieldStore.remove(this, f.id);
                refreshUi();
            })
            .show();
    }

    /** 数一下某个字段下有多少记录 */
    private int countEntriesInField(String fieldId) {
        com.kemi.vault.data.Vault v = com.kemi.vault.App.get().getVault();
        if (v == null) return 0;
        int n = 0;
        for (com.kemi.vault.data.Entry e : v.entries()) {
            String id = com.kemi.vault.data.FieldStore.idOfType(this, e.type);
            if (fieldId.equals(id)) n++;
        }
        return n;
    }

    private void showAddFieldDialog() {
        final EditText in = new EditText(this);
        Ui.disableAutofill(in);
        in.setHint("比如 API / 工作 / 私人");
        in.setHintTextColor(0xFF6B6B7A);
        in.setTextColor(Ui.TEXT);
        in.setTextSize(15f);
        in.setBackground(Ui.roundRect(Ui.SURFACE_2, 10, this));
        int p = Ui.dp(this, 12);
        in.setPadding(p, Ui.dp(this, 10), p, Ui.dp(this, 10));

        LinearLayout box = Ui.column(this);
        int bp = Ui.dp(this, 18);
        box.setPadding(bp, Ui.dp(this, 8), bp, Ui.dp(this, 8));
        box.addView(in);

        new AlertDialog.Builder(this, Ui.dialogTheme(this))
            .setTitle("新建字段")
            .setView(box)
            .setNegativeButton("取消", null)
            .setPositiveButton("建好", (d, w) -> {
                String name = in.getText().toString().trim();
                if (name.isEmpty()) {
                    Toast.makeText(this, "名字不能空", Toast.LENGTH_SHORT).show();
                    return;
                }
                // 重名要先查再建：FieldStore.add 重名时返回的是已有字段的 id（非 null），
                // 以前拿 == null 判重名永远不成立，提示从来弹不出来，
                // 用户建重名字段只会被静默切到已有字段、毫无反馈
                for (com.kemi.vault.data.FieldStore.Field f
                        : com.kemi.vault.data.FieldStore.all(this)) {
                    if (f.name.equalsIgnoreCase(name)) {
                        Toast.makeText(this, "这个名字已经有了", Toast.LENGTH_SHORT).show();
                        return;
                    }
                }
                if (com.kemi.vault.data.FieldStore.add(this, name) == null) {
                    Toast.makeText(this, "名字不能空", Toast.LENGTH_SHORT).show();
                    return;
                }
                refreshUi();
            })
            .show();
    }

    /**
     * 背景选择。
     *
     * 每种背景左边一个色块预览，右边名字，当前用的打勾。
     * 选完立刻生效并重建界面 —— 不用退出去重进。
     */
    private void showWallpaperPicker() {
        final int cur = Prefs.getWallpaper(this);
        String[] names = new String[Wallpaper.COUNT];
        for (int i = 0; i < Wallpaper.COUNT; i++) {
            names[i] = Wallpaper.name(i) + (i == cur ? "   ✓" : "");
        }

        new AlertDialog.Builder(this, Ui.dialogTheme(this))
            .setTitle("选背景")
            .setItems(names, (d, which) -> {
                Prefs.setWallpaper(this, which);
                // 改完立刻重建，整个界面换上新背景
                refreshUi();
            })
            .setNegativeButton("取消", null)
            .show();
    }

    /** 重建界面（字段改动后用） */
    private void refreshUi() {
        buildUi();
    }

    private void addChoiceRow(LinearLayout parent, String label, String value,
                              View.OnClickListener onClick) {
        LinearLayout row = Ui.row(this);
        // 上下 10dp 太松，整列看着散；收到 7dp 更紧凑
        row.setPadding(0, Ui.dp(this, 7), 0, Ui.dp(this, 7));

        TextView l = Ui.text(this, label, 14f, Ui.TEXT);
        row.addView(l);
        row.addView(Ui.flexible(this));

        if (value != null && !value.isEmpty()) {
            TextView v = Ui.text(this, value, 13f, Ui.TEXT_DIM);
            v.setPadding(0, 0, Ui.dp(this, 8), 0);
            row.addView(v);
        }
        TextView arrow = Ui.text(this, "›", 17f, 0xFF3A3A4E);
        row.addView(arrow);

        Ui.pressable(row);
        row.setOnClickListener(onClick);
        parent.addView(row);
    }

    private interface OnSwitch {
        void onChanged(View v, boolean checked);
    }

    private void addSwitchRow(LinearLayout parent, String label, boolean checked, OnSwitch cb) {
        LinearLayout row = Ui.row(this);
        row.setPadding(0, Ui.dp(this, 10), 0, Ui.dp(this, 10));
        row.addView(Ui.text(this, label, 14f, Ui.TEXT));
        row.addView(Ui.flexible(this));

        final boolean[] state = {checked};
        TextView sw = Ui.text(this, checked ? "开" : "关", 13f, checked ? Ui.OK : Ui.TEXT_DIM);
        sw.setPadding(Ui.dp(this, 12), Ui.dp(this, 4), Ui.dp(this, 12), Ui.dp(this, 4));
        sw.setBackground(checked
            ? Ui.roundRect(0x2230A46C, 9, this)
            : Ui.roundRect(0x225C5C68, 9, this));
        Ui.pressable(sw);
        sw.setOnClickListener(v -> {
            state[0] = !state[0];
            sw.setText(state[0] ? "开" : "关");
            sw.setTextColor(state[0] ? Ui.OK : Ui.TEXT_DIM);
            sw.setBackground(state[0]
                ? Ui.roundRect(0x2230A46C, 9, this)
                : Ui.roundRect(0x225C5C68, 9, this));
            cb.onChanged(sw, state[0]);
        });
        row.addView(sw);
        parent.addView(row);
    }

    // ---- 自动锁定 ----
    /**
     * 验证时机选择。
     *
     * 除了宝宝提的「每次」和「重启后」，本鱼多加了几档带时间的：
     * 现实里最常用的其实是「离开一小会儿不用重输，久了就要」，
     * 只有「每次」和「重启」两档的话，用起来要么太烦要么太松。
     */
    private void showReauthDialog() {
        final int[] modes = {
            Prefs.REAUTH_EVERY_TIME,
            Prefs.REAUTH_30S,
            Prefs.REAUTH_1M,
            Prefs.REAUTH_5M,
            Prefs.REAUTH_RESTART_ONLY,
            Prefs.REAUTH_NEVER,
        };
        final String[] names = {
            "每次离开都验证",
            "离开 30 秒后验证",
            "离开 1 分钟后验证",
            "离开 5 分钟后验证",
            "仅重启 APP 后验证",
            "从不验证（不推荐）",
        };
        int current = Prefs.getReauthMode(this);
        int idx = 2;
        for (int i = 0; i < modes.length; i++) {
            if (modes[i] == current) { idx = i; break; }
        }

        new AlertDialog.Builder(this, Ui.dialogTheme(this))
            .setTitle("什么时候重新验证")
            .setSingleChoiceItems(names, idx, (d, which) -> {
                Prefs.setReauthMode(this, modes[which]);
                d.dismiss();
                buildUi();
            })
            .setNegativeButton("取消", null)
            .show();
    }

    private void showClipboardDelayDialog() {
        final int[] opts = {15, 30, 60, 120};
        String[] names = {"15 秒", "30 秒", "1 分钟", "2 分钟"};
        int current = Prefs.getClipboardClearSeconds(this);
        int idx = 1;
        for (int i = 0; i < opts.length; i++) {
            if (opts[i] == current) { idx = i; break; }
        }
        new AlertDialog.Builder(this, Ui.dialogTheme(this))
            .setTitle("剪贴板清空延时")
            .setSingleChoiceItems(names, idx, (d, which) -> {
                Prefs.setClipboardClearSeconds(this, opts[which]);
                d.dismiss();
                buildUi();
            })
            .setNegativeButton("取消", null)
            .show();
    }

    // ---- 改主密码 ----
    private void showChangePasswordDialog() {
        LinearLayout box = Ui.column(this);
        int pad = Ui.dp(this, 20);
        box.setPadding(pad, pad, pad, pad);


        box.addView(Ui.label(this, "当前主密码"));
        EditText[] o1 = new EditText[1];
        box.addView(Ui.passwordRow(this, "输入现在的密码", o1));
        EditText oldPw = o1[0];
        

        box.addView(Ui.label(this, "新主密码"));
        EditText[] o2 = new EditText[1];
        box.addView(Ui.passwordRow(this, "至少 8 位", o2));
        EditText newPw = o2[0];
        

        box.addView(Ui.label(this, "再输一次"));
        EditText[] o3 = new EditText[1];
        box.addView(Ui.passwordRow(this, "重复新密码", o3));
        EditText confirmPw = o3[0];
        

        TextView warn = Ui.text(this,
            "改完之后，其他地方用旧密码就打不开了。", 12f, Ui.WARN);
        warn.setPadding(0, Ui.dp(this, 10), 0, 0);
        box.addView(warn);

        new AlertDialog.Builder(this, Ui.dialogTheme(this))
            .setTitle("修改主密码")
            .setView(box)
            .setPositiveButton("确定", (d, w) -> {
                final String o = oldPw.getText().toString();
                final String n = newPw.getText().toString();
                String c = confirmPw.getText().toString();

                if (n.length() < 8) {
                    Toast.makeText(this, "新密码至少 8 位", Toast.LENGTH_SHORT).show();
                    return;
                }
                if (!n.equals(c)) {
                    Toast.makeText(this, "两次新密码不一致", Toast.LENGTH_SHORT).show();
                    return;
                }

                // PBKDF2 要跑两轮（验旧密码 + 派生新密钥），主线程会冻 1~3 秒，
                // 照 UnlockActivity 的范式走后台线程
                Toast.makeText(this, "正在修改…", Toast.LENGTH_SHORT).show();
                new Thread(() -> {
                    Exception err = null;
                    boolean wrongPw = false;
                    final boolean bioWasOn =
                            com.kemi.vault.crypto.BiometricVault.isEnabled(this);
                    // 改密回滚用：changeMasterPassword 先换内存密钥再落盘，
                    // 落盘失败时内存/磁盘不一致会把用户锁死（见 Vault 的快照说明）。
                    // 先拍快照，失败就把内存密钥退回旧的，跟磁盘重新一致
                    Vault curVault = null;
                    Vault.MasterKeySnapshot keyBackup = null;
                    try {
                        // 先用旧密码验证
                        byte[] file = VaultStore.read(this);
                        if (file == null) throw new Exception("找不到库文件");
                        Vault test = Vault.open(file, o.toCharArray());
                        test.lock();

                        // 验证通过，改密码
                        Vault cur = App.get().getVault();
                        if (cur == null) throw new Exception("库已锁定");
                        curVault = cur;
                        keyBackup = cur.snapshotMasterKey();
                        cur.changeMasterPassword(n.toCharArray());
                        com.kemi.vault.data.VaultSaver.save(this, cur);
                        keyBackup = null;   // 落盘成功，快照作废

                        // 托管里存的还是旧主密码：改密必须作废一切旧凭据副本，
                        // 否则指纹解锁解出旧密码必然失败、还误报「主密码不对」
                        if (bioWasOn) {
                            com.kemi.vault.crypto.BiometricVault.disable(this);
                        }
                    } catch (Vault.WrongPasswordException e) {
                        wrongPw = true;
                    } catch (Exception e) {
                        // 改密已换内存密钥但落盘没成：把内存退回旧密钥，
                        // 否则之后任意一次保存会把库静默写成新密码，
                        // 而指纹托管还是旧的，用户会被锁在门外
                        if (keyBackup != null && curVault != null) {
                            try {
                                curVault.restoreMasterKey(keyBackup);
                            } catch (Exception ignored) {}
                        }
                        err = e;
                    }

                    final Exception fErr = err;
                    final boolean fWrong = wrongPw;
                    runOnUiThread(() -> {
                        if (fWrong) {
                            Toast.makeText(this, "当前主密码不对", Toast.LENGTH_SHORT).show();
                        } else if (fErr != null) {
                            Toast.makeText(this, "改失败：" + fErr.getMessage(),
                                    Toast.LENGTH_LONG).show();
                        } else if (bioWasOn) {
                            Toast.makeText(this,
                                    "主密码已改。指纹解锁已关闭，需要在设置里重新开启",
                                    Toast.LENGTH_LONG).show();
                            buildUi();
                        } else {
                            Toast.makeText(this, "主密码已改", Toast.LENGTH_SHORT).show();
                        }
                    });
                }).start();
            })
            .setNegativeButton("取消", null)
            .show();
    }

    // ---- 导出 ----
    private void exportVault() {
        Vault v = App.get().getVault();
        if (v == null) {
            Toast.makeText(this, "库已锁定", Toast.LENGTH_SHORT).show();
            return;
        }
        Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("application/octet-stream");
        String stamp = new SimpleDateFormat("yyyyMMdd-HHmm", Locale.getDefault())
                .format(new Date());
        i.putExtra(Intent.EXTRA_TITLE, "可密备份-" + stamp + ".kemivault");
        startActivityForResult(i, REQ_EXPORT);
    }

    @Override
    protected void onActivityResult(int req, int result, Intent data) {
        super.onActivityResult(req, result, data);
        if (result != RESULT_OK || data == null || data.getData() == null) return;

        Uri uri = data.getData();

        if (req == REQ_EXPORT) {
            Vault v = App.get().getVault();
            if (v == null) return;
            try {
                byte[] bytes = v.toFileBytes();
                OutputStream os = getContentResolver().openOutputStream(uri);
                if (os == null) throw new Exception("打不开目标文件");
                os.write(bytes);
                os.flush();
                os.close();
                Toast.makeText(this,
                    "已导出。这文件是加密的，没主密码打不开。", Toast.LENGTH_LONG).show();
            } catch (Exception e) {
                Toast.makeText(this, "导出失败：" + e.getMessage(), Toast.LENGTH_LONG).show();
            }
        } else if (req == REQ_IMPORT) {
            handleImport(uri);
        }
    }

    // ---- 导入 ----
    private void importVault() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("*/*");
        startActivityForResult(i, REQ_IMPORT);
    }

    private void handleImport(Uri uri) {
        // 先问是合并还是覆盖
        new AlertDialog.Builder(this, Ui.dialogTheme(this))
            .setTitle("怎么导入")
            .setItems(new String[]{
                "合并：保留现有条目，把新的加进来",
                "覆盖：用导入的文件整个替换当前库"
            }, (d, which) -> doImport(uri, which == 1))
            .setNegativeButton("取消", null)
            .show();
    }

    private void doImport(Uri uri, boolean replace) {
        // 弹密码框，导入的文件要用它自己的主密码解
        EditText[] o4 = new EditText[1];
        android.widget.LinearLayout pwRow = Ui.passwordRow(this, "输入那个库文件的主密码", o4);
        pwRow.setPadding(Ui.dp(this, 20), Ui.dp(this, 8),
                Ui.dp(this, 20), Ui.dp(this, 8));
        EditText pw = o4[0];
        

        new AlertDialog.Builder(this, Ui.dialogTheme(this))
            .setTitle("这个库文件的主密码")
            .setView(pwRow)
            .setPositiveButton("导入", (d, w) -> {
                final String p = pw.getText().toString();
                if (p.isEmpty()) {
                    Toast.makeText(this, "密码不能空", Toast.LENGTH_SHORT).show();
                    return;
                }

                // 解密导入库 + 合并 + 落盘都在后台线程，别在主线程跑 PBKDF2
                Toast.makeText(this, "正在导入…", Toast.LENGTH_SHORT).show();
                new Thread(() -> {
                    String okMsg = null;
                    Exception err = null;
                    boolean wrongPw = false;
                    try {
                        byte[] bytes = VaultStore.readAll(
                            getContentResolver().openInputStream(uri));
                        Vault incoming = Vault.open(bytes, p.toCharArray());

                        Vault cur = App.get().getVault();
                        if (cur == null) {
                            throw new Exception("当前库已锁定");
                        }

                        if (replace) {
                            // 覆盖：用导入的条目替换
                            java.util.List<com.kemi.vault.data.Entry> copy =
                                new java.util.ArrayList<>();
                            for (com.kemi.vault.data.Entry e : incoming.entries()) {
                                copy.add(e.copy());
                            }
                            // 清空当前库再加进去
                            java.util.List<String> ids = new java.util.ArrayList<>();
                            for (com.kemi.vault.data.Entry e : cur.entries()) ids.add(e.id);
                            for (String id : ids) cur.delete(id);
                            for (com.kemi.vault.data.Entry e : copy) cur.save(e);
                            okMsg = "已覆盖，共 " + copy.size() + " 条";
                        } else {
                            java.util.List<com.kemi.vault.data.Entry> list =
                                new java.util.ArrayList<>();
                            for (com.kemi.vault.data.Entry e : incoming.entries()) {
                                list.add(e.copy());
                            }
                            Vault.MergeResult mr = cur.merge(list);
                            okMsg = mr.describe();
                        }

                        com.kemi.vault.data.VaultSaver.save(this, cur);
                    } catch (Vault.WrongPasswordException e) {
                        wrongPw = true;
                    } catch (Exception e) {
                        err = e;
                    }

                    final String fOk = okMsg;
                    final Exception fErr = err;
                    final boolean fWrong = wrongPw;
                    runOnUiThread(() -> {
                        if (fWrong) {
                            Toast.makeText(this, "那个库文件的密码不对",
                                    Toast.LENGTH_LONG).show();
                        } else if (fErr != null) {
                            Toast.makeText(this, "导入失败：" + fErr.getMessage(),
                                    Toast.LENGTH_LONG).show();
                        } else {
                            Toast.makeText(this, fOk, Toast.LENGTH_LONG).show();
                        }
                    });
                }).start();
            })
            .setNegativeButton("取消", null)
            .show();
    }

    @Override
    public void onBackPressed() {
        finish();
    }
}
