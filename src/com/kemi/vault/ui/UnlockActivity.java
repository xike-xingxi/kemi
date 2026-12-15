package com.kemi.vault.ui;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.os.Bundle;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.kemi.vault.App;
import com.kemi.vault.Prefs;
import com.kemi.vault.data.Vault;
import com.kemi.vault.data.VaultStore;

/**
 * 入口页：第一次用是"创建保险库"，之后每次打开都是"解锁"。
 *
 * 这一页就是宝宝要的那个"每次打开 APP 验证密码"。
 */
public class UnlockActivity extends BaseActivity {

    private EditText pwInput;
    private EditText pwConfirm;
    /** 建箱时的主密码强度提示（只有「至少 8 位」一句太单薄，主密码是最重要的那个） */
    private TextView strengthView;
    private TextView errorView;
    private TextView actionButton;
    private TextView fingerprintButton;
    /** 自动弹过了就不再弹，免得 onResume 反复触发；
     *  onPause（非系统框显示时）复位，切后台回来能再弹 */
    private boolean autoPrompted;
    /** 系统指纹框正在显示：onPause 不复位，防自循环重弹 */
    private boolean promptInFlight;
    private boolean resumedFlag;
    /** 待执行的自动弹 runnable，onPause 时取消 */
    private Runnable pendingAutoPrompt;
    private int autoPromptRetries;
    private boolean isCreating;
    private static int cachedAvatarRes = -1;
    private TextView backupButton;
    private android.widget.ImageView avatarView;
    private LinearLayout pwCard;
    private boolean celebrating = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        // 主密码输入页不许截图/进最近任务缩略图
        getWindow().setFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE,
                android.view.WindowManager.LayoutParams.FLAG_SECURE);
        isCreating = !VaultStore.exists(this);
        // autoPrompted 只挡本实例内 onResume 反复触发，不进
        // savedInstanceState：旋转/进程回收重建后应重新自动弹
        // 指纹（1.8.4 真机反馈自动弹消失，持久化标记会让
        // 重建后的页面永远不再弹）。
        buildUi();
    }

    @Override
    protected void onResume() {
        super.onResume();
        resumedFlag = true;
        // 星N8：进程被杀后剪贴板待清记录靠这里兜底——
        // 过期且内容仍是我们放的那份才清（只存哈希）
        com.kemi.vault.util.ClipboardUtil.clearExpiredIfOurs(this);
        // 背景可能在设置里改过，回来重铺一次
        if (scroll != null) {
            com.kemi.vault.ui.Wallpaper.applyCurrent(scroll, this);
        }
        App.get().requireReauthIfNeeded();   // 本页就是解锁页，不用跳
        // 如果回来时库被自动锁了，刷新成解锁状态
        if (App.get().hasVault()) {
            goToMain();
            return;
        }

        // ---- 进页面直接弹识别框，不用先点一下 ----
        // 放在这里而不是 onCreate：从后台切回来、从别的页面退回来，
        // 同样应该立刻能扫脸；只在 onCreate 弹的话回来还得手点一次。
        // autoPrompted 挡住重复弹 —— onResume 会被反复调用，
        // 不拦着就弹个没完，用户想取消都取消不掉。
        armAutoPrompt();
    }

    /**
     * 自动弹指纹 arm（B-9/B-10）：onResume 与窗口焦点
     * 恢复共用。下拉通知栏/音量条不触发 onPause 但丢
     * 焦点，停留超重试窗后收栏不触发 onResume——焦点
     * 回来时靠 onWindowFocusChanged 再 arm 一次。
     */
    private void armAutoPrompt() {
        boolean supported = com.kemi.vault.crypto.BiometricVault.isSupported(this);
        boolean blob = com.kemi.vault.crypto.BiometricVault.isEnabled(this);
        android.util.Log.d("KemiBio", "armAutoPrompt 进入 isCreating=" + isCreating
                + " supported=" + supported + " blob=" + blob);
        if (autoPrompted || promptInFlight) {
            android.util.Log.d("KemiBio", "自动弹守卫拦下 autoPrompted="
                    + autoPrompted + " promptInFlight=" + promptInFlight);
            return;
        }
        if (isCreating) {
            android.util.Log.d("KemiBio", "自动弹跳过：建库模式无指纹");
            return;
        }
        if (scroll == null) {
            android.util.Log.d("KemiBio", "自动弹跳过：页面未就绪");
            return;
        }
        // API 24–27 无 BiometricPrompt：自动弹/按钮条件
        // 并入 isAvailable，不再只看硬件支持就弹注定失败的框
        if (!com.kemi.vault.crypto.BiometricPromptHelper.isAvailable()) {
            android.util.Log.d("KemiBio", "自动弹跳过：BiometricPrompt 不可用（API < 28）");
            return;
        }
        if (!supported) {
            android.util.Log.d("KemiBio", "自动弹跳过：设备无生物识别硬件/服务不可用");
            return;
        }
        if (!blob) {
            android.util.Log.d("KemiBio",
                    "自动弹跳过：未开启生物识别，托管密文不存在（blobExists=false）");
            // 1.9.1：w 只在曾经开过（hadBio）时打，从没开过/
            // 主动关掉的不再误报「被旧版本清理」。
            if (com.kemi.vault.crypto.BiometricVault.hadBio(this)) {
                android.util.Log.w("KemiBio",
                        "托管密文已不存在（可能被旧版本清理），需到设置里重新开启");
            }
            return;
        }

        autoPrompted = true;
        autoPromptRetries = 0;
        android.util.Log.d("KemiBio", "自动弹 arm（260ms 后）");
        // 立刻弹会和入场动画撞一起，系统框常被盖掉，等布局画完再弹
        pendingAutoPrompt = new Runnable() {
            @Override public void run() {
                pendingAutoPrompt = null;
                // 守卫不消费：已切后台就不弹、复位标记，
                // 下次 onResume 再试；窗口还没拿到焦点
                // （入场/切回动画中）延后重试，不把机会吃掉
                if (!resumedFlag) {
                    autoPrompted = false;
                    return;
                }
                if (!hasWindowFocus()) {
                    if (autoPromptRetries < 10) {
                        autoPromptRetries++;
                        android.util.Log.d("KemiBio",
                                "无焦点重试 " + autoPromptRetries + "/10");
                        pendingAutoPrompt = this;
                        scroll.postDelayed(this, 300);
                        return;
                    }
                    // 焦点重试耗尽：不无焦点照样弹（系统框
                    // 可能被盖掉还吃掉机会），复位标记等
                    // 下次 onResume 再试
                    autoPrompted = false;
                    android.util.Log.d("KemiBio",
                            "焦点重试耗尽，等焦点恢复再 arm");
                    return;
                }
                android.util.Log.d("KemiBio", "自动弹已弹");
                startFingerprintUnlock();
            }
        };
        scroll.postDelayed(pendingAutoPrompt, 260);
    }

    @Override
    protected void onPause() {
        super.onPause();
        resumedFlag = false;
        if (scroll != null && pendingAutoPrompt != null) {
            scroll.removeCallbacks(pendingAutoPrompt);
            pendingAutoPrompt = null;
        }
        // 切后台回来指纹要能再自动弹（B1）：复位标记。
        // 系统框显示时也会走 onPause，那时不复位——否则
        // 框一关 onResume 立刻重弹，用户取消都取消不掉。
        if (!promptInFlight) {
            autoPrompted = false;
        }
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        // B-9：通知栏收起等焦点恢复路径再 arm（120ms 避
        // 收栏动画，不立刻弹）；守卫条件与派单一致
        if (hasFocus && resumedFlag && !autoPrompted && !promptInFlight
                && pendingAutoPrompt == null && scroll != null) {
            android.util.Log.d("KemiBio", "窗口焦点恢复，120ms 后再 arm");
            scroll.postDelayed(() -> {
                if (resumedFlag && hasWindowFocus()) armAutoPrompt();
            }, 120);
        }
    }

    /** 页根，onResume 里要重铺背景 */
    private ScrollView scroll;

    private void buildUi() {
        // 1.9.1 hadBio 存量迁移：blob 还在但标记没写过的
        // 存量用户补写，此后被 purge 引导文案能分对。
        com.kemi.vault.crypto.BiometricVault.migrateHadBio(this);
        this.scroll = new ScrollView(this);
        scroll.setBackground(com.kemi.vault.ui.Wallpaper.create(this, com.kemi.vault.ui.Wallpaper.current(this)));
        scroll.setFillViewport(true);

        LinearLayout root = Ui.column(this);
        root.setPadding(Ui.dp(this, 24), Ui.dp(this, 24),
                        Ui.dp(this, 24), Ui.dp(this, 24));
        root.setGravity(Gravity.CENTER_HORIZONTAL);
        scroll.addView(root, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // 头像
        int iconSize = Ui.dp(this, 96);
        android.widget.ImageView avatar = new android.widget.ImageView(this);
        // 用 getIdentifier 而不是 R.drawable.avatar：
        // 构建脚本是先编译 Java 再处理资源，R 类那会儿还没生成。
        if (cachedAvatarRes < 0) {
            cachedAvatarRes = getResources().getIdentifier("avatar", "drawable", getPackageName());
        }
        int avatarRes = cachedAvatarRes;
        avatar.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        if (avatarRes != 0) {
            avatar.setImageResource(avatarRes);
        }
        avatar.setScaleType(android.widget.ImageView.ScaleType.CENTER_CROP);
        avatar.setBackground(Ui.cardStardust(this));
        avatar.setClipToOutline(true);
        avatarView = avatar;
        LinearLayout.LayoutParams iconLp =
                new LinearLayout.LayoutParams(iconSize, iconSize);
        iconLp.gravity = Gravity.CENTER_HORIZONTAL;

        // 头像+标题+副标题压深玻璃染色（白字不裸压亮光晕），
        // 但不再套带描边的浮动面板：1.8.4 真机上那圈描边
        // 撑满一屏成「手机框套手机框」。染色直接作 headBox
        // 背景、描边透明，高度由内容决定。
        LinearLayout headBox = Ui.column(this);
        headBox.setBackground(new GlassDrawable(this,
                Ui.UNLOCK_HEAD_TOP, Ui.UNLOCK_HEAD_BOTTOM,
                0x00000000, Ui.R_CARD));
        headBox.setGravity(Gravity.CENTER_HORIZONTAL);
        int hp = Ui.dp(this, 20);
        headBox.setPadding(hp, hp, hp, hp);
        headBox.addView(avatar, iconLp);

        TextView title = Ui.labelOnBg(this, "可密", Ui.T_DISPLAY);
        title.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams tLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tLp.topMargin = Ui.dp(this, 14);
        tLp.gravity = Gravity.CENTER_HORIZONTAL;
        headBox.addView(title, tLp);

        // 1.9.2 头卡 50/44，副标题改纯白保对比度（90% 白不够）
        TextView subtitle = Ui.text(this,
                isCreating ? "第一次使用，先给你的保险库设一个主密码" : "输入主密码解锁",
                Ui.T_BODY, Ui.TEXT_ON_BG);
        subtitle.setTypeface(subtitle.getTypeface(), android.graphics.Typeface.BOLD);
        subtitle.setGravity(Gravity.CENTER);
        subtitle.setLineSpacing(0, 1.3f);
        subtitle.setPadding(0, Ui.dp(this, 8), 0, 0);
        headBox.addView(subtitle);
        root.addView(headBox,
                new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT));

        root.addView(Ui.spacer(this, 24));

        // 主密码输入（1.9.0 方案 A：去掉外层浅卡与标签，只留一层
        // 64/58 深玻璃输入行，52dp/R16；建库态两行直接竖排间距 12dp）
        LinearLayout card = Ui.column(this);
        pwCard = card;
        card.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        EditText[] pwOut = new EditText[1];
        card.addView(darkPasswordRow("输入主密码", pwOut));
        pwInput = pwOut[0];

        if (isCreating) {
            EditText[] cfOut = new EditText[1];
            LinearLayout second = darkPasswordRow("重复输入，确认没打错", cfOut);
            LinearLayout.LayoutParams cfLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT);
            cfLp.topMargin = Ui.dp(this, 12);
            card.addView(second, cfLp);
            pwConfirm = cfOut[0];

            // 建库态的文字是配浅卡用的深色，卡一去就压不住彩底：
            // 警告/强弱统一换 ON_BG 亮版，并整块进一个 58/52 衬底
            LinearLayout hintBlock = Ui.column(this);
            hintBlock.setBackground(new GlassDrawable(this,
                    Ui.UNLOCK_PANEL_TOP, Ui.UNLOCK_PANEL_BOTTOM, 0x00000000, Ui.R_BTN));
            int hpIn = Ui.dp(this, 12);
            hintBlock.setPadding(hpIn, Ui.dp(this, 8), hpIn, Ui.dp(this, 8));
            LinearLayout.LayoutParams hbLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT);
            hbLp.topMargin = Ui.dp(this, 12);

            TextView hint = Ui.text(this,
                "这个密码是唯一的钥匙。忘了就真的打不开库里的东西，谁也帮不了——包括我。",
                Ui.T_LABEL, Ui.WARN_ON_BG);
            hint.setLineSpacing(0, 1.35f);
            hintBlock.addView(hint);

            strengthView = Ui.text(this, "", Ui.T_LABEL, Ui.TEXT_ON_BG_DIM);
            strengthView.setPadding(0, Ui.dp(this, 8), 0, 0);
            hintBlock.addView(strengthView);
            card.addView(hintBlock, hbLp);
            android.text.TextWatcher confirmWatcher = new android.text.TextWatcher() {
                @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
                @Override public void onTextChanged(CharSequence s, int a, int b, int c) {
                    if (strengthView == null) return;
                    String a1 = pwInput.getText().toString();
                    String a2 = pwConfirm == null ? "" : pwConfirm.getText().toString();
                    if (!a2.isEmpty()) {
                        strengthView.setText(a1.equals(a2) ? "两次输入一致 ✓" : "两次输入不一样，再对一下");
                        strengthView.setTextColor(a1.equals(a2) ? Ui.OK_ON_BG : Ui.DANGER_ON_BG);
                    } else updateStrength(a1);
                }
                @Override public void afterTextChanged(android.text.Editable s) {}
            };
            pwConfirm.addTextChangedListener(confirmWatcher);
            pwInput.addTextChangedListener(new android.text.TextWatcher() {
                @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
                @Override public void onTextChanged(CharSequence s, int a, int b, int c) {
                    updateStrength(s == null ? "" : s.toString());
                }
                @Override public void afterTextChanged(android.text.Editable s) {}
            });
        }

        // 输入法上的「完成」键直接当按钮用，省得输完还得放下键盘去点
        pwInput.setImeOptions(isCreating ? EditorInfo.IME_ACTION_NEXT : EditorInfo.IME_ACTION_DONE);
        pwInput.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId != EditorInfo.IME_ACTION_DONE && actionId != EditorInfo.IME_ACTION_NEXT) return false;
            if (isCreating && pwConfirm != null) {
                pwConfirm.requestFocus();
            } else {
                onAction();
            }
            return true;
        });
        if (pwConfirm != null) {
            pwConfirm.setImeOptions(EditorInfo.IME_ACTION_DONE);
            pwConfirm.setOnEditorActionListener((v, actionId, event) -> {
                if (actionId != EditorInfo.IME_ACTION_DONE) return false;
                onAction();
                return true;
            });
        }

        root.addView(card);

        // 错误提示
        errorView = Ui.text(this, "", Ui.T_BODY_S, Color.WHITE);
        errorView.setTypeface(errorView.getTypeface(), android.graphics.Typeface.BOLD);
        errorView.setBackground(Ui.roundRect(0xCC6B0C0C, Ui.R_BADGE, this));
        errorView.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        errorView.setPadding(Ui.dp(this, 12), Ui.dp(this, 10), Ui.dp(this, 12), Ui.dp(this, 10));
        errorView.setLineSpacing(0, 1.3f);
        errorView.setVisibility(View.GONE);
        LinearLayout.LayoutParams errLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        errLp.topMargin = Ui.dp(this, Ui.SPACE_M);
        root.addView(errorView, errLp);
        backupButton = Ui.secondaryButton(this, "用上次备份恢复");
        backupButton.setVisibility(View.GONE);
        backupButton.setOnClickListener(v -> recoverFromBackup());
        LinearLayout.LayoutParams bakLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        bakLp.topMargin = Ui.dp(this, 12);
        root.addView(backupButton, bakLp);
        // X22：没有可用指纹时自动聚焦
        boolean bioReady = !isCreating
                && com.kemi.vault.crypto.BiometricPromptHelper.isAvailable()
                && com.kemi.vault.crypto.BiometricVault.isSupported(this)
                && com.kemi.vault.crypto.BiometricVault.isEnabled(this);
        if (!bioReady) {
            pwInput.requestFocus();
            pwInput.postDelayed(() -> {
                android.view.inputmethod.InputMethodManager imm = (android.view.inputmethod.InputMethodManager)
                        getSystemService(INPUT_METHOD_SERVICE);
                if (imm != null) imm.showSoftInput(pwInput, android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT);
            }, 300);
        }

        root.addView(Ui.spacer(this, 20));

        // 主按钮
        actionButton = Ui.primaryButton(this, isCreating ? "创建保险库" : "解锁");
        actionButton.setMinHeight(Ui.dp(this, 54)); // 主 CTA 高一档，拇指区好按
        Ui.pressable(actionButton);
        actionButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                onAction();
            }
        });
        root.addView(actionButton, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // 1.9.0 ②：指纹托管密文不存在时，在解锁按钮下方 12dp 给一行提示。
        // purge 时 clearBlob 把 blob/keyLevel 全删了，所以不许写死「已重置」；
        // 靠 added 的 hadBio 标记分流（用户主动关会清 hadBio）。
        boolean bioSupported = !isCreating
                && com.kemi.vault.crypto.BiometricPromptHelper.isAvailable()
                && com.kemi.vault.crypto.BiometricVault.isSupported(this);
        if (bioSupported && !com.kemi.vault.crypto.BiometricVault.isEnabled(this)) {
            boolean had = com.kemi.vault.crypto.BiometricVault.hadBio(this);
            TextView bioHint = Ui.text(this,
                (had ? "指纹解锁已重置" : "指纹解锁当前是关闭的")
                + "\n先输主密码进来，再到「设置 · 安全」里"
                + (had ? "重新开启" : "开启"),
                12f, Ui.TEXT_ON_BG_DIM);
            bioHint.setGravity(Gravity.CENTER);
            bioHint.setLineSpacing(0, 1.35f);
            bioHint.setBackground(new GlassDrawable(this,
                    Ui.UNLOCK_PANEL_TOP, Ui.UNLOCK_PANEL_BOTTOM, 0x26FFFFFF, 12f));
            int hpH = Ui.dp(this, 12), hpV = Ui.dp(this, 8);
            bioHint.setPadding(hpH, hpV, hpH, hpV);
            LinearLayout.LayoutParams bhLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT);
            bhLp.topMargin = Ui.dp(this, 12);
            root.addView(bioHint, bhLp);
        }

        // ---- 指纹解锁入口 ----
        // 只在「已有库 + 设备支持 + 用户开启过」时才出现。
        // 创建库的时候当然没有，所以 isCreating 时一律不显示。
        if (!isCreating
                && com.kemi.vault.crypto.BiometricPromptHelper.isAvailable()
                && com.kemi.vault.crypto.BiometricVault.isSupported(this)
                && com.kemi.vault.crypto.BiometricVault.isEnabled(this)) {
            // 1.9.1 指纹入口改文字唤起：无背景一行字（老大
            // 要回旧方式），48dp 触控、点击逻辑与出现条件
            // 不变，与引导行仍互斥。裸白字压壁纸复算最低
            // 2.54:1（森野光晕尾），靠加粗+深色投影保可读
            // （同 labelOnBg 路线，投影加深一档）。
            fingerprintButton = Ui.text(this, bioLabel(), Ui.T_BUTTON,
                    com.kemi.vault.ui.Ui.TEXT_ON_BG);
            fingerprintButton.setGravity(Gravity.CENTER);
            fingerprintButton.setBackground(null);
            fingerprintButton.setTypeface(fingerprintButton.getTypeface(),
                    android.graphics.Typeface.BOLD);
            fingerprintButton.setShadowLayer(Ui.dp(this, 2), 0,
                    Ui.dp(this, 1), 0xB3000000);
            fingerprintButton.setPadding(0, Ui.dp(this, 12), 0, Ui.dp(this, 12));
            fingerprintButton.setMinHeight(Ui.dp(this, 48));
            Ui.asButton(fingerprintButton, bioLabel());
            Ui.pressable(fingerprintButton);
            fingerprintButton.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    startFingerprintUnlock();
                }
            });
            LinearLayout.LayoutParams fpLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT);
            fpLp.topMargin = Ui.dp(this, 8);
            root.addView(fingerprintButton, fpLp);
        }

        setContentView(scroll);
        // 锁库/冷启动进解锁页只淡入（不位移，防窥屏联想）
        Motion.enter(scroll, Motion.LOCK_FADE_MS, 0);
        Ui.applySystemBarInsets(scroll);
        Ui.applySystemBarIcons(this);
    }

    /** 解锁页专用的单层深玻璃输入行（1.9.0 方案 A），不外套浅卡 */
    private LinearLayout darkPasswordRow(String hint, EditText[] out) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setBackground(new GlassDrawable(this,
                Ui.UNLOCK_INPUT_TOP, Ui.UNLOCK_INPUT_BOTTOM,
                Ui.GLASS_LINE_DARK, Ui.R_BTN));
        row.setMinimumHeight(Ui.dp(this, 52));
        row.setPadding(Ui.dp(this, 16), 0, Ui.dp(this, 8), 0);

        final EditText e = new EditText(this);
        e.setHint(hint);
        e.setHintTextColor(0xB8FFFFFF);
        e.setTextColor(0xFFFFFFFF);
        e.setTextSize(15f);
        e.setSingleLine(true);
        e.setBackground(null);
        e.setPadding(0, Ui.dp(this, 10), Ui.dp(this, 6), Ui.dp(this, 10));
        e.setSaveEnabled(false);
        Ui.disableAutofill(e);
        e.setHighlightColor(0x33FFFFFF);
        e.setPrivateImeOptions("nm");
        row.addView(e, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        final TextView eye = new TextView(this);
        eye.setText("阴");
        eye.setTextSize(13f);
        // 1.9.1 阴/阳去框 + 修 B1：纯白字、无填充/描边，
        // 压输入行深玻璃复算最低 6.43:1（原 90% 白压
        // 15% 白衬底森野 4.38:1 不过线）。
        eye.setTextColor(0xFFFFFFFF);
        eye.setGravity(Gravity.CENTER);
        eye.setBackground(null);
        eye.setPadding(Ui.dp(this, 10), Ui.dp(this, 6), Ui.dp(this, 10), Ui.dp(this, 6));
        eye.setMinHeight(Ui.dp(this, 48));
        eye.setMinWidth(Ui.dp(this, 56));
        Ui.asButton(eye, "显示密码");
        row.addView(eye);

        final boolean[] hidden = {true};
        setPwType(e, true);
        eye.setOnClickListener(v -> {
            hidden[0] = !hidden[0];
            setPwType(e, hidden[0]);
            eye.setText(hidden[0] ? "阴" : "阳");
            eye.setContentDescription(hidden[0] ? "显示密码" : "隐藏密码");
            eye.announceForAccessibility(hidden[0] ? "密码已隐藏" : "密码已显示");
            android.text.Editable t = e.getText();
            if (t instanceof android.text.Spannable) e.setSelection(t.length());
        });
        if (out != null && out.length > 0) out[0] = e;
        return row;
    }

    private static void setPwType(EditText e, boolean hiddenPw) {
        int base = android.text.InputType.TYPE_CLASS_TEXT;
        e.setInputType(hiddenPw
                ? base | android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
                : base | android.text.InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD);
    }

    /**
     * 按钮文案按设备实际情况说。
     *
     * 原来写死「用手指解锁」，可宝宝这台机有人脸也有指纹，
     * 系统弹的是哪个由系统决定——写死「手指」会让人以为只有指纹。
     */
    private String bioLabel() {
        try {
            android.content.pm.PackageManager pm = getPackageManager();
            boolean hasFace = pm.hasSystemFeature("android.hardware.biometrics.face");
            boolean hasFinger = pm.hasSystemFeature("android.hardware.fingerprint");
            if (hasFace && hasFinger) return "用指纹或人脸解锁";
            if (hasFace) return "用人脸解锁";
            if (hasFinger) return "用指纹解锁";
        } catch (Exception ignored) {
        }
        return "验证身份解锁";
    }

    /** 主密码强度提示，跟编辑页同一套评分和说法 */
    private void updateStrength(String pw) {
        if (strengthView == null) return;
        if (pw == null || pw.isEmpty()) {
            strengthView.setText("");
            return;
        }
        int score = com.kemi.vault.crypto.PasswordGenerator.strength(pw);
        String label;
        int color;
        if (score < 30) { label = "弱"; color = Ui.DANGER_ON_BG; }
        else if (score < 60) { label = "一般"; color = Ui.WARN_ON_BG; }
        else if (score < 80) { label = "够用"; color = Ui.INFO_ON_BG; }
        else { label = "强"; color = Ui.OK_ON_BG; }
        strengthView.setText("强度：" + label + "  " + score + "/100");
        strengthView.setTextColor(color);
    }

    private void onAction() {
        errorView.setVisibility(View.GONE);

        // 解锁失败限流：连错 5 次起递增等待，等待没到不许再试
        if (!isCreating) {
            int wait = Prefs.unlockWaitSeconds(this);
            if (wait > 0) {
                showError("密码连错太多次，等 " + wait + " 秒再试");
                return;
            }
        }

        String pw = pwInput.getText().toString();
        if (pw.isEmpty()) {
            showError("先输入主密码");
            return;
        }

        if (isCreating) {
            if (pw.length() < 8) {
                showError("主密码至少 8 位，短了不安全");
                return;
            }
            String confirm = pwConfirm.getText().toString();
            if (!pw.equals(confirm)) {
                showError("两次输入不一样，再对一下");
                pwConfirm.setError("和上面不一样");
                pwConfirm.requestFocus();
                return;
            }
            int score = com.kemi.vault.crypto.PasswordGenerator.strength(pw);
            if (score < 30) {
                Ui.showSecure(new android.app.AlertDialog.Builder(this, Ui.dialogTheme(this))
                    .setTitle("这个主密码很容易被猜到")
                    .setMessage("主密码是整个库唯一的钥匙。建议换一个更长的，或者用几个词拼成的短语。确定还用这个？")
                    .setNegativeButton("换一个", null)
                    .setPositiveButton("确定用", (d, w) -> createVault(pw.toCharArray()))
                    .create());
                return;
            }
            createVault(pw.toCharArray());
        } else {
            openVault(pw.toCharArray());
        }
    }

    private void createVault(char[] pw) {
        // PBKDF2 31 万次在主线程跑会卡 0.5~1 秒，和 openVault 一样走后台线程
        actionButton.setText("正在创建…");
        actionButton.setEnabled(false); actionButton.setAlpha(0.45f); Motion.noteAlpha(actionButton, 0.45f); if (fingerprintButton != null) { fingerprintButton.setEnabled(false); fingerprintButton.setAlpha(0.45f); }

        new Thread(() -> {
            Exception err = null;
            try {
                Vault v = Vault.create(pw.clone());
                byte[] bytes = v.toFileBytes();
                VaultStore.write(this, bytes);
                com.kemi.vault.data.FieldStore.syncFromVault(this, v);
                App.get().setVault(v);
            } catch (Exception e) {
                err = e;
            } finally {
                com.kemi.vault.crypto.Crypto.wipe(pw);
            }

            final Exception finalErr = err;
            runOnUiThread(() -> {
                actionButton.setText("创建保险库");
                actionButton.setEnabled(true); actionButton.setAlpha(1f); Motion.noteAlpha(actionButton, 1f); if (fingerprintButton != null) { fingerprintButton.setEnabled(true); fingerprintButton.setAlpha(1f); }
                if (finalErr == null) {
                    // 创建库这里**不再自动托管给指纹**。
                    // 原因：托管必须先过指纹认证（密钥要求），
                    // 刚设完密码就弹一个指纹框太唐突，也容易让人懵。
                    // 需要的话去 设置 → 安全 → 指纹解锁 里开，那边有完整说明。
                    goToMainCelebrating();
                } else {
                    showError("创建失败，存储空间可能不够，腾点地方再试。");
                }
            });
        }).start();
    }

    private void openVault(char[] pw) {
        actionButton.setText("正在解锁…");
        actionButton.setEnabled(false); actionButton.setAlpha(0.45f); Motion.noteAlpha(actionButton, 0.45f); if (fingerprintButton != null) { fingerprintButton.setEnabled(false); fingerprintButton.setAlpha(0.45f); }

        new Thread(() -> {
            Exception err = null;
            boolean recovered = false;
            int bioOutcome = com.kemi.vault.crypto.BiometricKeyPolicy.OUTCOME_KEEP;
            try {
                byte[] bytes = VaultStore.read(UnlockActivity.this);
                if (bytes == null) {
                    throw new Exception("找不到库文件");
                }
                Vault v;
                try {
                    v = Vault.open(bytes, pw);
                } catch (Vault.WrongPasswordException e) {
                    // 能解析、解不开 = 密码错（或文件被篡改），不回退：
                    // .bak 是上一次写入的版本，密码可能已经不一样了，
                    // 拿它试只会把「密码不对」搅成别的错。
                    throw e;
                } catch (Exception parseErr) {
                    // 1.8.8 C线 BUG-3：版本太新不是损坏，不回退
                    // .bak（回退写回会把新主库覆盖成旧数据），
                    // 直接把「请升级」文案上屏
                    if (com.kemi.vault.data.VaultData
                            .isUnsupportedVersion(parseErr)) {
                        throw parseErr;
                    }
                    // 主库解析都过不去（损坏/写一半）：回退上次的 .bak
                    byte[] bak = VaultStore.readBackup(UnlockActivity.this);
                    if (bak == null) throw parseErr;
                    v = Vault.open(bak, pw);
                    recovered = true;
                    // 恢复写回前对齐分类；写回的是 v3，若 .bak 还是
                    // v2，写回成功后把 .bak 刷新为 v3（B-3），免得
                    // 降级旧版再打开 v2 .bak 静默回滚
                    com.kemi.vault.data.FieldStore.reconcileCategories(this, v);
                    try {
                        // B-3/B-3R：写回 v3 + 磁盘迁移待刷新时同步
                        // 刷新 .bak（判定收口 VaultStore，刷新失败
                        // 保留标志下次保存重试）
                        VaultStore.writeVaultFile(UnlockActivity.this,
                                v.toFileBytes(), true, v);
                    } catch (Exception ignored) {}
                }
                // B-1：解锁即对齐分类——v3 库内定义刷回 SP 缓存
                // （换入别机 v3 库时 SP 旧名不再有机会盖回去），
                // 老库分类门控开着，把 SP 定义灌入内存待首次保存落盘。
                // 放在解析 try 之外，免得缓存对齐失败误触发 .bak 回退
                com.kemi.vault.data.FieldStore.reconcileCategories(this, v);
                App.get().setVault(v);
                // 星语 B3：解锁成功后清历史降级托管密钥残留。
                // 主密码解锁是主要清理时机；指纹解锁刚用过的
                // 正常密钥判定为保留，不受影响。
                bioOutcome = com.kemi.vault.crypto.BiometricVault
                        .checkDegraded(UnlockActivity.this);
                // 星B3 乙案（不误清，1.8.4）：BLOCKED 是状态
                // 不明（多为 Keystore 暂时查询出错），不再顺手
                // disable() 作废整套托管——那会把暂时故障变成
                // 健康指纹被误清，违三态 fail-closed 本意。
                // 降级钥匙在 prepareDecryptCipher/loadWithCipher/
                // getOrCreateKey 三处都以 KEEP 为门，App 路径内
                // 不可用；下次解锁自动重试判定，暂时故障自愈、
                // 真降级在清理能成功时被 PURGED。只提示不动手。
            } catch (Vault.WrongPasswordException e) {
                err = e;
            } catch (Exception e) {
                err = e;
            } finally {
                com.kemi.vault.crypto.Crypto.wipe(pw);
            }

            final Exception finalErr = err;
            final boolean finalRecovered = recovered;
            final int finalBioOutcome = bioOutcome;
            runOnUiThread(() -> {
                actionButton.setText("解锁");
                actionButton.setEnabled(true); actionButton.setAlpha(1f); Motion.noteAlpha(actionButton, 1f); if (fingerprintButton != null) { fingerprintButton.setEnabled(true); fingerprintButton.setAlpha(1f); }
                if (finalErr == null) {
                    Prefs.resetUnlockFails(UnlockActivity.this);
                    if (finalBioOutcome == com.kemi.vault.crypto
                            .BiometricKeyPolicy.OUTCOME_PURGED) {
                        android.widget.Toast.makeText(UnlockActivity.this,
                                "旧的指纹记录不安全，已清除。需要的话在设置里重新开启指纹解锁",
                                android.widget.Toast.LENGTH_LONG).show();
                    } else if (finalBioOutcome == com.kemi.vault.crypto
                            .BiometricKeyPolicy.OUTCOME_BLOCKED) {
                        android.widget.Toast.makeText(UnlockActivity.this,
                                "指纹记录暂时查不了，先用主密码；反复出现请在设置里关掉指纹重新开启",
                                android.widget.Toast.LENGTH_LONG).show();
                    }
                    if (finalRecovered) {
                        android.widget.Toast.makeText(UnlockActivity.this,
                                "主库文件损坏，已用上次的备份打开",
                                android.widget.Toast.LENGTH_LONG).show();
                    }
                    goToMainCelebrating();
                } else if (finalErr instanceof Vault.WrongPasswordException) {
                    Prefs.recordUnlockFail(UnlockActivity.this);
                    int left = Prefs.unlockWaitSeconds(UnlockActivity.this);
                    showError(left > 0
                            ? "主密码不对。连错太多次，等 " + left + " 秒再试"
                            : "主密码不对");
                    pwInput.setText("");
                    if (Prefs.getUnlockFailCount(UnlockActivity.this) >= 3 && backupButton != null) {
                        backupButton.setVisibility(View.VISIBLE);
                    }
                } else if (com.kemi.vault.data.VaultData
                        .isUnsupportedVersion(finalErr)) {
                    showError("打不开：" + finalErr.getMessage());
                } else {
                    showError("打不开，库文件可能损坏。连错几次后会出现「用上次备份恢复」。"); if (backupButton != null) backupButton.setVisibility(View.VISIBLE);
                }
            });
        }).start();
    }

    /**
     * 走指纹解锁。
     *
     * 和开启时对称：先准备好待认证的解密 Cipher，交给指纹框，
     * 认证通过后系统把解锁好的 Cipher 还回来，那时候才能解密。
     * 顺序反了就是 UserNotAuthenticatedException。
     */
    private void startFingerprintUnlock() {
        if (promptInFlight) return; // 系统框已在显示，不叠弹
        errorView.setVisibility(View.GONE);

        if (!com.kemi.vault.crypto.BiometricPromptHelper.isAvailable()) {
            showError("系统版本太低，用不了指纹");
            return;
        }

        final javax.crypto.Cipher cipher;
        try {
            cipher = com.kemi.vault.crypto.BiometricVault.prepareDecryptCipher(this);
        } catch (Exception e) {
            showError("准备密钥失败");
            return;
        }
        if (cipher == null) {
            String why = com.kemi.vault.crypto.BiometricVault.getLastError();
            // PURGED 后托管已清，隐藏指纹按钮免得反复点注定
            // 失败的入口；BLOCKED（暂时查不了）保留按钮重试
            if (!com.kemi.vault.crypto.BiometricVault.isEnabled(this)
                    && fingerprintButton != null) {
                fingerprintButton.setVisibility(View.GONE);
            }
            // B-3：cipher-null（含 BLOCKED 暂时查不了）不
            // 在此复位 autoPrompted——复位只靠 onPause
            //（promptInFlight=false 时）。本前台不再自动
            // 重弹免得反复失败；切后台回来 onPause 已复位、
            // onResume 能再自动弹，手动点按钮也不受影响。
            showError(why != null && !why.isEmpty()
                    ? why + "，请输入主密码"
                    : "指纹记录不见了，请输入主密码");
            return;
        }

        promptInFlight = true;

        com.kemi.vault.crypto.BiometricPromptHelper.show(
                this, "解锁可密", "验证指纹后就能打开保险库",
                cipher,
                new com.kemi.vault.crypto.BiometricPromptHelper.Callback() {
                    @Override
                    public void onSuccess(javax.crypto.Cipher unlocked) {
                        promptInFlight = false;
                        char[] pw = com.kemi.vault.crypto.BiometricVault
                                .loadWithCipher(UnlockActivity.this, unlocked);
                        if (pw == null) {
                            String why = com.kemi.vault.crypto
                                    .BiometricVault.getLastError();
                            if (!com.kemi.vault.crypto.BiometricVault
                                            .isEnabled(UnlockActivity.this)
                                    && fingerprintButton != null) {
                                fingerprintButton.setVisibility(View.GONE);
                            }
                            showError(why != null && !why.isEmpty()
                                    ? why + "，请输入主密码"
                                    : "指纹记录失效了，请输入主密码");
                            return;
                        }
                        openVault(pw);
                    }

                    @Override
                    public void onFailed(String reason) {
                        onFailed(com.kemi.vault.crypto
                                .BiometricPromptHelper.ERR_LOCAL, reason);
                    }

                    @Override
                    public void onFailed(int code, String reason) {
                        promptInFlight = false;
                        // 已有框在显示被守卫挡下：不报错、不动标记
                        if (code == com.kemi.vault.crypto
                                .BiometricPromptHelper.ERR_ALREADY_SHOWING) {
                            return;
                        }
                        // 用户取消静默，且本前台不再自动重弹
                        // （autoPrompted 保持 true，onPause 才复位）
                        if (com.kemi.vault.crypto.BiometricPromptHelper
                                .isCancelCode(code)) {
                            return;
                        }
                        // lockout/未录入等非取消失败：准确文案。
                        // B-3：不在回调里复位 autoPrompted——
                        // 系统框关闭紧接着的 onResume 会立刻
                        // 重弹成自循环（lockout 时尤其）。复位
                        // 只靠 onPause（promptInFlight=false
                        // 时）：切后台回来能再自动弹，本前台
                        // 想重试手动点按钮。
                        String msg = com.kemi.vault.crypto
                                .BiometricPromptHelper
                                .describeError(code, reason);
                        showError(msg == null || msg.isEmpty()
                                ? "没认出来，再试一次，或者输主密码解锁。"
                                : msg);
                    }
                });
    }

    /** S4：手动用 .bak 恢复（输备份当时的密码），恢复后写回正式库且保住 .bak */
    private void recoverFromBackup() {
        // 星N6：备份恢复与正常解锁同一套限流——旧版不查等待、
        // 不记失败，等于绕过限流无限试备份密码
        int wait = Prefs.unlockWaitSeconds(this);
        if (wait > 0) {
            showError("密码连错太多次，等 " + wait + " 秒再试");
            return;
        }
        String pw = pwInput.getText().toString();
        if (pw.isEmpty()) { showError("先输入备份当时的主密码，再点恢复"); return; }
        actionButton.setEnabled(false);
        if (backupButton != null) backupButton.setEnabled(false);
        new Thread(() -> {
            Exception err = null;
            try {
                byte[] bak = VaultStore.readBackup(this);
                if (bak == null) throw new Exception("no-bak");
                Vault v = Vault.open(bak, pw.toCharArray());
                com.kemi.vault.data.FieldStore.reconcileCategories(this, v);
                // B-3/B-3R：写回 v3 + 磁盘迁移待刷新时同步刷新
                // .bak（判定收口 VaultStore，失败保留标志重试）
                VaultStore.writeVaultFile(this, v.toFileBytes(), true, v);
                App.get().setVault(v);
            } catch (Exception e) { err = e; }
            final Exception fe = err;
            runOnUiThread(() -> {
                actionButton.setEnabled(true);
                if (backupButton != null) backupButton.setEnabled(true);
                if (fe == null) {
                    Prefs.resetUnlockFails(this);
                    android.widget.Toast.makeText(this, "已用上次备份恢复，这是上一版的数据", android.widget.Toast.LENGTH_LONG).show();
                    goToMainCelebrating();
                } else if (fe instanceof Vault.WrongPasswordException) {
                    Prefs.recordUnlockFail(this); // 星N6 计入限流
                    showError("备份也打不开：密码不对，或者备份是改密之前的旧密码。");
                } else if (com.kemi.vault.data.VaultData
                        .isUnsupportedVersion(fe)) {
                    showError("备份打不开：" + fe.getMessage());
                } else {
                    showError("没有可用的备份，或者备份也损坏了。");
                }
            });
        }).start();
    }

    private void showError(String msg) {
        errorView.setText(msg);
        errorView.setVisibility(View.VISIBLE);
        // 错误提示必须滚进可视区：指纹失效等提示以前可能
        // 落在屏外，用户只看到「没反应」（1.8.4 真机反馈）。
        // errorView 刚由 GONE 变 VISIBLE，post 不保证在新
        // 一轮 layout 之后；挂一次性全局 layout 监听，
        // requestLayout 后必有 layout traversal 再读位置
        // （OnLayoutChangeListener 在 bounds 不变时不回调，
        // 连错两次会滞留，独立复核指出）。
        if (scroll != null) {
            errorView.getViewTreeObserver().addOnGlobalLayoutListener(
                    new android.view.ViewTreeObserver
                            .OnGlobalLayoutListener() {
                        @Override
                        public void onGlobalLayout() {
                            errorView.getViewTreeObserver()
                                    .removeOnGlobalLayoutListener(this);
                            int targetY = Math.max(0,
                                    errorView.getTop() - Ui.dp(
                                            UnlockActivity.this, 24));
                            // 减动效直接落位，不平滑滚动
                            if (Motion.mode(UnlockActivity.this)
                                    == Motion.OFF) {
                                scroll.scrollTo(0, targetY);
                            } else {
                                scroll.smoothScrollTo(0, targetY);
                            }
                        }
                    });
            errorView.requestLayout();
        }
        // 失败只摇输入卡 6dp×2（240ms），不红闪全屏；减动效不摇
        Motion.shake(pwCard);
    }

    /** 验密成功：头像 scale 0.96→1（280ms）+ 轻触觉，再进主页；
     *  减动效/低端机不延迟直接进 */
    private void goToMainCelebrating() {
        if (celebrating) return;
        celebrating = true;
        Motion.haptic(avatarView);
        if (actionButton != null) actionButton.setEnabled(false);
        Motion.unlockSuccess(avatarView, this::goToMain);
    }

    private void goToMain() {
        startActivity(new Intent(this, MainActivity.class));
        finish();
    }

    @Override
    public void onBackPressed() {
        // 解锁页按返回就退出整个应用，不留后台
        moveTaskToBack(true);
    }
}
