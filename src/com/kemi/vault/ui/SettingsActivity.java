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
public class SettingsActivity extends BaseActivity {

    private static final int REQ_EXPORT = 1001;
    private static final int REQ_IMPORT = 1002;
    private static final int REQ_EXPORT_CSV = 1003;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().setFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE,
                android.view.WindowManager.LayoutParams.FLAG_SECURE);
        // 1.8.8 A2：进程回收后从最近任务恢复、顶层是设置页
        // 时库不在内存，无守卫能改安全设置。无库直接回解锁页，
        // 与 Health 同款；onResume 再守一道。
        if (!App.get().hasVault()) {
            startActivity(new Intent(this, UnlockActivity.class));
            finish();
            return;
        }
        buildUi();
    }

    @Override
    protected void onResume() {
        super.onResume();
        // 离开太久的话，这里已经被锁了，直接送回解锁页；
        // 无库（进程回收恢复）同样回解锁页（A2）
        if (App.get().requireReauthIfNeeded() || !App.get().hasVault()) {
            startActivity(new android.content.Intent(this,
                    com.kemi.vault.ui.UnlockActivity.class));
            finish();
            return;
        }
        // X11：数据没变就不重建，滚动位置不回顶
        String fp = settingsFingerprint();
        // 体检摘要随指纹算好缓存（cachedHealthSummary），
        // 重建直接复用：onResume+重建只算一次体检
        if (!fp.equals(lastSettingsFp)) buildUi(fp);
    }

    private String lastSettingsFp = "";
    private ScrollView settingsScroll;
    /** 底栏入场淡入只在首次 buildUi 播，重建（拨开关等）不重播 */
    private boolean navEntered = false;
    /** 指纹计算时顺带算好的体检副标题，buildUi 复用不重算 */
    private String cachedHealthSummary = "解锁后查看";
    private String settingsFingerprint() {
        // v3：回收站数量/分类定义变了也要重建（从回收站页返回计数要新）
        String v3 = "";
        Vault v = App.get().getVault();
        if (v == null || !v.isUnlocked()) {
            cachedHealthSummary = "解锁后查看";
        }
        if (v != null && v.isUnlocked()) {
            StringBuilder sb = new StringBuilder();
            // 体检副标题实时：改完密码回来计数要新。只算
            // 一次并缓存，buildUi 复用（原指纹+建页各算、
            // onResume 重建共算三遍，主线程重复计算）
            cachedHealthSummary = com.kemi.vault.data.HealthCheck.check(
                    v.entries(), System.currentTimeMillis()).summary();
            sb.append(v.trashEntries().size()).append('|')
                    .append(v.entries().size()).append('|')
                    .append(cachedHealthSummary);
            for (com.kemi.vault.data.Category c : v.categories()) {
                sb.append('|').append(c.id).append('=').append(c.name);
            }
            v3 = sb.toString();
        }
        return v3 + "|" + Prefs.getWallpaper(this) + "|" + Prefs.getReauthMode(this) + "|"
            + Prefs.isClipboardClearEnabled(this) + "|" + Prefs.getClipboardClearSeconds(this) + "|"
            + com.kemi.vault.crypto.BiometricVault.isEnabled(this) + "|"
            + new com.kemi.vault.autofill.PendingSave(this).count() + "|"
            + Prefs.getLastExportAt(this) + "|" + isAutofillEnabled();
    }

    @Override
    protected void onPause() {
        super.onPause();
        App.get().onEnterBackground();
    }

    private LinearLayout outer;

    private void buildUi() {
        buildUi(null);
    }

    /** knownFp 非空 = onResume 已算过指纹/体检，不重算 */
    private void buildUi(String knownFp) {
        lastSettingsFp = knownFp != null ? knownFp : settingsFingerprint();
        int savedY = settingsScroll == null ? 0 : settingsScroll.getScrollY();
        ScrollView scroll = new ScrollView(this);
        settingsScroll = scroll;
        LinearLayout root = Ui.column(this);
        int pad = Ui.dp(this, 18);
        // 底留白给凹槽底栏（含＋钮凸出）让位，与主界面 C5 同口径
        root.setPadding(pad, 0, pad, // 1.9.6 首分区贴顶栏（原上距 4）
                Ui.dp(this, NavGeometry.contentBottomPadDp(0)));
        scroll.addView(root, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // 顶栏：固定在滚动区外面
        // 1.9.1：设置是底部导航的独立 tab，顶栏不再放左上返回。
        View topWrap = Ui.topBar(this, null, "设置", null);
        topWrap.setPadding(pad, Ui.dp(this, 6), pad, Ui.dp(this, 2));

        // ---- 自动填充 ----
        root.addView(sectionTitle("自动填充"));

        LinearLayout af = compactCard();

        int afState = autofillState();
        boolean enabled = afState == AUTOFILL_OURS;
        String afValue = enabled ? "已开启"
                : (afState == AUTOFILL_UNKNOWN ? "去系统设置确认" : "未开启");
        addChoiceRow(af, "自动填充", afValue, v -> {
            if (enabled) toast("已开启。要关闭请到系统设置里关。");
            else openAutofillSettings();
        });
        // 1.9.5：已开启不再挂介绍（行值已写「已开启」）；
        // 未开启/查不到才留一行指引
        if (!enabled) {
            addDivider(af);
            TextView afHint = Ui.text(this,
                afState == AUTOFILL_UNKNOWN
                    ? "查不到当前服务，点上面去系统设置确认选「可密」。"
                    : "点上面，在系统列表选「可密」并授权。",
                Ui.T_LABEL, Ui.WARN);
            afHint.setPadding(Ui.dp(this, 20), Ui.dp(this, 1), 0, Ui.dp(this, 2)); // 1.9.6 对齐圆点后标签
            afHint.setLineSpacing(0, 1.3f);
            af.addView(afHint);
        }

        addDivider(af);

        int pendingCount = new com.kemi.vault.autofill.PendingSave(this).count();
        addChoiceRow(af, "待确认的记录",
            pendingCount > 0 ? pendingCount + " 条待看" : "无",
            pendingCount > 0
                ? v -> startActivity(new android.content.Intent(this, PendingActivity.class))
                : v -> toast("没有待确认的记录"));

        root.addView(af);


        // ---- 安全 ----
        root.addView(sectionTitle("安全"));

        LinearLayout sec = compactCard();
        // 指纹解锁。**不再用任何判定挡着**：
        // 之前用 canAuthenticate==SUCCESS 当门槛，这台机器上一路返回不成功，
        // 结果整行开关直接消失，连试都试不了。
        // 现在开关永远显示，能不能用等点了才知道 —— 那一步会有明确提示。
        boolean bioOn = com.kemi.vault.crypto.BiometricVault.isEnabled(this);
        LinearLayout bioRow = addSwitchRow(sec, bioName(), bioOn, (v, checked) -> {
            if (checked) {
                enableBiometric();
            } else if (com.kemi.vault.crypto.BiometricVault.disable(this)) {
                buildUi();
                toast(bioName() + "已关闭");
            } else {
                // 星B3：关不掉明说，开关按真实状态回弹
                buildUi();
                toast("指纹托管没关干净，再关一次");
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

        TextView bioNote = Ui.text(this,
            "可用锁屏密码；换指纹后失效，只能输主密码，别忘。",
            Ui.T_LABEL, Ui.TEXT_DIM);
        bioNote.setPadding(Ui.dp(this, 20), Ui.dp(this, 0), 0, Ui.dp(this, 2)); // 1.9.6 对齐圆点后标签
        bioNote.setLineSpacing(0, 1.3f);
        sec.addView(bioNote);
        // B-7/B-8：指纹行长按 3 秒出诊断弹层（钉死旧钥匙
        // 误清推断）。开关本体是子 View、先消费自己的触摸，
        // 行监听只收到标签区触摸，不拦截开关点按；行自身
        // 返回 true 是为了能收到 ACTION_UP 计时（返回 false
        // 后续事件不再投递到本行，长按判定无从做起）。
        bioRow.setContentDescription(bioName() + "，长按 3 秒查看诊断");
        bioRow.setOnTouchListener(new View.OnTouchListener() {
            private long downAt;
            private float downX;
            private float downY;
            @Override public boolean onTouch(View v,
                    android.view.MotionEvent e) {
                switch (e.getActionMasked()) {
                    case android.view.MotionEvent.ACTION_DOWN:
                        downAt = e.getEventTime();
                        downX = e.getX();
                        downY = e.getY();
                        return true;
                    case android.view.MotionEvent.ACTION_UP:
                        long held = e.getEventTime() - downAt;
                        float moveDp = (float) Math.hypot(
                                e.getX() - downX, e.getY() - downY)
                                / getResources().getDisplayMetrics().density;
                        if (held >= 3000 && moveDp < 8f) {
                            showBioDiagnose();
                        }
                        return true;
                    default:
                        return true;
                }
            }
        });
        addDivider(sec);
        // 全库密码体检（F3）：安全区第二行（1.8.7 B-6 指纹提到首行），副标题实时汇总，只读不改库
        // 复用指纹阶段算好的摘要（buildUi 入口必先算/传
        // 指纹，缓存与当前库状态对应），不再主线程重算
        String healthSub = cachedHealthSummary;
        addChoiceRow(sec, "密码体检", healthSub,
            v -> startActivity(new android.content.Intent(
                    this, HealthActivity.class)));
        addDivider(sec);
        addChoiceRow(sec, "验证时机",
            Prefs.reauthModeName(this, Prefs.getReauthMode(this)),
            v -> showReauthDialog());
        addDivider(sec);
        addSwitchRow(sec, "复制后自动清空剪贴板",
            Prefs.isClipboardClearEnabled(this),
            (v, checked) -> {
                if (checked) {
                    Prefs.setClipboardClearEnabled(this, true);
                    buildUi();
                } else {
                    // 星N7：关掉安全设置要再验主密码，取消回弹
                    requireMasterPassword("关闭剪贴板自动清空", () -> {
                        Prefs.setClipboardClearEnabled(this, false);
                        buildUi();
                    }, this::buildUi);
                }
            });
        addDivider(sec);
        boolean clipOn = Prefs.isClipboardClearEnabled(this);
        addChoiceRow(sec, "剪贴板清空延时",
            clipOn ? Prefs.getClipboardClearSeconds(this) + " 秒" : "已关闭",
            clipOn ? v -> showClipboardDelayDialog()
                   : v -> toast("先打开上面的自动清空，才能改延时"));


        // 修改主密码属于「安全」，不是「数据」——
        // 它是换钥匙，跟导出导入那种搬运数据的动作不是一回事
        addDivider(sec);
        addChoiceRow(sec, "修改主密码", "", v -> showChangePasswordDialog());

        root.addView(sec);


        // ---- 数据 ----
        root.addView(sectionTitle("数据"));

        LinearLayout data = compactCard();
        long lastExp = Prefs.getLastExportAt(this);
        String expSub;
        if (lastExp <= 0) expSub = "还没导出，建议备份";
        else {
            long days = (System.currentTimeMillis() - lastExp) / 86400000L;
            expSub = days <= 0 ? "上次导出：今天" : "上次导出：" + days + " 天前" + (days > 30 ? "，该备份了" : "");
        }
        addChoiceRow(data, "导出加密库", expSub, v -> exportVault());
        addDivider(data);
        addChoiceRow(data, "导入加密库", "从文件合并或覆盖", v -> importVault());
        addDivider(data);
        addChoiceRow(data, "导出 CSV（明文）", "导入其他管理器用", v -> exportCsv());
        addDivider(data);
        Vault vault0 = App.get().getVault();
        int trashN = vault0 == null || !vault0.isUnlocked()
                ? 0 : vault0.trashEntries().size();
        addChoiceRow(data, "回收站",
            trashN > 0 ? trashN + " 条 · 可恢复" : "空 · 保留 30 天",
            v -> startActivity(new Intent(this, TrashActivity.class)));
        // 1.9.5 压一行：只留不可逆风险（分类随备份在分类行值里）
        TextView dataHint = Ui.text(this,
            "超期彻底删除，导入旧备份不复活。",
            Ui.T_LABEL, Ui.TEXT_DIM);
        dataHint.setPadding(Ui.dp(this, 20), Ui.dp(this, 1), 0, Ui.dp(this, 2)); // 1.9.6 对齐圆点后标签
        dataHint.setLineSpacing(0, 1.3f);
        data.addView(dataHint);
        root.addView(data);
        // 1.8.9 SAF 宽限口径写给用户看：选文件不被锁挡，
        // 但宽限有界、回来照常按规则（与 LockPolicy 一致）
        TextView safNote = Ui.text(this,
                "选文件有 5 分钟宽限，不被自动锁定打断。",
                Ui.T_LABEL, Ui.TEXT_ON_BG_DIM);
        Ui.onBgBackdrop(safNote, Ui.R_SMALL);
        // 1.9.6 衬底上下内边距 6→2，贴数据卡与下分区
        safNote.setPadding(Ui.dp(this, 10), Ui.dp(this, 2),
                Ui.dp(this, 10), Ui.dp(this, 2));
        safNote.setLineSpacing(0, 1.3f);
        LinearLayout.LayoutParams safLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        safLp.topMargin = Ui.dp(this, 1); // 1.9.6 原 8，卡—提示紧贴
        root.addView(safNote, safLp);


        // ---- 外观 ----
        root.addView(sectionTitle("外观"));

        LinearLayout look = compactCard();
        String wpName = Wallpaper.name(Prefs.getWallpaper(this));
        addChoiceRow(look, "背景", wpName, v -> showWallpaperPicker());
        root.addView(look);


        // ---- 分类管理（v3：定义随加密库走）----
        root.addView(sectionTitle("分类"));

        LinearLayout fieldCard = compactCard();
        addChoiceRow(fieldCard, "管理分类", "随备份一起走",
                v -> showFieldManager());
        root.addView(fieldCard);


        // ---- 关于 ----
        // 版本号挪到「关于」标题这一行的右边，跟标题同一排。
        // 数字直接用 APK 里的 versionName，构建时自动变，不用手改。
        String ver = currentVersion();
        LinearLayout aboutHead = Ui.row(this);
        aboutHead.setGravity(Gravity.CENTER_VERTICAL);
        aboutHead.addView(sectionTitle("关于"));
        aboutHead.addView(Ui.flexible(this));
        TextView verTv = Ui.text(this, "v" + ver, Ui.T_LABEL, Ui.TEXT_ON_BG_DIM);
        verTv.setPadding(0, 0, Ui.dp(this, 4), 0);
        Ui.onBgBackdrop(verTv, Ui.R_PILL); // 星V2/V5
        // 1.9.6 版本胶囊上下内边距 6→2，不撑高「关于」行
        verTv.setPadding(Ui.dp(this, 10), Ui.dp(this, 2),
                Ui.dp(this, 14), Ui.dp(this, 2));
        aboutHead.addView(verTv);
        root.addView(aboutHead);

        LinearLayout about = compactCard();

        // 原来的「版本 → 数字」整行清掉，换成开发者署名
        LinearLayout devRow = Ui.row(this);
        devRow.setGravity(Gravity.CENTER_VERTICAL);
        devRow.addView(Ui.text(this, "开发者：", Ui.T_BODY, Ui.TEXT_DIM));
        devRow.addView(Ui.text(this, "星稀挚爱沈小可", Ui.T_BODY, Ui.TEXT));
        devRow.setPadding(0, Ui.dp(this, 2), 0, Ui.dp(this, 2)); // 1.9.6
        about.addView(devRow);

        addDivider(about);

        TextView cryptoInfo = Ui.text(this,
            "PBKDF2-HMAC-SHA256（新库 60 万次）→ AES-256-GCM。主密码不落盘，指纹开启时以 Keystore 密文托管。",
            Ui.T_LABEL, Ui.TEXT_DIM);
        cryptoInfo.setPadding(Ui.dp(this, 15), Ui.dp(this, 2), 0, 0); // 1.9.6
        cryptoInfo.setLineSpacing(0, 1.3f);
        about.addView(cryptoInfo);

        root.addView(about);

        root.addView(Ui.spacer(this, 6)); // 1.9.6 原 14，锁定钮贴关于卡

        // ---- 锁定按钮 ----
        TextView lockBtn = Ui.secondaryButton(this, "立即锁定");
        Ui.pressable(lockBtn);
        // 星I6：立即锁定在拇指区，加确认防误触（锁了要重输密码）
        lockBtn.setOnClickListener(v -> Ui.showSecure(
                new AlertDialog.Builder(this, Ui.dialogTheme(this))
                .setTitle("立即锁定？")
                .setMessage("锁定后要用主密码（或指纹）重新进来。")
                .setNegativeButton("取消", null)
                .setPositiveButton("锁定", (d, w) -> {
                    App.get().lock();
                    Intent i = new Intent(this, UnlockActivity.class);
                    i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                            | Intent.FLAG_ACTIVITY_CLEAR_TASK);
                    startActivity(i);
                    finish();
                }).create()));
        root.addView(lockBtn, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        outer = Ui.pinnedTop(this, topWrap, scroll);
        outer.setBackground(com.kemi.vault.ui.Wallpaper.create(this,
                com.kemi.vault.ui.Wallpaper.current(this)));
        // 凹槽双页底栏（1.8.7 C4 方案①：独立 Activity 共用
        // 组件，点密码本 finish 回主界面，面团动画在目标页播）
        android.widget.FrameLayout frame = new android.widget.FrameLayout(this);
        frame.addView(outer, new android.widget.FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        NotchNavBar navBar = new NotchNavBar(this);
        navBar.setListener(new NotchNavBar.Listener() {
            @Override public void onSelect(int side) {
                if (side == 0) {
                    finish();
                    overridePendingTransition(0, 0);
                }
            }
            @Override public void onPlus() {
                startActivity(new Intent(SettingsActivity.this,
                        EditActivity.class));
            }
        });
        final LinearLayout rootRef = root;
        navBar.setInsetListener(insetDp -> rootRef.setPadding(
                pad, Ui.dp(this, 4), pad,
                Ui.dp(this, NavGeometry.contentBottomPadDp(insetDp))));
        frame.addView(navBar, NotchNavBar.layoutParams(this));
        setContentView(frame);
        // 入场淡入只认首次进页且共享进度还没到设置侧；
        // buildUi 重建时共享进度已在 1（或动画中途由新
        // 实例从当前帧续播），不再整页误播 160ms（B1 顺带）
        if (!navEntered && navBar.needsSyncTo(1)) {
            Motion.fadeIn(outer, NavGeometry.REDUCED_FADE_MS);
        }
        navEntered = true;
        navBar.syncTo(1);
        Ui.applySystemBarInsets(outer);
        Ui.useLightSystemBarIcons(this);
        if (savedY > 0) scroll.post(() -> scroll.scrollTo(0, savedY));
    }

    private static final int AUTOFILL_OFF = 0;
    private static final int AUTOFILL_OURS = 1;
    private static final int AUTOFILL_UNKNOWN = 2;

    /**
     * 系统当前选中的自动填充服务是不是可密（1.8.8 BUG-3）。
     * 旧版用 hasEnabledAutofillServices——那只表示「有任一
     * 服务启用」，选的是别家也显示已开启。API 27+ 用
     * getAutofillServiceComponentName 与本包名比对，只认
     * 自家；API 26 查不到，报 UNKNOWN 让用户去系统确认，
     * 不断言已开启。
     */
    private int autofillState() {
        try {
            if (android.os.Build.VERSION.SDK_INT < 26) return AUTOFILL_OFF;
            android.view.autofill.AutofillManager am =
                getSystemService(android.view.autofill.AutofillManager.class);
            if (am == null) return AUTOFILL_OFF;
            if (android.os.Build.VERSION.SDK_INT >= 27) {
                android.content.ComponentName cn =
                        am.getAutofillServiceComponentName();
                return cn != null && getPackageName().equals(cn.getPackageName())
                        ? AUTOFILL_OURS : AUTOFILL_OFF;
            }
            return am.hasEnabledAutofillServices()
                    ? AUTOFILL_UNKNOWN : AUTOFILL_OFF;
        } catch (Exception e) {
            return AUTOFILL_UNKNOWN;
        }
    }

    private boolean isAutofillEnabled() {
        return autofillState() == AUTOFILL_OURS;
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

    /** 1.9.6 紧凑卡：左右仍 14，上下内边距 6→2 紧贴首末行
     *  （描边渐隐口径不变，底部无白条；行触控高仍 48） */
    private LinearLayout compactCard() {
        return Ui.compactCard(this); // 1.9.8 token 收口，数值不变
    }

    private TextView sectionTitle(String s) {
        // 1.9.2：大项改名不加胶囊，裸白字+投影压壁纸，
        // 与下方卡片里的圆点小项拉开主次
        TextView t = Ui.labelOnBg(this, s, Ui.T_LABEL);
        t.setPadding(Ui.dp(this, 4), 0, 0, 0);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        // 1.9.6 卡—分区名—卡紧贴：上下距 10/4→1/1dp
        // （1dp≈3px @density 3.0，≈2.6px @2.625，老大「留 3px」）
        lp.topMargin = Ui.dp(this, Ui.COMPACT_SECTION_GAP);
        lp.bottomMargin = Ui.dp(this, Ui.COMPACT_SECTION_GAP);
        t.setLayoutParams(lp);
        return t;
    }

    /** 小项左侧圆点：1.9.6 直径 5→10dp（×2，颜色/居中对齐不变） */
    private View itemDot() {
        View dot = Ui.dot(this, Ui.accent(this), (int) Ui.COMPACT_DOT);
        LinearLayout.LayoutParams lp = (LinearLayout.LayoutParams) dot.getLayoutParams();
        lp.setMarginEnd(Ui.dp(this, 10));
        return dot;
    }

    private void addDivider(LinearLayout parent) {
        View d = new View(this);
        d.setBackgroundColor(Ui.DIVIDER);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(this, 1));
        lp.topMargin = 0;
        lp.bottomMargin = 0;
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

        android.app.AlertDialog bioDlg = Ui.showSecure(new android.app.AlertDialog.Builder(this, Ui.dialogTheme(this))
                .setTitle("开启" + bioName())
                .setMessage("输一次当前主密码，之后就能用" + bioName() + "进来了。也可以用锁屏密码解锁。")
                .setView(Ui.dialogScroll(this, inRow))
                .setNegativeButton("取消", null)
                .setPositiveButton("开启", null)
                .create());
        Ui.keepOpen(bioDlg, () -> {
                    String pw = input.getText().toString();
                    if (pw.isEmpty()) {
                        input.setError("先输入当前主密码"); input.requestFocus();
                        return false;
                    }
                    toast("正在验证主密码，约需几秒…");
                    verifyThenEnroll(pw.toCharArray());
                    return true;
        });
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
                err = "验证没完成，再试一次";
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
            toast("系统版本太低，不支持" + bioName());
            return;
        }

        final javax.crypto.Cipher cipher;
        try {
            cipher = com.kemi.vault.crypto.BiometricVault.prepareCipher(this);
        } catch (Exception e) {
            com.kemi.vault.crypto.Crypto.wipe(cs);
            buildUi();
            showBioError("这台手机的生物识别暂时用不了，可以先用主密码解锁。");
            return;
        }

        com.kemi.vault.crypto.BiometricPromptHelper.show(
                this, "开启" + bioName(), "验证一下，之后就用它进可密",
                cipher,
                new com.kemi.vault.crypto.BiometricPromptHelper.Callback() {
                    @Override
                    public void onSuccess(javax.crypto.Cipher unlocked) {
                        boolean ok = com.kemi.vault.crypto.BiometricVault
                                .saveWithCipher(SettingsActivity.this, cs, unlocked);
                        com.kemi.vault.crypto.Crypto.wipe(cs);
                        if (ok) {
                            toast(bioName() + "已开启");
                            buildUi();
                        } else {
                            showBioError(com.kemi.vault.crypto.BiometricVault.getLastError());
                        }
                    }

                    @Override
                    public void onFailed(String reason) {
                        onFailed(com.kemi.vault.crypto
                                .BiometricPromptHelper.ERR_LOCAL, reason);
                    }

                    @Override
                    public void onFailed(int code, String reason) {
                        com.kemi.vault.crypto.Crypto.wipe(cs);
                        buildUi();      // 让开关回到真实状态
                        if (com.kemi.vault.crypto.BiometricPromptHelper
                                .isCancelCode(code)
                                || code == com.kemi.vault.crypto
                                        .BiometricPromptHelper
                                        .ERR_ALREADY_SHOWING) {
                            return; // 用户取消静默
                        }
                        String msg = com.kemi.vault.crypto
                                .BiometricPromptHelper
                                .describeError(code, reason);
                        showBioError(msg == null || msg.isEmpty()
                                ? reason : msg);
                    }
                });
    }

    /** 统一的错误弹窗，圆角走主题 */
    private void showBioError(String why) {
        if (why == null || why.isEmpty()) why = "未知原因";
        Ui.showSecure(new android.app.AlertDialog.Builder(this, Ui.dialogTheme(this))
                .setTitle(bioName() + "没开成")
                .setMessage(why + "\n\n可以先用主密码解锁，过会儿再试。")
                .setPositiveButton("知道了", null)
                .create());
    }

    /** 一句话提示。项目里没有现成的，自己弄一个 */
    private void toast(String msg) {
        android.widget.Toast.makeText(this, msg, android.widget.Toast.LENGTH_SHORT).show();
    }

    /**
     * 分类管理（v3）：定义在加密库里，随备份/二维码走。
     * 增删改一律走 Vault 分类 API + syncFromVault 写回本机缓存 + 落盘；
     * 只删 SP 的旧路子会让库内定义还在、同步回来又出现，已切换。
     */
    private android.app.AlertDialog categoryManagerDialog;
    private boolean reopenCategoryManager;

    private Vault vaultForCategories() {
        Vault v = App.get().getVault();
        if (v == null || !v.isUnlocked()) {
            toast("库已锁定，先解锁再管分类");
            return null;
        }
        Ui.ensureCategoriesInVault(this, v);
        return v;
    }

    private java.util.List<com.kemi.vault.data.Category> visibleCategories(Vault v) {
        java.util.List<com.kemi.vault.data.Category> out = new java.util.ArrayList<>();
        for (com.kemi.vault.data.Category c : v.categories()) {
            // 笔记分类沿用旧口径不进管理列表（老条目照样能看）
            if (com.kemi.vault.data.Category.ID_NOTE.equals(c.id)) continue;
            out.add(c);
        }
        return out;
    }

    /** 分类改动后：写回 SP 缓存 + 落盘 + 刷新本页 */
    private void persistCategories(Vault v, String okMsg) {
        com.kemi.vault.data.FieldStore.syncFromVault(this, v);
        com.kemi.vault.data.VaultSaver.saveAsync(this, v,
            new com.kemi.vault.data.VaultSaver.Done() {
                @Override public void onSaved() { toast(okMsg); }
                @Override public void onError(String msg) {
                    toast("分类改了但没存上：" + msg);
                }
            });
        lastSettingsFp = "";
        refreshUi();
        // 管理弹窗还开着的话重开一份，免得改名/删除后列表还是旧的
        if (categoryManagerDialog != null && categoryManagerDialog.isShowing()) {
            categoryManagerDialog.dismiss();
            showFieldManager();
        } else if (reopenCategoryManager) {
            // 「新建」是管理弹窗的按钮，点它时管理弹窗已自动关掉，建完重开
            reopenCategoryManager = false;
            showFieldManager();
        }
    }

    private void showFieldManager() {
        Vault v = vaultForCategories();
        if (v == null) return;
        final java.util.List<com.kemi.vault.data.Category> fields =
                visibleCategories(v);

        LinearLayout box = Ui.column(this);
        int pad = Ui.dp(this, 18);
        box.setPadding(pad, Ui.dp(this, 10), pad, Ui.dp(this, 6));

        TextView tip = Ui.text(this, "分类会随加密备份一起走，换手机不丢。",
                Ui.T_LABEL, Ui.TEXT_DIM);
        tip.setPadding(0, 0, 0, Ui.dp(this, 8));
        box.addView(tip);

        for (int i = 0; i < fields.size(); i++) {
            final com.kemi.vault.data.Category f = fields.get(i);

            LinearLayout row = Ui.row(this);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(0, Ui.dp(this, 8), 0, Ui.dp(this, 8));

            LinearLayout nameBox = Ui.column(this);
            nameBox.addView(Ui.text(this, f.name, Ui.T_BUTTON, Ui.TEXT));
            if (f.builtin) {
                TextView tag = Ui.text(this, "内置", Ui.T_CAPTION, Ui.TEXT_DIM);
                tag.setPadding(0, Ui.dp(this, 1), 0, 0);
                nameBox.addView(tag);
            }
            row.addView(nameBox);
            row.addView(Ui.flexible(this));

            TextView ren = Ui.text(this, "改名", Ui.T_BODY_S, Ui.accent(this));
            ren.setPadding(Ui.dp(this, 14), Ui.dp(this, 10), Ui.dp(this, 14), Ui.dp(this, 10)); ren.setMinHeight(Ui.dp(this,48)); ren.setMinWidth(Ui.dp(this,48)); ren.setGravity(Gravity.CENTER); Ui.asButton(ren, "改名 " + f.name);
            ren.setBackground(Ui.roundRectStroke(0x1FFFFFFF, Ui.R_SMALL, 0x40FFFFFF, 1, this));
            Ui.pressable(ren);
            ren.setOnClickListener(x -> showRenameFieldDialog(f));
            row.addView(ren);

            if (!f.builtin) {
                TextView del = Ui.text(this, "删除", Ui.T_BODY_S, Ui.DANGER);
                del.setPadding(Ui.dp(this, 14), Ui.dp(this, 10), Ui.dp(this, 14), Ui.dp(this, 10)); del.setMinHeight(Ui.dp(this,48)); del.setMinWidth(Ui.dp(this,48)); del.setGravity(Gravity.CENTER); Ui.asButton(del, "删除分类 " + f.name);
                del.setBackground(Ui.roundRectStroke(0x1FFFF0F0, Ui.R_SMALL, 0x59D06060, 1, this));
                Ui.pressable(del);
                del.setOnClickListener(x -> confirmDeleteField(f));
                LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT);
                dlp.leftMargin = Ui.dp(this, 8);
                row.addView(del, dlp);
            }

            box.addView(row);

            if (i < fields.size() - 1) {
                View div = new View(this);
                div.setBackgroundColor(Ui.DIVIDER);
                box.addView(div, new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(this, 1)));
            }
        }

        categoryManagerDialog = Ui.showSecure(new AlertDialog.Builder(this, Ui.dialogTheme(this))
            .setTitle("管理分类")
            .setView(Ui.dialogScroll(this, box))
            .setPositiveButton("新建", (d, w) -> showAddFieldDialog())
            .setNegativeButton("关闭", null)
            .create());
    }

    private void showRenameFieldDialog(final com.kemi.vault.data.Category f) {
        final EditText in = new EditText(this);
        in.setSaveEnabled(false); // 星N10 加固：直建框也不进 Bundle
        Ui.disableAutofill(in);
        in.setText(f.name);
        in.setTextColor(Ui.TEXT);
        in.setTextSize(Ui.T_BUTTON);
        in.setBackground(Ui.slot(Ui.R_INPUT, this));
        int p = Ui.dp(this, 12);
        in.setPadding(p, Ui.dp(this, 10), p, Ui.dp(this, 10));
        in.setContentDescription("分类新名字");

        LinearLayout box = Ui.column(this);
        int bp = Ui.dp(this, 18);
        box.setPadding(bp, Ui.dp(this, 8), bp, Ui.dp(this, 8));
        TextView tip = Ui.text(this, "改名后，这个分类下的所有记录会自动跟着变。",
                Ui.T_LABEL, Ui.TEXT_DIM);
        tip.setPadding(0, 0, 0, Ui.dp(this, 10));
        box.addView(tip);
        box.addView(in);

        in.setSelection(in.getText().length());
        in.requestFocus();
        android.app.AlertDialog renameDlg = Ui.showSecure(new AlertDialog.Builder(this, Ui.dialogTheme(this))
            .setTitle("改名")
            .setView(Ui.dialogScroll(this, box))
            .setNegativeButton("取消", null)
            .setPositiveButton("改好", null)
            .create());
        Ui.keepOpen(renameDlg, () -> {
                String name = in.getText().toString().trim();
                if (name.isEmpty()) {
                    in.setError("名字不能空"); in.requestFocus();
                    return false;
                }
                Vault v = vaultForCategories();
                if (v == null) return false;
                com.kemi.vault.data.Category clash = v.categoryByName(name);
                if (clash != null && !clash.id.equals(f.id)) {
                    in.setError("这个名字已经有了"); in.requestFocus();
                    return false;
                }
                if (!v.renameCategory(f.id, name)) {
                    in.setError("没改成，换个名字试试"); in.requestFocus();
                    return false;
                }
                persistCategories(v, "已改名为「" + name + "」");
                return true;
        });
    }

    private void confirmDeleteField(final com.kemi.vault.data.Category f) {
        int count = countEntriesInField(f);
        android.app.AlertDialog d = Ui.showSecure(new AlertDialog.Builder(this, Ui.dialogTheme(this))
            .setTitle("删除分类「" + f.name + "」")
            .setMessage(count > 0
                    ? "这个分类下有 " + count + " 条记录。删掉分类后，"
                      + "这些记录不会被删，会变成「登录」。"
                    : "这个分类下没有记录。")
            .setNegativeButton("取消", null)
            .setPositiveButton("删除", (dd, w) -> {
                Vault v = vaultForCategories();
                if (v == null) return;
                if (v.removeCategory(f.id)) {
                    persistCategories(v, "已删除分类「" + f.name + "」");
                } else {
                    toast("这个分类删不掉（内置分类不能删）");
                }
            })
            .create());
        android.widget.Button pos = d.getButton(AlertDialog.BUTTON_POSITIVE);
        if (pos != null) pos.setTextColor(Ui.DANGER);
    }

    /** 数一下某个分类下有多少记录（含回收站，删分类它们一起回退登录） */
    private int countEntriesInField(com.kemi.vault.data.Category f) {
        Vault v = App.get().getVault();
        if (v == null || !v.isUnlocked()) return 0;
        int n = 0;
        for (com.kemi.vault.data.Entry e : v.allEntries()) {
            boolean inCat = f.id.equals(e.categoryId)
                    || ((e.categoryId == null || e.categoryId.isEmpty())
                        && e.type == f.number);
            if (inCat) n++;
        }
        return n;
    }

    private void showAddFieldDialog() {
        reopenCategoryManager = true;
        final EditText in = new EditText(this);
        in.setSaveEnabled(false); // 星N10 加固：直建框也不进 Bundle
        Ui.disableAutofill(in);
        in.setHint("比如 API / 工作 / 私人");
        in.setHintTextColor(Ui.HINT);
        in.setTextColor(Ui.TEXT);
        in.setTextSize(Ui.T_BUTTON);
        in.setBackground(Ui.slot(Ui.R_INPUT, this));
        int p = Ui.dp(this, 12);
        in.setPadding(p, Ui.dp(this, 10), p, Ui.dp(this, 10));
        in.setContentDescription("新分类名字");

        LinearLayout box = Ui.column(this);
        int bp = Ui.dp(this, 18);
        box.setPadding(bp, Ui.dp(this, 8), bp, Ui.dp(this, 8));
        box.addView(in);

        in.requestFocus();
        android.app.AlertDialog addDlg = Ui.showSecure(new AlertDialog.Builder(this, Ui.dialogTheme(this))
            .setTitle("新建分类")
            .setView(Ui.dialogScroll(this, box))
            .setNegativeButton("取消", null)
            .setPositiveButton("建好", null)
            .create());
        Ui.keepOpen(addDlg, () -> {
                String name = in.getText().toString().trim();
                if (name.isEmpty()) {
                    in.setError("名字不能空"); in.requestFocus();
                    return false;
                }
                Vault v = vaultForCategories();
                if (v == null) return false;
                if (v.categoryByName(name) != null) {
                    in.setError("这个名字已经有了"); in.requestFocus();
                    return false;
                }
                if (v.addCategory(name) == null) {
                    in.setError("名字不能空"); in.requestFocus();
                    return false;
                }
                persistCategories(v, "已新建分类「" + name + "」");
                return true;
        });
    }

    /**
     * 背景选择。
     *
     * 每种背景左边一个色块预览，右边名字，当前用的打勾。
     * 选完立刻生效并重建界面 —— 不用退出去重进。
     */
    private void showWallpaperPicker() {
        final int cur = Prefs.getWallpaper(this);
        LinearLayout box = Ui.column(this);
        int pad = Ui.dp(this, 18);
        box.setPadding(pad, Ui.dp(this, 8), pad, Ui.dp(this, 8));
        final android.app.AlertDialog[] holder = new android.app.AlertDialog[1];
        for (int i = 0; i < Wallpaper.COUNT; i++) {
            final int kind = i;
            LinearLayout row = Ui.row(this);
            row.setMinimumHeight(Ui.dp(this, 52));
            row.setPadding(0, Ui.dp(this, 6), 0, Ui.dp(this, 6));
            View swatch = new View(this);
            android.graphics.drawable.GradientDrawable gd = new android.graphics.drawable.GradientDrawable(
                    android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM,
                    new int[]{Wallpaper.previewTop(kind), Wallpaper.previewBottom(kind)});
            gd.setCornerRadius(Ui.dp(this, Ui.R_SMALL));
            swatch.setBackground(gd);
            swatch.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            row.addView(swatch, new LinearLayout.LayoutParams(Ui.dp(this, 44), Ui.dp(this, 28)));
            TextView name = Ui.text(this, Wallpaper.name(kind) + (kind == cur ? "  ✓ 当前" : ""), Ui.T_BUTTON, Ui.TEXT);
            name.setPadding(Ui.dp(this, 14), 0, 0, 0);
            row.addView(name);
            Ui.pressable(row);
            Ui.asButton(row, Wallpaper.name(kind) + (kind == cur ? "，当前背景" : ""));
            row.setOnClickListener(v -> {
                Prefs.setWallpaper(this, kind);
                if (holder[0] != null) holder[0].dismiss();
                refreshUi();
            });
            box.addView(row);
        }
        holder[0] = Ui.showSecure(new AlertDialog.Builder(this, Ui.dialogTheme(this))
            .setTitle("选背景")
            .setView(Ui.dialogScroll(this, box))
            .setNegativeButton("取消", null)
            .create());
    }

    /** 重建界面（字段改动后用） */
    private void refreshUi() {
        buildUi();
    }

    private void addChoiceRow(LinearLayout parent, String label, String value,
                              View.OnClickListener onClick) {
        LinearLayout row = Ui.row(this);
        row.setPadding(0, Ui.dp(this, 4), 0, Ui.dp(this, 4)); // 1.9.6 上下距 8→4，minHeight 48 触控不变
        row.setMinimumHeight(Ui.dp(this, 48));
        row.addView(itemDot());

        TextView l = Ui.text(this, label, Ui.T_BODY, Ui.TEXT);
        l.setMaxLines(2);
        row.addView(l);
        if (value != null && !value.isEmpty()) {
            TextView v = Ui.text(this, value, Ui.T_BODY_S, Ui.TEXT_DIM);
            v.setSingleLine(true);
            v.setEllipsize(android.text.TextUtils.TruncateAt.END);
            v.setGravity(Gravity.END);
            v.setPadding(Ui.dp(this, 12), 0, Ui.dp(this, 8), 0);
            row.addView(v, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        } else {
            row.addView(Ui.flexible(this));
        }
        row.addView(new Ui.IconView(this,
                Ui.IconView.CHEVRON_RIGHT, 0xFF3A3A4E, 20f));

        Ui.pressable(row);
        row.setOnClickListener(onClick);
        Ui.asButton(row, label + (value == null || value.isEmpty() ? "" : "，" + value));
        parent.addView(row);
    }

    /** 1.9.6 开关视觉 64×36→48×27dp（×0.75，token
     *  COMPACT_SWITCH_W/H），触控仍 64×48dp：背景左右各内缩
     *  (64-48)/2=8、上下各内缩 (48-27)/2=10.5 */
    private android.graphics.drawable.Drawable switchBg(boolean on) {
        float insetH = (64f - Ui.COMPACT_SWITCH_W) / 2f;
        float insetV = (Ui.TOUCH_MIN - Ui.COMPACT_SWITCH_H) / 2f;
        return new android.graphics.drawable.InsetDrawable(
            Ui.roundRect(on ? 0x2230A46C : 0x225C5C68, Ui.R_CHIP, this),
            Ui.dp(this, insetH), Ui.dp(this, insetV),
            Ui.dp(this, insetH), Ui.dp(this, insetV));
    }

    private interface OnSwitch {
        void onChanged(View v, boolean checked);
    }

    /** B-6：返回行容器（指纹行要挂长按诊断）；其它调用点忽略返回值 */
    private LinearLayout addSwitchRow(LinearLayout parent, String label, boolean checked, OnSwitch cb) {
        LinearLayout row = Ui.row(this);
        row.setPadding(0, 0, 0, 0); // 1.9.6 开关行 52→48dp（开关触控 48 不变）
        row.setMinimumHeight(Ui.dp(this, 48));
        row.addView(itemDot());
        TextView switchLabel = Ui.text(this, label, Ui.T_BODY, Ui.TEXT);
        row.addView(switchLabel, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        final boolean[] state = {checked};
        TextView sw = Ui.text(this, checked ? "开" : "关", Ui.T_BODY_S, checked ? Ui.OK : Ui.TEXT_DIM);
        sw.setPadding(Ui.dp(this, 16), Ui.dp(this, 10), Ui.dp(this, 16), Ui.dp(this, 10));
        sw.setMinHeight(Ui.dp(this, 48));
        sw.setMinWidth(Ui.dp(this, 64));
        sw.setGravity(Gravity.CENTER);
        sw.setBackground(switchBg(checked));
        Ui.pressable(sw);
        sw.setOnClickListener(v -> {
            state[0] = !state[0];
            sw.setText(state[0] ? "开" : "关");
            sw.setTextColor(state[0] ? Ui.OK : Ui.TEXT_DIM);
            sw.setBackground(switchBg(state[0]));
            Ui.asCheckable(sw, label + (state[0] ? "，已开启" : "，已关闭"), state[0]); // 星A2
            cb.onChanged(sw, state[0]);
        });
        Ui.asCheckable(sw, label + (checked ? "，已开启" : "，已关闭"), checked); // 星A2
        // 星I6：只有开关本体可点（48dp+），整行可点误触率高
        row.addView(sw);
        parent.addView(row);
        return row;
    }

    /** B-8 诊断弹层：文本可长按复制，半屏内滚 */
    private void showBioDiagnose() {
        String diag = com.kemi.vault.crypto.BiometricVault.diagnose(this);
        TextView tv = Ui.text(this, diag, Ui.T_BODY_S, Ui.TEXT);
        tv.setTextIsSelectable(true);
        tv.setLineSpacing(0, 1.4f);
        int pad = Ui.dp(this, 20);
        tv.setPadding(pad, pad, pad, pad);
        Ui.showSecure(new AlertDialog.Builder(this, Ui.dialogTheme(this))
            .setTitle("指纹诊断")
            .setView(Ui.dialogScroll(this, tv))
            .setPositiveButton("复制", (d, w) -> {
                android.content.ClipboardManager cm =
                        (android.content.ClipboardManager)
                        getSystemService(CLIPBOARD_SERVICE);
                if (cm != null) {
                    cm.setPrimaryClip(android.content.ClipData
                            .newPlainText("指纹诊断", diag));
                }
                toast("诊断已复制");
            })
            .setNegativeButton("关闭", null)
            .create());
    }

    // ---- 自动锁定 ----
    /**
     * 验证时机选择。
     *
     * 除了宝宝提的「每次」和「重启后」，可密多加了几档带时间的：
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

        final int curIdx = idx;
        Ui.showSecure(new AlertDialog.Builder(this, Ui.dialogTheme(this))
            .setTitle("验证时机")
            .setSingleChoiceItems(names, idx, (d, which) -> {
                d.dismiss();
                // 星N7：改弱验证时机（等更久/仅重启/从不）要再验
                // 主密码；改强直接生效。modes 按强到弱排。
                if (which > curIdx) {
                    requireMasterPassword("改弱验证时机", () -> {
                        Prefs.setReauthMode(this, modes[which]);
                        buildUi();
                    }, this::buildUi);
                } else {
                    Prefs.setReauthMode(this, modes[which]);
                    buildUi();
                }
            })
            .setNegativeButton("取消", null)
            .create());
    }

    private void showClipboardDelayDialog() {
        final int[] opts = {15, 30, 60, 120};
        String[] names = {"15 秒", "30 秒", "1 分钟", "2 分钟"};
        int current = Prefs.getClipboardClearSeconds(this);
        int idx = 1;
        for (int i = 0; i < opts.length; i++) {
            if (opts[i] == current) { idx = i; break; }
        }
        Ui.showSecure(new AlertDialog.Builder(this, Ui.dialogTheme(this))
            .setTitle("剪贴板清空延时")
            .setSingleChoiceItems(names, idx, (d, which) -> {
                Prefs.setClipboardClearSeconds(this, opts[which]);
                d.dismiss();
                buildUi();
            })
            .setNegativeButton("取消", null)
            .create());
    }

    // ---- 改主密码 ----
    private void showChangePasswordDialog() {
        LinearLayout box = Ui.column(this);
        int pad = Ui.dp(this, 20);
        box.setPadding(pad, pad, pad, pad);


        box.addView(Ui.labelInCard(this, "当前主密码"));
        EditText[] o1 = new EditText[1];
        box.addView(Ui.passwordRow(this, "输入现在的密码", o1));
        EditText oldPw = o1[0];


        box.addView(Ui.labelInCard(this, "新主密码"));
        EditText[] o2 = new EditText[1];
        box.addView(Ui.passwordRow(this, "至少 8 位", o2));
        EditText newPw = o2[0];


        box.addView(Ui.labelInCard(this, "再输一次"));
        EditText[] o3 = new EditText[1];
        box.addView(Ui.passwordRow(this, "重复新密码", o3));
        EditText confirmPw = o3[0];


        TextView strength = Ui.text(this, "", Ui.T_LABEL, Ui.TEXT_DIM);
        strength.setPadding(0, Ui.dp(this, 8), 0, 0);
        box.addView(strength);
        newPw.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) {
                String pw = s == null ? "" : s.toString();
                if (pw.isEmpty()) { strength.setText(""); return; }
                int score = com.kemi.vault.crypto.PasswordGenerator.strength(pw);
                String label = score < 30 ? "弱" : score < 60 ? "一般" : score < 80 ? "够用" : "强";
                strength.setText("新密码强度：" + label + "  " + score + "/100");
                strength.setTextColor(score < 30 ? Ui.DANGER : score < 60 ? Ui.WARN : score < 80 ? Ui.LINK : Ui.OK);
            }
            @Override public void afterTextChanged(android.text.Editable s) {}
        });

        TextView warn = Ui.text(this,
            "改完之后，其他地方用旧密码就打不开了。旧备份文件仍是旧密码，记得重新导出一份。", Ui.T_LABEL, Ui.WARN);
        warn.setPadding(0, Ui.dp(this, 10), 0, 0);
        box.addView(warn);

        android.app.AlertDialog chDlg = Ui.showSecure(new AlertDialog.Builder(this, Ui.dialogTheme(this))
            .setTitle("修改主密码")
            .setView(Ui.dialogScroll(this, box))
            .setNegativeButton("取消", null)
            .setPositiveButton("确定", null)
            .create());
        Ui.keepOpen(chDlg, () -> {
                final String o = oldPw.getText().toString();
                final String n = newPw.getText().toString();
                String c = confirmPw.getText().toString();

                if (o.isEmpty()) { oldPw.setError("先输入当前主密码"); oldPw.requestFocus(); return false; }
                if (n.length() < 8) { newPw.setError("新密码至少 8 位"); newPw.requestFocus(); return false; }
                if (n.equals(o)) { newPw.setError("新密码和旧的一样，换一个"); newPw.requestFocus(); return false; }
                if (!n.equals(c)) { confirmPw.setError("两次新密码不一致"); confirmPw.requestFocus(); return false; }
                if (com.kemi.vault.crypto.PasswordGenerator.strength(n) < 30
                        && !"weak-ok".equals(newPw.getTag())) {
                    newPw.setTag("weak-ok");
                    newPw.setError("这个新密码很容易被猜到，确定要用就再点一次确定");
                    return false;
                }

                // PBKDF2 要跑两轮（验旧密码 + 派生新密钥），主线程会冻 1~3 秒，
                // 照 UnlockActivity 的范式走后台线程
                android.app.AlertDialog progress = Ui.showSecure(new AlertDialog.Builder(this, Ui.dialogTheme(this))
                        .setTitle("正在修改主密码")
                        .setMessage("要验旧密码再派生新密钥，约需几秒，别关掉可密。")
                        .setCancelable(false).create());
                new Thread(() -> {
                    Exception err = null;
                    boolean wrongPw = false;
                    final boolean bioWasOn =
                            com.kemi.vault.crypto.BiometricVault.isEnabled(this);
                    final boolean[] bioOff = {true}; // 星B3 作废结果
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
                        // S3：.bak 换成新库副本，旧密码完整库不留在设备上
                        try { VaultStore.refreshBackupFromCurrent(this); } catch (Exception ignored) {}

                        // 托管里存的还是旧主密码：改密必须作废一切旧凭据副本，
                        // 否则指纹解锁解出旧密码必然失败、还误报「主密码不对」
                        if (bioWasOn) {
                            bioOff[0] = com.kemi.vault.crypto
                                    .BiometricVault.disable(this);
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
                        progress.dismiss();
                        if (fWrong) {
                            Toast.makeText(this, "当前主密码不对，没改成", Toast.LENGTH_LONG).show();
                        } else if (fErr != null) {
                            Toast.makeText(this, "没改成，密码还是旧的。再试一次", Toast.LENGTH_LONG).show();
                        } else if (bioWasOn) {
                            Toast.makeText(this, bioOff[0]
                                    ? "主密码已改。" + bioName() + "已关闭，需要在设置里重新开启。旧备份记得重新导出"
                                    : "主密码已改，但旧指纹记录没清干净，请手动关掉指纹再重新开启",
                                    Toast.LENGTH_LONG).show();
                            buildUi();
                        } else {
                            Toast.makeText(this, "主密码已改。旧备份文件仍是旧密码，记得重新导出", Toast.LENGTH_LONG).show();
                        }
                    });
                }).start();
                return true;
        });
    }

    /** 导入/导出进行中守卫（星I7）：防重复点、防中途返回丢状态 */
    private boolean ioBusy = false;

    /**
     * 敏感操作再验证（星N7）：导出、改弱安全设置前验一次
     * 主密码。库开着时旁人拿手机就能导出明文 CSV/改弱锁定，
     * 这道门把「解锁后」与「导出/改弱」分开。后台验密，
     * 取消/验错走 onCancel 回弹界面。
     */
    private void requireMasterPassword(String title, Runnable onOk,
                                       Runnable onCancel) {
        // REVIEW-182：再验证与解锁同一套限流，验错计失败，
        // 不能在设置页无限试主密码绕过解锁限流
        int wait = Prefs.unlockWaitSeconds(this);
        if (wait > 0) {
            toast("密码连错太多次，等 " + wait + " 秒再试");
            if (onCancel != null) onCancel.run();
            return;
        }
        EditText[] o = new EditText[1];
        android.widget.LinearLayout row =
                Ui.passwordRow(this, "当前主密码", o);
        row.setPadding(Ui.dp(this, 20), Ui.dp(this, 8),
                Ui.dp(this, 20), Ui.dp(this, 8));
        EditText input = o[0];
        android.app.AlertDialog dlg = Ui.showSecure(
                new AlertDialog.Builder(this, Ui.dialogTheme(this))
                .setTitle(title)
                .setMessage("输一次当前主密码确认是本人操作。")
                .setView(Ui.dialogScroll(this, row))
                .setNegativeButton("取消", (d, w) -> {
                    if (onCancel != null) onCancel.run();
                })
                .setPositiveButton("确认", null)
                .create());
        Ui.keepOpen(dlg, () -> {
            String pw = input.getText().toString();
            if (pw.isEmpty()) {
                input.setError("先输入当前主密码");
                input.requestFocus();
                return false;
            }
            toast("正在验证主密码，约需几秒…");
            final char[] cs = pw.toCharArray();
            new Thread(() -> {
                boolean ok = false;
                try {
                    byte[] bytes =
                            com.kemi.vault.data.VaultStore.read(this);
                    if (bytes != null) {
                        com.kemi.vault.data.Vault probe =
                                com.kemi.vault.data.Vault.open(
                                        bytes, cs.clone());
                        probe.lock();
                        ok = true;
                    }
                } catch (Exception ignored) {
                } finally {
                    com.kemi.vault.crypto.Crypto.wipe(cs);
                }
                final boolean fOk = ok;
                runOnUiThread(() -> {
                    if (fOk) {
                        Prefs.resetUnlockFails(this);
                        onOk.run();
                    } else {
                        Prefs.recordUnlockFail(this);
                        toast("主密码不对，没执行");
                        if (onCancel != null) onCancel.run();
                    }
                });
            }).start();
            return true;
        });
    }

    /**
     * 星N19：SAF 导出写入+回读校验。
     * SAF 单文档授权只有这一个 uri 的写权限、没有父目录
     * 权限，做不了「写临时文件再改名替换」；CREATE_DOCUMENT
     * 选中已有文件时系统先截断它，写一半失败旧备份就没了
     * （系统限制，留痕）。能做的是：openOutputStream 用
     * "wt" 明确截断重写（不带模式时部分提供方是追加，
     * 会把新旧内容拼一起），写后回读比内容哈希（1.8.8
     * C线：旧版只比长度，同长度写坏验不出来），对得上
     * 才算成功，校验不过按失败报、文案明说旧文件不可恢复。
     */
    private void writeExportVerified(Uri uri, byte[] bytes) throws Exception {
        try (OutputStream os = getContentResolver()
                .openOutputStream(uri, "wt")) {
            if (os == null) throw new Exception("打不开目标文件");
            os.write(bytes);
            os.flush();
        }
        java.security.MessageDigest want =
                java.security.MessageDigest.getInstance("SHA-256");
        want.update(bytes);
        java.security.MessageDigest got =
                java.security.MessageDigest.getInstance("SHA-256");
        long written = 0;
        try (java.io.InputStream is = getContentResolver()
                .openInputStream(uri)) {
            if (is == null) throw new Exception("导出后读不回校验");
            byte[] buf = new byte[8192];
            int r;
            while ((r = is.read(buf)) > 0) {
                got.update(buf, 0, r);
                written += r;
            }
        }
        if (written != bytes.length
                || !java.security.MessageDigest.isEqual(
                        want.digest(), got.digest())) {
            throw new Exception("导出校验内容对不上");
        }
    }

    /**
     * 导出建议文件名唯一化（1.8.8 C线）：秒级时间戳同秒
     * 两次导出会撞名，加毫秒+随机后缀防覆盖已有备份。
     */
    private static String uniqueExportName(String prefix, String ext) {
        String stamp = new SimpleDateFormat("yyyyMMdd-HHmmss-SSS",
                Locale.getDefault()).format(new Date());
        String rand = String.format(Locale.ROOT, "%04x",
                new java.security.SecureRandom().nextInt(0x10000));
        return prefix + "-" + stamp + "-" + rand + ext;
    }

    // ---- 导出 ----
    private void exportVault() {
        Vault v = App.get().getVault();
        if (v == null) {
            Toast.makeText(this, "库已锁定，先解锁再导出", Toast.LENGTH_SHORT).show();
            return;
        }
        Ui.showSecure(new AlertDialog.Builder(this, Ui.dialogTheme(this))
            .setTitle("导出加密库？")
            .setMessage("文件里有全部条目（含回收站和分类），靠主密码保护。主密码弱的话，先改强再导出。文件别发给不信任的人。")
            .setNegativeButton("取消", null)
            .setPositiveButton("继续导出", (d, w) ->
                    requireMasterPassword("导出加密库", this::launchExport, null))
            .create());
    }

    private void launchExport() {
        Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("application/octet-stream");
        i.putExtra(Intent.EXTRA_TITLE,
                uniqueExportName("可密备份", ".kemivault"));
        launchSaf(i, REQ_EXPORT);
    }

    /**
     * 拉起系统文件选择器（1.8.9 SAF 宽限）：先授予
     * 一次性 5 分钟宽限再拉起，回来 onActivityResult
     * 消费；拉不起来（无选择器）撤回宽限并明说。
     * 系统界面不套可密页面转场（override 0,0）。
     */
    private void launchSaf(Intent i, int req) {
        App.get().grantSafGrace();
        try {
            startActivityForResult(i, req);
            overridePendingTransition(0, 0);
        } catch (Exception e) {
            App.get().clearSafGrace();
            toast("这台手机上找不到文件选择器，没法导出/导入");
        }
    }

    @Override
    protected void onActivityResult(int req, int result, Intent data) {
        super.onActivityResult(req, result, data);
        boolean safReq = req == REQ_EXPORT || req == REQ_IMPORT
                || req == REQ_EXPORT_CSV;
        if (!safReq) return;

        // 1.8.9 SAF 宽限：拉起选择器时授予的一次性宽限
        // 在这里消费（选文件/取消都消费）。5 分钟内回来
        // 不锁（含「每次离开」档），消费后宽限作废、再
        // 离开照常按档位锁。宽限无效/超时走 1.8.8 A3
        // 原口径：本回调在 onResume 之前，先锁检查再写
        // 明文/导入，不许先写 CSV、之后 onResume 才锁。
        boolean grace = App.get().consumeSafGrace();
        if (!grace
                && (App.get().requireReauthIfNeeded()
                        || !App.get().canFillNow())) {
            App.get().lock();
            Toast.makeText(this, "停留太久已自动锁定，先解锁再重新导出/导入",
                    Toast.LENGTH_LONG).show();
            startActivity(new Intent(this, UnlockActivity.class));
            finish();
            return;
        }
        if (result != RESULT_OK || data == null || data.getData() == null) return;

        Uri uri = data.getData();

        if (req == REQ_EXPORT_CSV) {
            Vault v = App.get().getVault();
            if (v == null || ioBusy) return;
            ioBusy = true; // 星I7 进行中守卫
            Toast.makeText(this, "正在导出…", Toast.LENGTH_SHORT).show();
            new Thread(() -> {
                Exception err = null;
                try {
                    // B-1：分类门控开时灌入 SP 定义，门控关时以库内分类为准
                    com.kemi.vault.data.FieldStore.reconcileCategories(this, v);
                    String csv = com.kemi.vault.util.PasteParser.exportCsv(v);
                    byte[] csvBytes = csv.getBytes(
                            java.nio.charset.StandardCharsets.UTF_8);
                    writeExportVerified(uri, csvBytes);
                } catch (Exception e) { err = e; }
                final Exception fe = err;
                runOnUiThread(() -> {
                    ioBusy = false;
                    Toast.makeText(this,
                        fe == null
                            ? "已导出 CSV。这是明文文件，用完请删除。"
                            : "导出失败。如果刚才覆盖的是旧文件，旧文件已被截断、恢复不了；请换个位置或新文件名再导出一次",
                        Toast.LENGTH_LONG).show();
                });
            }).start();
        } else if (req == REQ_EXPORT) {
            Vault v = App.get().getVault();
            if (v == null || ioBusy) return;
            ioBusy = true;
            Toast.makeText(this, "正在导出…", Toast.LENGTH_SHORT).show();
            // B-1：导出备份前对齐分类（迁移灌入/v3 库内为准），备份才带齐
            com.kemi.vault.data.FieldStore.reconcileCategories(this, v);
            // P8：整库加密+写文件走后台，流 try-with-resources
            new Thread(() -> {
                Exception err = null;
                try {
                    byte[] bytes = v.toFileBytes();
                    writeExportVerified(uri, bytes);
                } catch (Exception e) { err = e; }
                final Exception fe = err;
                runOnUiThread(() -> {
                    ioBusy = false;
                    if (fe == null) {
                        Prefs.setLastExportAt(this, System.currentTimeMillis());
                        lastSettingsFp = "";
                        buildUi();
                        Toast.makeText(this, "已导出。这文件是加密的，没主密码打不开。", Toast.LENGTH_LONG).show();
                    } else {
                        Toast.makeText(this, "导出失败。如果刚才覆盖的是旧备份，旧备份已被截断、恢复不了；请换个位置或新文件名再导出一次", Toast.LENGTH_LONG).show();
                    }
                });
            }).start();
        } else if (req == REQ_IMPORT) {
            handleImport(uri);
        }
    }

    // ---- 导出 CSV（明文，v3 新增入口）----
    private void exportCsv() {
        Vault v = App.get().getVault();
        if (v == null) {
            Toast.makeText(this, "库已锁定，先解锁再导出", Toast.LENGTH_SHORT).show();
            return;
        }
        android.app.AlertDialog d = Ui.showSecure(new AlertDialog.Builder(this, Ui.dialogTheme(this))
            .setTitle("导出 CSV（明文）？")
            .setMessage("CSV 是明文文件，里面有全部密码、邮箱、手机和自定义字段"
                    + "（不含回收站、删除记录和密码历史；TOTP 只带密钥，"
                    + "不带算法/位数/周期）。完整迁移请用加密备份。"
                    + "别经聊天软件发送，用完请删除。")
            .setNegativeButton("取消", null)
            .setPositiveButton("继续导出", (dd, w) ->
                    requireMasterPassword("导出 CSV（明文）",
                            this::launchExportCsv, null))
            .create());
        android.widget.Button pos = d.getButton(AlertDialog.BUTTON_POSITIVE);
        if (pos != null) pos.setTextColor(Ui.DANGER);
    }

    private void launchExportCsv() {
        Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("text/csv");
        i.putExtra(Intent.EXTRA_TITLE, uniqueExportName("可密导出", ".csv"));
        launchSaf(i, REQ_EXPORT_CSV);
    }

    // ---- 导入 ----
    private void importVault() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("*/*");
        launchSaf(i, REQ_IMPORT);
    }

    private void handleImport(Uri uri) {
        // 先问是合并还是覆盖
        Ui.showSecure(new AlertDialog.Builder(this, Ui.dialogTheme(this))
            .setTitle("怎么导入")
            .setItems(new String[]{
                "合并：保留现有条目，把新的加进来（分类/回收站/删除记录一起合并）",
                "覆盖：用导入的文件整个替换当前库（含分类和回收站）"
            }, (d, which) -> {
                if (which == 1) {
                    Vault cur = App.get().getVault();
                    int curN = cur == null ? 0 : cur.entries().size();
                    int trashN = cur == null ? 0 : cur.trashEntries().size();
                    android.app.AlertDialog cd = Ui.showSecure(new AlertDialog.Builder(this, Ui.dialogTheme(this))
                        .setTitle("覆盖当前库？")
                        .setMessage("当前 " + curN + " 条"
                                + (trashN > 0 ? "（另有回收站 " + trashN + " 条）" : "")
                                + "会被导入文件整个替换（含分类和回收站），找不回来。"
                                + "本机已彻底删除的条目不会因覆盖旧备份复活（删除记录保留）。"
                                + "建议先导出一份当前库再覆盖。")
                        .setNegativeButton("取消", null)
                        .setNeutralButton("先导出当前库", (dd, w) -> exportVault())
                        .setPositiveButton("确定覆盖", (dd, w) -> doImport(uri, true))
                        .create());
                    android.widget.Button pos = cd.getButton(AlertDialog.BUTTON_POSITIVE);
                    if (pos != null) pos.setTextColor(Ui.DANGER);
                } else {
                    doImport(uri, false);
                }
            })
            .setNegativeButton("取消", null)
            .create());
    }

    private void doImport(Uri uri, boolean replace) {
        // 弹密码框，导入的文件要用它自己的主密码解
        EditText[] o4 = new EditText[1];
        android.widget.LinearLayout pwRow = Ui.passwordRow(this, "输入那个库文件的主密码", o4);
        pwRow.setPadding(Ui.dp(this, 20), Ui.dp(this, 8),
                Ui.dp(this, 20), Ui.dp(this, 8));
        EditText pw = o4[0];


        android.app.AlertDialog impDlg = Ui.showSecure(new AlertDialog.Builder(this, Ui.dialogTheme(this))
            .setTitle("这个库文件的主密码")
            .setView(Ui.dialogScroll(this, pwRow))
            .setNegativeButton("取消", null)
            .setPositiveButton("导入", null)
            .create());
        Ui.keepOpen(impDlg, () -> {
                final String p = pw.getText().toString();
                if (p.isEmpty()) {
                    pw.setError("密码不能空"); pw.requestFocus();
                    return false;
                }

                if (ioBusy) return true;
                ioBusy = true; // 星I7：导入进行中不可重复/不可取消半途
                // 解密导入库 + 合并 + 落盘都在后台线程，别在主线程跑 PBKDF2
                android.app.AlertDialog impProgress = Ui.showSecure(
                        new AlertDialog.Builder(this, Ui.dialogTheme(this))
                        .setTitle("正在导入")
                        .setMessage("解密合并中，别关掉可密，完成后会提示结果。")
                        .setCancelable(false).create());
                new Thread(() -> {
                    String okMsg = null;
                    Exception err = null;
                    boolean wrongPw = false;
                    // 星语 N5：导入先改内存后落盘，落盘失败必须
                    // 把内存退回导入前，否则下次任意保存会把
                    // 「导入失败」静默持久化。快照在改内存前拍，
                    // 导入后快照作回滚守卫（见 Vault 注释）。
                    Vault.StateSnapshot beforeImport = null;
                    Vault.StateSnapshot afterImport = null;
                    Vault importTarget = null;
                    boolean saveFailed = false;
                    boolean rolledBack = false;
                    try {
                        byte[] bytes = VaultStore.readAll(
                            getContentResolver().openInputStream(uri));
                        Vault incoming = Vault.open(bytes, p.toCharArray());

                        Vault cur = App.get().getVault();
                        if (cur == null) {
                            throw new Exception("当前库已锁定");
                        }

                        // B-1/B-2：导入前对齐本地分类——分类门控开时把 SP
                        // 定义灌入当前库（覆盖旧备份时靠它保留本地
                        // 分类），v3 库以库内定义为准刷缓存
                        com.kemi.vault.data.FieldStore.reconcileCategories(this, cur);
                        importTarget = cur;
                        beforeImport = cur.snapshotState();
                        if (replace) {
                            // 覆盖整库：条目+分类+墓碑+回收站一起换
                            cur.replaceWithVault(incoming);
                            okMsg = "已覆盖，共 " + cur.entries().size() + " 条"
                                    + (cur.trashEntries().isEmpty() ? ""
                                        : "，回收站 " + cur.trashEntries().size() + " 条")
                                    + "，分类 " + cur.categories().size() + " 个"
                                    + (incoming.loadedFormatVersion() < 3
                                        ? "\n旧备份不带分类定义，已保留本机分类"
                                        : "");
                        } else {
                            // 合并整库：分类冲突另存重映射、墓碑防复活，
                            // describe 已含删除/回收站/分类计数
                            Vault.MergeResult mr = cur.mergeVault(incoming);
                            okMsg = mr.describe();
                            if (!mr.skippedTitles.isEmpty()) {
                                StringBuilder skipped = new StringBuilder();
                                for (String t : mr.skippedTitles) {
                                    if (skipped.length() > 0) skipped.append("、");
                                    skipped.append(t);
                                }
                                okMsg += "\n\n跳过的是本机更新或已删除的："
                                        + skipped;
                            }
                        }
                        okMsg += "\n\n彻底删除的条目导入旧备份不会复活"
                                + "（删除记录保留 365 天，覆盖导入也保留本机删除记录）。";
                        // 导入后的分类写回本机缓存，再落盘（B-1：
                        // 保存时 reconcile 对 v3 只刷缓存不灌 SP）
                        com.kemi.vault.data.FieldStore.syncFromVault(this, cur);
                        afterImport = cur.snapshotState();

                        try {
                            com.kemi.vault.data.VaultSaver.save(this, cur);
                        } catch (Exception saveErr) {
                            // 落盘失败单独标记：文案要说清是没存上，
                            // 不能再误报「文件损坏」，更不能报成功
                            saveFailed = true;
                            throw saveErr;
                        }
                    } catch (Vault.WrongPasswordException e) {
                        wrongPw = true;
                    } catch (Exception e) {
                        err = e;
                        // 快照之后失败（合并中途或落盘）都按
                        // 「没导入成」处理并尝试回滚
                        if (beforeImport != null) saveFailed = true;
                        if (saveFailed && importTarget != null) {
                            if (afterImport == null) {
                                try {
                                    afterImport = importTarget.snapshotState();
                                } catch (Exception ignored) {
                                }
                            }
                            rolledBack = importTarget
                                    .restoreStateIfUnchanged(
                                            beforeImport, afterImport);
                            if (rolledBack) {
                                // 分类缓存一并退回导入前
                                com.kemi.vault.data.FieldStore
                                        .syncFromVault(this, importTarget);
                            }
                        }
                    }

                    final String fOk = okMsg;
                    final Exception fErr = err;
                    final boolean fWrong = wrongPw;
                    final boolean fSaveFailed = saveFailed;
                    final boolean fRolledBack = rolledBack;
                    runOnUiThread(() -> {
                        ioBusy = false;
                        impProgress.dismiss();
                        if (fWrong) {
                            Toast.makeText(this, "那个库文件的密码不对",
                                    Toast.LENGTH_LONG).show();
                        } else if (fSaveFailed) {
                            Toast.makeText(this, fRolledBack
                                    ? "导入没存上，已退回导入前的库。检查存储空间后重新导入"
                                    : "导入没存上，导入内容还留在内存里，请尽快再保存一次（比如随便改一条再保存）",
                                    Toast.LENGTH_LONG).show();
                        } else if (fErr != null) {
                            String m = fErr.getMessage();
                            // 1.8.8 C线 BUG-3：版本太新明确报请升级，
                            // 不吞成文件损坏
                            Toast.makeText(this,
                                    com.kemi.vault.data.VaultData
                                            .isUnsupportedVersion(fErr)
                                        ? "导入失败：" + m
                                        : (m != null && m.contains("太大")
                                            ? m
                                            : "导入失败，文件可能损坏或不是可密库文件"),
                                    Toast.LENGTH_LONG).show();
                        } else {
                            Ui.showSecure(new AlertDialog.Builder(this, Ui.dialogTheme(this))
                                .setTitle("导入完成")
                                .setMessage(fOk)
                                .setPositiveButton("知道了", null)
                                .create());
                        }
                    });
                }).start();
                return true;
        });
    }

    @Override
    public void onBackPressed() {
        finish();
    }
}
