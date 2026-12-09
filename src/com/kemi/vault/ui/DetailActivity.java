package com.kemi.vault.ui;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.os.Bundle;
import android.os.Handler;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import com.kemi.vault.App;
import com.kemi.vault.Prefs;
import com.kemi.vault.crypto.Totp;
import com.kemi.vault.data.Entry;
import com.kemi.vault.data.Vault;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.Map;

/** 条目详情：看、复制、改。TOTP 会自己跳秒。 */
public class DetailActivity extends Activity {

    private String entryId;
    private Entry entry;
    private TextView totpCodeView;
    private TextView totpTimerView;
    private Handler handler;
    private boolean running;
    private boolean pwShown = false;
    private TextView pwValueView;
    private TextView pwToggle;
    /** 密码历史里被点开成明文的行，切后台时要一并收回去（跟主密码一个待遇） */
    private final java.util.List<Runnable> historySecretResets = new java.util.ArrayList<>();

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        // 详情页有明文密码，不许截图/进最近任务缩略图
        getWindow().setFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE,
                android.view.WindowManager.LayoutParams.FLAG_SECURE);
        entryId = getIntent().getStringExtra("entryId");

        Vault v = App.get().getVault();
        if (v == null) { finish(); return; }
        entry = v.findById(entryId);
        if (entry == null) { finish(); return; }

        handler = new Handler(getMainLooper());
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
        if (!App.get().hasVault()) { finish(); return; }

        // 背景可能在设置里改过，回来重铺一次
        if (scroll != null) {
            com.kemi.vault.ui.Wallpaper.applyCurrent(outer != null ? outer : scroll, this);
        }

        // 编辑完回来要刷新
        Vault v = App.get().getVault();
        if (v != null) {
            Entry fresh = v.findById(entryId);
            if (fresh != null && fresh.updatedAt != entry.updatedAt) {
                entry = fresh;
                rebuild();
            }
        }
        running = true;
        tickTotp();
    }

    @Override
    protected void onPause() {
        super.onPause();
        running = false;
        // 切走就把明文密码收回去：重验模式设成「从不/仅重启」时，
        // 回来不用验证，明文不能还摊开在页面上
        if (pwShown) {
            pwShown = false;
            renderPassword();
            if (pwToggle != null) pwToggle.setText("显示");
        }
        // 密码历史里点开的旧密码同理，以前只收主密码、漏了历史，
        // 切个后台回来旧密码还明文摊着
        for (Runnable r : historySecretResets) {
            try { r.run(); } catch (Exception ignored) {}
        }
        App.get().onEnterBackground();
        if (handler != null) handler.removeCallbacksAndMessages(null);
    }

    private void rebuild() {
        buildUi();
        running = true;
        tickTotp();
    }

    /** 页根，onResume 里要重铺背景 */
    private ScrollView scroll;
    private LinearLayout outer;

    private void buildUi() {
        historySecretResets.clear();
        this.scroll = new ScrollView(this);
        LinearLayout root = Ui.column(this);
        int pad = Ui.dp(this, 18);
        root.setPadding(pad, Ui.dp(this, 4), pad, Ui.dp(this, 32));
        scroll.addView(root, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // 顶栏：固定在滚动区外面，标题居中
        TextView back = Ui.text(this, "‹ 返回", 15f, Ui.TEXT_ON_BG_DIM);
        back.setTypeface(back.getTypeface(), android.graphics.Typeface.BOLD);
        back.setPadding(0, Ui.dp(this, 8), Ui.dp(this, 16), Ui.dp(this, 8));
        Ui.pressable(back);
        back.setOnClickListener(v -> finish());

        TextView edit = Ui.text(this, "编辑", 15f, Ui.TEXT_ON_BG);
        edit.setTypeface(edit.getTypeface(), android.graphics.Typeface.BOLD);
        edit.setPadding(Ui.dp(this, 16), Ui.dp(this, 8), 0, Ui.dp(this, 8));
        Ui.pressable(edit);
        edit.setOnClickListener(v -> {
            Intent i = new Intent(this, EditActivity.class);
            i.putExtra("entryId", entry.id);
            startActivity(i);
        });
        View titleBar = Ui.topBar(this, back, entry.title, edit);
        titleBar.setPadding(pad, Ui.dp(this, 16), pad, Ui.dp(this, 8));

        root.addView(Ui.spacer(this, 6));

        // 标题
        TextView title = Ui.text(this, entry.title.isEmpty() ? "(未命名)" : entry.title, 26f, Ui.TEXT);
        root.addView(title);

        // 直接显示字段名（用户自己起的名字，包括新建的 API 之类）
        String typeName = com.kemi.vault.data.FieldStore.displayName(this,
                com.kemi.vault.data.FieldStore.idOfType(this, entry.type));
        TextView typeTv = Ui.text(this, typeName, 12f, Ui.TEXT_DIM);
        typeTv.setPadding(0, Ui.dp(this, 4), 0, 0);
        root.addView(typeTv);

        root.addView(Ui.spacer(this, 18));

        // 网址
        if (!entry.urls.isEmpty()) {
            LinearLayout card = Ui.card(this);
            card.addView(Ui.label(this, entry.urls.size() > 1 ? "网址（" + entry.urls.size() + " 个）" : "网址"));
            for (String u : entry.urls) {
                // 原来是浅蓝 #8FB4FF，压在浅色气泡上只有 1.27:1，等于看不见。
                // 换成深蓝，同一位置 7:1 以上
                TextView l = Ui.text(this, u, 14f, Ui.LINK);
                l.setPadding(0, Ui.dp(this, 3), 0, Ui.dp(this, 3));
                Ui.pressable(l);
                l.setOnClickListener(v -> copy(u, "网址"));
                card.addView(l);
            }
            root.addView(card);
            root.addView(Ui.spacer(this, 10));
        }

        // 账号
        if (!entry.username.isEmpty()) {
            addFieldCard(root, "账号", entry.username, false);
        }
        if (!entry.email.isEmpty()) {
            addFieldCard(root, "邮箱", entry.email, false);
        }
        if (!entry.phone.isEmpty()) {
            addFieldCard(root, "手机号", entry.phone, false);
        }

        // 密码
        if (!entry.password.isEmpty() || entry.type == Entry.TYPE_LOGIN) {
            LinearLayout card = Ui.card(this);

            LinearLayout head = Ui.row(this);
            TextView lbl = Ui.text(this, "密码", 12f, Ui.TEXT_DIM);
            head.addView(lbl);
            head.addView(Ui.flexible(this));

            pwToggle = Ui.text(this, "显示", 14f, Ui.ACCENT);
            pwToggle.setPadding(Ui.dp(this, 10), Ui.dp(this, 4), 0, Ui.dp(this, 4));
            Ui.pressable(pwToggle);
            pwToggle.setOnClickListener(v -> {
                pwShown = !pwShown;
                renderPassword();
                pwToggle.setText(pwShown ? "隐藏" : "显示");
            });
            head.addView(pwToggle);
            card.addView(head);

            pwValueView = Ui.text(this, "", 18f, Ui.TEXT);
            pwValueView.setPadding(0, Ui.dp(this, 8), 0, Ui.dp(this, 8));
            pwValueView.setTypeface(android.graphics.Typeface.MONOSPACE);
            card.addView(pwValueView);
            renderPasswordContent();

            TextView copyBtn = Ui.primaryButton(this, "复制密码");
            Ui.pressable(copyBtn);
            copyBtn.setOnClickListener(v -> copy(entry.password, "密码"));
            card.addView(copyBtn, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

            root.addView(card);
            root.addView(Ui.spacer(this, 10));
        }

        // TOTP
        if (entry.totpSecret != null && !entry.totpSecret.isEmpty()) {
            LinearLayout card = Ui.card(this);
            card.addView(Ui.label(this, "动态验证码"));

            LinearLayout codeRow = Ui.row(this);
            totpCodeView = Ui.text(this, "------", 32f, Ui.TEXT);
            totpCodeView.setTypeface(android.graphics.Typeface.MONOSPACE);
            codeRow.addView(totpCodeView);
            codeRow.addView(Ui.hspacer(this, 14));

            totpTimerView = Ui.text(this, "", 13f, Ui.TEXT_DIM);
            codeRow.addView(totpTimerView);
            card.addView(codeRow);

            TextView copyTotp = Ui.surfaceButton(this, "复制验证码");
            LinearLayout.LayoutParams cLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            cLp.topMargin = Ui.dp(this, 10);
            Ui.pressable(copyTotp);
            copyTotp.setOnClickListener(v -> {
                if (totpCodeView == null) return;
                String c = totpCodeView.getText().toString().replace(" ", "");
                if (c.contains("-")) return;
                copy(c, "验证码");
            });
            card.addView(copyTotp, cLp);

            root.addView(card);
            root.addView(Ui.spacer(this, 10));
        }

        // 备注
        if (entry.notes != null && !entry.notes.isEmpty()) {
            LinearLayout card = Ui.card(this);
            card.addView(Ui.label(this, "备注"));
            TextView n = Ui.text(this, entry.notes, 14f, Ui.TEXT);
            n.setPadding(0, Ui.dp(this, 4), 0, Ui.dp(this, 4));
            n.setLineSpacing(0, 1.3f);
            card.addView(n);
            root.addView(card);
            root.addView(Ui.spacer(this, 10));
        }

        // QQ / 微信
        //
        // 这两个在编辑页是独立的勾选框（跟邮箱、手机号并排），
        // 但存的时候是塞在 custom 里的 —— 因为库文件格式已经定型，
        // 加新字段要改协议，老库就读不了了。
        //
        // 存法藏在实现里没关系，显示上不该露馅：这里把它们当正式账号
        // 拎出来单独一张卡，别混进「自定义字段」让人以为降级了。
        renderImAccounts(root);

        // 自定义字段（QQ / 微信已经在上面单独显示，这里跳过）
        if (hasPlainCustom()) {
            LinearLayout card = Ui.card(this);
            card.addView(Ui.label(this, "自定义字段"));
            for (Map.Entry<String, String> e : entry.custom.entrySet()) {
                if (KEY_QQ.equals(e.getKey()) || KEY_WECHAT.equals(e.getKey())) continue;
                LinearLayout row = Ui.row(this);
                TextView k = Ui.text(this, e.getKey(), 13f, Ui.TEXT_DIM);
                row.addView(k);
                row.addView(Ui.flexible(this));

                final String key = e.getKey();
                final String val0 = e.getValue();
                boolean launchable = isLaunchable(key, val0);

                TextView val = Ui.text(this, val0, 14f, Ui.TEXT);
                Ui.pressable(val);
                val.setOnClickListener(v -> copy(val0, key));
                row.addView(val);

                // QQ / 微信：多给一个「打开」按钮，省得自己去翻手机
                if (launchable) {
                    TextView open = Ui.text(this, "打开", 12f, Ui.ACCENT);
                    open.setPadding(Ui.dp(this, 9), Ui.dp(this, 5), Ui.dp(this, 9), Ui.dp(this, 5));
                    open.setBackground(Ui.roundRectStroke(0x1FFFFFFF, 8, 0x40FFFFFF, 1, this));
                    Ui.pressable(open);
                    open.setOnClickListener(v -> launchApp(key, val0));
                    LinearLayout.LayoutParams olp = new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.WRAP_CONTENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT);
                    olp.leftMargin = Ui.dp(this, 8);
                    row.addView(open, olp);
                }
                row.setPadding(0, Ui.dp(this, 6), 0, Ui.dp(this, 6));
                card.addView(row);
            }
            root.addView(card);
            root.addView(Ui.spacer(this, 10));
        }

        // 密码历史
        if (!entry.history.isEmpty()) {
            LinearLayout card = Ui.card(this);
            card.addView(Ui.label(this, "密码历史（" + entry.history.size() + " 条）"));
            SimpleDateFormat f = new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault());
            for (Entry.PasswordHistory h : entry.history) {
                LinearLayout row = Ui.row(this);
                TextView t = Ui.text(this, f.format(new Date(h.changedAt)), 12f, Ui.TEXT_DIM);
                row.addView(t);
                row.addView(Ui.flexible(this));

                final String oldPw = h.password;
                final TextView show = Ui.text(this, "••••••", 13f, Ui.TEXT);
                show.setTypeface(android.graphics.Typeface.MONOSPACE);
                final boolean[] shown = {false};
                Ui.pressable(show);
                show.setOnClickListener(v -> {
                    shown[0] = !shown[0];
                    show.setText(shown[0] ? oldPw : "••••••");
                });
                // 登记一个「收回去」的动作，onPause 时统一执行
                historySecretResets.add(() -> {
                    shown[0] = false;
                    show.setText("••••••");
                });
                row.addView(show);
                row.setPadding(0, Ui.dp(this, 6), 0, Ui.dp(this, 6));
                card.addView(row);
            }
            root.addView(card);
        }

        // 二维码传递入口：把这一条编成码，另一台设备扫走/粘贴导入
        TextView qrBtn = Ui.secondaryButton(this, "用二维码传这条");
        Ui.pressable(qrBtn);
        qrBtn.setOnClickListener(v -> {
            Intent i = new Intent(this, QrActivity.class);
            i.putExtra(QrActivity.EXTRA_ENTRY_ID, entry.id);
            startActivity(i);
        });
        LinearLayout.LayoutParams qrLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        qrLp.topMargin = Ui.dp(this, 16);
        root.addView(qrBtn, qrLp);

        // 时间信息
        SimpleDateFormat f2 = new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault());
        TextView meta = Ui.text(this,
            "创建 " + f2.format(new Date(entry.createdAt))
            + "　·　改动 " + f2.format(new Date(entry.updatedAt)),
            // 这行在气泡外面，直接压在渐变背景上。
            // 原来用的深灰 (0xFF5C5C68) 压在深紫底色上等于看不见，
            // 换成背景专用的半透明白。
            11f, Ui.TEXT_ON_BG_DIM);
        meta.setAlpha(0.62f);
        meta.setPadding(Ui.dp(this, 4), Ui.dp(this, 16), 0, 0);
        root.addView(meta);

        outer = Ui.pinnedTop(this, titleBar, scroll);
        outer.setBackground(com.kemi.vault.ui.Wallpaper.create(this,
                com.kemi.vault.ui.Wallpaper.current(this)));
        setContentView(outer);
        Ui.applySystemBarInsets(outer);
        Ui.useLightSystemBarIcons(this);
    }

    private void renderPassword() {
        if (pwValueView != null) {
            pwValueView.setText(pwShown
                ? entry.password
                : repeat("•", Math.min(entry.password.length(), 24)));
        }
    }

    private void renderPasswordContent() {
        pwShown = false;
        renderPassword();
    }

    private String repeat(String s, int n) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < n; i++) sb.append(s);
        return sb.toString();
    }

    /**
     * 这个字段值能不能唤起对应 App。
     *
     * 只对 QQ / 微信这两个字段有意义 —— 别的字段（比如「API」）
     * 没法"打开"，硬给个按钮反而是干扰。
     */
    /** QQ / 微信在 custom 里的键名，跟编辑页保持一致 */
    private static final String KEY_QQ = "QQ";
    private static final String KEY_WECHAT = "微信";

    /** 除了 QQ / 微信，还有没有别的自定义字段 */
    private boolean hasPlainCustom() {
        for (String k : entry.custom.keySet()) {
            if (!KEY_QQ.equals(k) && !KEY_WECHAT.equals(k)) return true;
        }
        return false;
    }

    /**
     * 「更多账号」卡：把 QQ / 微信按正式账号显示。
     *
     * 它们跟邮箱、手机号是同一类东西（都是登录用的另一个身份），
     * 所以标题不叫「自定义字段」，就叫「更多账号」。
     */
    private void renderImAccounts(LinearLayout root) {
        String qq = entry.custom.get(KEY_QQ);
        String wx = entry.custom.get(KEY_WECHAT);
        boolean hasQq = qq != null && !qq.trim().isEmpty();
        boolean hasWx = wx != null && !wx.trim().isEmpty();
        if (!hasQq && !hasWx) return;

        LinearLayout card = Ui.card(this);
        if (hasQq) {
            addAccountRow(card, "QQ", qq, true);
        }
        if (hasWx) {
            if (hasQq) card.addView(Ui.spacer(this, 8));
            addAccountRow(card, "微信", wx, true);
        }
        root.addView(card);
        root.addView(Ui.spacer(this, 10));
    }

    /** 一行「标签 + 值 + 复制」，可选再挂个「打开」 */
    private void addAccountRow(LinearLayout card, String label, String value, boolean launchable) {
        LinearLayout row = Ui.row(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, Ui.dp(this, 6), 0, Ui.dp(this, 6));

        LinearLayout box = Ui.column(this);
        box.addView(Ui.text(this, label, 12f, Ui.TEXT_DIM));
        TextView v = Ui.text(this, value, 15f, Ui.TEXT);
        v.setPadding(0, Ui.dp(this, 2), 0, 0);
        Ui.pressable(v);
        v.setOnClickListener(x -> copy(value, label));
        box.addView(v);
        row.addView(box);
        row.addView(Ui.flexible(this));

        if (launchable && isLaunchable(label, value)) {
            TextView open = Ui.text(this, "打开", 12f, Ui.ACCENT);
            open.setPadding(Ui.dp(this, 9), Ui.dp(this, 5), Ui.dp(this, 9), Ui.dp(this, 5));
            open.setBackground(Ui.roundRectStroke(0x1FFFFFFF, 8, 0x40FFFFFF, 1, this));
            Ui.pressable(open);
            open.setOnClickListener(x -> launchApp(label, value));
            LinearLayout.LayoutParams olp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT);
            olp.leftMargin = Ui.dp(this, 8);
            row.addView(open, olp);
        }
        card.addView(row);
    }

    private boolean isLaunchable(String key, String value) {
        if (value == null || value.trim().isEmpty()) return false;
        String k = key == null ? "" : key.toLowerCase(java.util.Locale.ROOT);
        if (!(k.contains("qq") || k.contains("微信") || k.contains("wechat"))) return false;

        // 手机上没装这个 App 就不给按钮。
        // 之前只认字段名，哪怕根本没装微信也亮一个「打开」，
        // 点了才弹「没装微信」—— 与其让人白点一次，不如一开始就不出现。
        String pkg = k.contains("qq") ? "com.tencent.mobileqq" : "com.tencent.mm";
        return getPackageManager().getLaunchIntentForPackage(pkg) != null;
    }

    /**
     * 唤起 QQ / 微信。
     *
     * 注意这里**不涉及任何授权**，也不联网 —— 就是让系统把那个 App 打开，
     * 宝宝自己点登录。所以不需要服务器，也不需要 AppSecret。
     *
     * 没装这个 App 的话不能崩，提示一句就行。
     */
    private void launchApp(String key, String value) {
        String k = key == null ? "" : key.toLowerCase(java.util.Locale.ROOT);
        String pkg = k.contains("qq") ? "com.tencent.mobileqq" : "com.tencent.mm";

        try {
            android.content.Intent i = getPackageManager()
                    .getLaunchIntentForPackage(pkg);
            if (i == null) {
                Toast.makeText(this, "这台手机上没装" + (k.contains("qq") ? "QQ" : "微信"),
                        Toast.LENGTH_SHORT).show();
                return;
            }
            // 把 QQ 号/微信号顺手带到剪贴板，进 App 之后大概率要粘贴
            copy(value, key);
            i.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(i);
        } catch (Exception e) {
            Toast.makeText(this, "打不开：" + e.getMessage(), Toast.LENGTH_SHORT).show();
        }
    }

    private void addFieldCard(LinearLayout root, String label, String value, boolean secret) {
        LinearLayout card = Ui.card(this);
        LinearLayout head = Ui.row(this);
        head.addView(Ui.text(this, label, 12f, Ui.TEXT_DIM));
        head.addView(Ui.flexible(this));
        TextView cp = Ui.text(this, "复制", 12f, Ui.ACCENT);
        cp.setPadding(Ui.dp(this, 10), Ui.dp(this, 4), 0, Ui.dp(this, 4));
        Ui.pressable(cp);
        cp.setOnClickListener(v -> copy(value, label));
        head.addView(cp);
        card.addView(head);

        TextView v = Ui.text(this, value, 15f, Ui.TEXT);
        v.setPadding(0, Ui.dp(this, 7), 0, Ui.dp(this, 3));
        card.addView(v);

        root.addView(card);
        root.addView(Ui.spacer(this, 10));
    }

    private void tickTotp() {
        if (!running) return;
        if (entry.totpSecret == null || entry.totpSecret.isEmpty()) return;
        if (totpCodeView == null) return;

        try {
            // 用条目自己的算法/位数/周期（otpauth 导入的非默认参数靠这个生效）
            String code = Totp.generate(entry.totpSecret, System.currentTimeMillis(),
                    entry.totpDigits, entry.totpPeriod, entry.totpAlgo);
            totpCodeView.setText(Totp.format(code));
            int rem = Totp.secondsRemaining(entry.totpPeriod);
            if (totpTimerView != null) {
                totpTimerView.setText(rem + " 秒后刷新");
                totpTimerView.setTextColor(rem <= 5 ? Ui.WARN : Ui.TEXT_DIM);
            }
        } catch (Exception e) {
            totpCodeView.setText("密钥有误");
        }

        if (handler != null) {
            handler.postDelayed(this::tickTotp, 1000);
        }
    }

    private void copy(String text, String what) {
        if (text == null || text.isEmpty()) {
            Toast.makeText(this, "没有内容可复制", Toast.LENGTH_SHORT).show();
            return;
        }
        // 统一走 ClipboardUtil：到期时比对内容，还是这份才清
        // （以前这里无条件清，会误清用户后来复制的东西）
        com.kemi.vault.util.ClipboardUtil.copy(this, what, text);
        Toast.makeText(this, what + "已复制", Toast.LENGTH_SHORT).show();
    }

    @Override
    public void onBackPressed() {
        finish();
    }
}
