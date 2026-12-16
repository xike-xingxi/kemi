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
import com.kemi.vault.data.LinkedAccounts;
import com.kemi.vault.data.Vault;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.Map;

/** 条目详情：看、复制、改。TOTP 会自己跳秒。 */
public class DetailActivity extends BaseActivity {

    private String entryId;
    private Entry entry;
    private TextView totpCodeView;
    private TextView totpTimerView;
    private View totpBar;
    private String lastTotpCode = "";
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
            if (pwToggle != null) { pwToggle.setText("阴"); pwToggle.setContentDescription("显示密码"); }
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
        if (animateRebuild && scroll != null) {
            animateRebuild = false;
            final ScrollView sc = scroll;
            sc.post(() -> Motion.fadeIn(sc, Motion.CHIP_MS));
        }
    }

    /** 置顶/恢复切换后重建时播一次淡入 */
    private boolean animateRebuild = false;

    /** 页根，onResume 里要重铺背景 */
    private ScrollView scroll;
    private LinearLayout outer;

    private void buildUi() {
        historySecretResets.clear();
        this.scroll = new ScrollView(this);
        LinearLayout root = Ui.column(this);
        int pad = Ui.dp(this, 18);
        root.setPadding(pad, Ui.dp(this, 2), pad, Ui.dp(this, 32));
        scroll.addView(root, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // 顶栏：固定在滚动区外面，标题居中
        LinearLayout back = Ui.backButton(this);
        back.setOnClickListener(v -> finish());

        TextView edit = Ui.text(this, "编辑", Ui.T_BUTTON, Ui.TEXT_ON_BG);
        edit.setTypeface(edit.getTypeface(), android.graphics.Typeface.BOLD);
        edit.setPadding(Ui.dp(this, 16), Ui.dp(this, 14), 0, Ui.dp(this, 14));
        edit.setMinHeight(Ui.dp(this, 48)); edit.setMinWidth(Ui.dp(this, 48));
        edit.setGravity(Gravity.CENTER_VERTICAL);
        Ui.asButton(edit, "编辑「" + (entry.title.isEmpty() ? "未命名" : entry.title) + "」"); // 星A1
        Ui.pressable(edit);
        edit.setOnClickListener(v -> {
            Intent i = new Intent(this, EditActivity.class);
            i.putExtra("entryId", entry.id);
            startActivity(i);
        });
        // C3-4：右侧「编辑 + ⋯」，⋯ 里放移入回收站
        // （行内撤删除后，删除两步可达：⋯→移入回收站→确认门）
        LinearLayout rightBox = Ui.row(this);
        rightBox.addView(edit);
        Ui.OverflowButton overflow = new Ui.OverflowButton(this);
        Ui.pressable(overflow);
        Ui.asButton(overflow, "更多操作");
        overflow.setOnClickListener(v -> showDetailOverflow());
        rightBox.addView(overflow);
        String typeName0 = categoryName();
        // U08：顶栏不再重复条目名，放分类名；大标题保留
        View titleBar = Ui.topBar(this, back, typeName0, rightBox);
        titleBar.setPadding(pad, Ui.dp(this, 6), pad, Ui.dp(this, 2));

        // 标题区进深玻璃面板：大标题/分类/置顶 pill 不再裸压亮光晕
        // （深玻璃面全屏白字 5.08–5.96:1，REVIEW-183-B 复算）
        LinearLayout headBox = Ui.column(this);
        int hp = Ui.dp(this, 16);
        headBox.setPadding(hp, Ui.dp(this, 10), hp, Ui.dp(this, 10)); // 1.9.8 上下 16→10
        TextView title = Ui.labelOnBg(this, entry.title.isEmpty() ? "(未命名)" : entry.title, Ui.T_DETAIL_TITLE);
        title.setMaxLines(2);
        title.setEllipsize(android.text.TextUtils.TruncateAt.END);
        title.setLineSpacing(0, 1.15f);
        headBox.addView(title);

        // 星V7：分类名顶栏已显示，标题下不再重复一遍

        // v3 置顶切换：标题下 pill，置顶的在列表里始终排前面
        LinearLayout pinRow = Ui.row(this);
        pinRow.setPadding(0, Ui.dp(this, 6), 0, 0);
        TextView pinBtn = Ui.pill(this,
                entry.pinned ? "已置顶 · 点按取消" : "置顶这条",
                entry.pinned ? Ui.TEXT : Ui.TEXT_ON_BG,
                entry.pinned ? 0xD9FFFFFF : Ui.CHIP_GLASS);
        pinBtn.setContentDescription(entry.pinned
                ? "已置顶，点按取消置顶" : "置顶这条，置顶后在列表里排前面");
        Ui.pressable(pinBtn);
        pinBtn.setOnClickListener(v -> togglePin());
        pinRow.addView(pinBtn);
        headBox.addView(pinRow);
        root.addView(Ui.glassPanel(this, headBox, false, false),
                new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT));

        // 在回收站里的条目（一般从回收站页恢复，这里兜底提示）
        if (entry.isDeleted()) {
            root.addView(Ui.spacer(this, 6));
            LinearLayout trashCard = Ui.compactCard(this) /*1.9.8*/;
            trashCard.addView(Ui.text(this,
                "这条在回收站里，30 天内可恢复，超期自动彻底删除。",
                Ui.T_BODY_S, Ui.WARN));
            TextView restoreBtn = Ui.primaryButton(this, "恢复到列表");
            Ui.pressable(restoreBtn);
            restoreBtn.setOnClickListener(v -> {
                Vault cur = App.get().getVault();
                if (cur != null && cur.restoreFromTrash(entry.id)) {
                    entry = cur.findById(entryId);
                    persistOnly("已恢复到列表");
                }
            });
            LinearLayout.LayoutParams rLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT);
            rLp.topMargin = Ui.dp(this, 6);
            trashCard.addView(restoreBtn, rLp);
            root.addView(trashCard);
        }

        root.addView(Ui.spacer(this, 6)); // 1.9.8 原 18
        if (entry.username.isEmpty() && entry.email.isEmpty() && entry.password.isEmpty()
                && entry.urls.isEmpty() && (entry.totpSecret == null || entry.totpSecret.isEmpty())
                && LinkedAccounts.read(entry).isEmpty()) {
            LinearLayout hint = Ui.compactCard(this) /*1.9.8*/;
            hint.addView(Ui.text(this, "这条还没填账号密码，点右上「编辑」补上。", Ui.T_BODY, Ui.TEXT_DIM));
            root.addView(hint);
            root.addView(Ui.spacer(this, 4)); // 1.9.8 卡距 10→4
        }

        // 网址
        if (!entry.urls.isEmpty()) {
            LinearLayout card = Ui.compactCard(this) /*1.9.8*/;
            card.addView(Ui.labelInCard(this, entry.urls.size() > 1 ? "网址（" + entry.urls.size() + " 个）" : "网址"));
            for (String u : entry.urls) {
                LinearLayout urlRow = Ui.row(this);
                // 星N9：展示掩掉 userinfo 里的密码串，复制仍是原文
                TextView l = Ui.text(this,
                        com.kemi.vault.util.DomainUtil.maskUserinfo(u),
                        Ui.T_BODY, Ui.LINK);
                l.setPaintFlags(l.getPaintFlags() | android.graphics.Paint.UNDERLINE_TEXT_FLAG); // 星A8 链接下划线
                l.setGravity(Gravity.CENTER_VERTICAL);
                l.setMinHeight(Ui.dp(this, 48)); // 星A8
                l.setPadding(0, Ui.dp(this, 3), 0, Ui.dp(this, 3));
                l.setMaxLines(2);
                l.setEllipsize(android.text.TextUtils.TruncateAt.END);
                Ui.pressable(l);
                l.setOnClickListener(v -> copy(u, "网址"));
                Ui.asButton(l, "复制网址 "
                        + com.kemi.vault.util.DomainUtil.maskUserinfo(u));
                urlRow.addView(l, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
                TextView open = Ui.pill(this, "打开", Ui.accent(this), 0x1A000000);
                open.setOnClickListener(v -> {
                    // 星N12：只开 http/https，intent:/javascript:
                    // 等任意 scheme 不 ACTION_VIEW（导入数据可带
                    // 恶意 scheme），改为复制让用户自己判断
                    if (!com.kemi.vault.util.DomainUtil.isHttpUrl(u)) {
                        Toast.makeText(this,
                                "这个网址不是 http/https，已帮你复制",
                                Toast.LENGTH_LONG).show();
                        copy(u, "网址");
                        return;
                    }
                    try {
                        String url = u.contains("://") ? u : "https://" + u;
                        startActivity(new Intent(Intent.ACTION_VIEW, android.net.Uri.parse(url)));
                    } catch (Exception ex) {
                        Toast.makeText(this, "打不开这个网址，已帮你复制", Toast.LENGTH_LONG).show();
                        copy(u, "网址");
                    }
                });
                urlRow.addView(open);
                card.addView(urlRow);
            }
            root.addView(card);
            root.addView(Ui.spacer(this, 4)); // 1.9.8 卡距 10→4
        }

        // v3 关联的 App（包名）：原生 App 登录时靠它精确匹配自动填。
        // 登录/自定义分类没关联也占一行提示去哪加；银行卡/笔记/身份不显示。
        boolean pkgRelevant = entry.type != Entry.TYPE_CARD
                && entry.type != Entry.TYPE_NOTE
                && entry.type != Entry.TYPE_IDENTITY;
        if (pkgRelevant || (entry.packageNames != null
                && !entry.packageNames.isEmpty())) {
            LinearLayout card = Ui.compactCard(this) /*1.9.8*/;
            card.addView(Ui.labelInCard(this, "关联的 App"));
            if (entry.packageNames == null || entry.packageNames.isEmpty()) {
                TextView none = Ui.text(this,
                    "未关联 App，编辑里加包名可自动填。",
                    Ui.T_BODY_S, Ui.TEXT_DIM);
                none.setLineSpacing(0, 1.15f);
                none.setPadding(0, Ui.dp(this, 2), 0, Ui.dp(this, 2));
                card.addView(none);
            } else {
                for (String pkg : entry.packageNames) {
                    LinearLayout pkgRow = Ui.row(this);
                    pkgRow.setPadding(0, Ui.dp(this, 2), 0, Ui.dp(this, 2));
                    TextView pv = Ui.text(this, pkg, Ui.T_BODY_S, Ui.TEXT);
                    pv.setTypeface(android.graphics.Typeface.MONOSPACE);
                    pv.setSingleLine(true);
                    pv.setEllipsize(android.text.TextUtils.TruncateAt.END);
                    pkgRow.addView(pv, new LinearLayout.LayoutParams(
                            0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
                    TextView cp = Ui.pill(this, "复制", Ui.accent(this), 0x1A000000);
                    cp.setContentDescription("复制包名 " + pkg);
                    final String pkgCopy = pkg;
                    cp.setOnClickListener(v -> { copy(pkgCopy, "包名"); Motion.copied(cp); });
                    pkgRow.addView(cp);
                    card.addView(pkgRow);
                }
            }
            root.addView(card);
            root.addView(Ui.spacer(this, 4)); // 1.9.8 卡距 10→4
        }

        // 账号类合并一张卡（U09）。邮箱/手机号经
        // LinkedAccounts.read 取值：专用字段为空时回退
        // custom 同名键（旧手工字段存量），与编辑回显一致，
        // 不然详情看不见、关联卡又跳过这两项等于藏数据。
        java.util.Map<String, String> linkedAcct =
                LinkedAccounts.read(entry);
        String emailVal = linkedAcct.get(LinkedAccounts.EMAIL);
        String phoneVal = linkedAcct.get(LinkedAccounts.PHONE);
        if (!entry.username.isEmpty() || emailVal != null || phoneVal != null) {
            LinearLayout card = Ui.compactCard(this) /*1.9.8*/;
            boolean firstRow = true;
            String[][] acct = {{"账号", entry.username}, {"邮箱", emailVal}, {"手机号", phoneVal}};
            for (String[] a : acct) {
                if (a[1] == null || a[1].isEmpty()) continue;
                if (!firstRow) card.addView(Ui.divider(this));
                firstRow = false;
                addAccountRow(card, a[0], a[1], false);
            }
            root.addView(card);
            root.addView(Ui.spacer(this, 4)); // 1.9.8 卡距 10→4
        }

        // 密码
        if (!entry.password.isEmpty() || entry.type == Entry.TYPE_LOGIN) {
            LinearLayout card = Ui.compactCard(this) /*1.9.8*/;

            LinearLayout head = Ui.row(this);
            TextView lbl = Ui.text(this, "密码", Ui.T_LABEL, Ui.TEXT_DIM);
            head.addView(lbl);
            head.addView(Ui.flexible(this));

            pwToggle = Ui.text(this, "阴", Ui.T_BODY, Ui.accent(this));
            pwToggle.setPadding(Ui.dp(this, 10), Ui.dp(this, 4), 0, Ui.dp(this, 4)); pwToggle.setMinHeight(Ui.dp(this,48)); pwToggle.setMinWidth(Ui.dp(this,56)); pwToggle.setGravity(Gravity.CENTER); Ui.asButton(pwToggle, "显示密码");
            Ui.pressable(pwToggle);
            pwToggle.setOnClickListener(v -> {
                pwShown = !pwShown;
                renderPassword();
                pwToggle.setText(pwShown ? "阳" : "阴");
                pwToggle.setContentDescription(pwShown ? "隐藏密码" : "显示密码");
                pwToggle.announceForAccessibility(pwShown ? "密码已显示" : "密码已隐藏");
            });
            head.addView(pwToggle);
            card.addView(head);

            pwValueView = Ui.text(this, "", Ui.T_ICON, Ui.TEXT);
            pwValueView.setPadding(0, Ui.dp(this, 4), 0, Ui.dp(this, 4));
            pwValueView.setTypeface(android.graphics.Typeface.MONOSPACE);
            card.addView(pwValueView);
            renderPasswordContent();

            TextView copyBtn = Ui.primaryButton(this, "复制密码");
            copyBtn.setContentDescription("复制「" + (entry.title.isEmpty() ? "未命名" : entry.title) + "」的密码"); // 星A1
            Ui.pressable(copyBtn);
            copyBtn.setOnClickListener(v -> { copy(entry.password, "密码"); Motion.copied(copyBtn); });
            card.addView(copyBtn, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

            root.addView(card);
            root.addView(Ui.spacer(this, 4)); // 1.9.8 卡距 10→4
        }

        // TOTP
        if (entry.totpSecret != null && !entry.totpSecret.isEmpty()) {
            LinearLayout card = Ui.compactCard(this) /*1.9.8*/;
            card.addView(Ui.labelInCard(this, "动态验证码"));

            LinearLayout codeRow = Ui.row(this);
            totpCodeView = Ui.text(this, "------", Ui.T_TOTP, Ui.TEXT);
            totpCodeView.setTypeface(android.graphics.Typeface.MONOSPACE);
            codeRow.addView(totpCodeView);
            codeRow.addView(Ui.hspacer(this, 14));

            totpTimerView = Ui.text(this, "", Ui.T_BODY_S, Ui.TEXT_DIM);
            codeRow.addView(totpTimerView);
            card.addView(codeRow);
            totpBar = new View(this);
            totpBar.setBackground(Ui.roundRect(Ui.accent(this), Ui.R_MICRO, this));
            LinearLayout.LayoutParams barLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(this, 4));
            barLp.topMargin = Ui.dp(this, 4);
            card.addView(totpBar, barLp);
            totpCodeView.setOnClickListener(v -> copyTotpNow());
            Ui.asButton(totpCodeView, "动态验证码，点按复制");

            TextView copyTotp = Ui.surfaceButton(this, "复制验证码");
            LinearLayout.LayoutParams cLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            cLp.topMargin = Ui.dp(this, 6);
            Ui.pressable(copyTotp);
            copyTotp.setOnClickListener(v -> copyTotpNow());
            card.addView(copyTotp, cLp);

            root.addView(card);
            root.addView(Ui.spacer(this, 4)); // 1.9.8 卡距 10→4
        }

        // 备注（星N11：默认掩码，点按切换显隐，pill 复制）
        if (entry.notes != null && !entry.notes.isEmpty()) {
            LinearLayout card = Ui.compactCard(this) /*1.9.8*/;
            LinearLayout head = Ui.row(this);
            head.addView(Ui.labelInCard(this, "备注"));
            head.addView(Ui.flexible(this));
            TextView cpNotes = Ui.pill(this, "复制", Ui.accent(this), 0x1A000000);
            cpNotes.setContentDescription("复制备注");
            cpNotes.setOnClickListener(v -> {
                copy(entry.notes, "备注");
                Motion.copied(cpNotes);
            });
            head.addView(cpNotes);
            card.addView(head);
            TextView n = Ui.text(this, "••••••（点按显示）", Ui.T_BODY, Ui.TEXT_DIM);
            n.setPadding(0, Ui.dp(this, 4), 0, Ui.dp(this, 4));
            n.setLineSpacing(0, 1.3f);
            n.setMinHeight(Ui.dp(this, 48));
            final boolean[] notesShown = {false};
            Ui.pressable(n);
            Ui.asButton(n, "备注已隐藏，点按显示");
            n.setOnClickListener(v -> {
                notesShown[0] = !notesShown[0];
                n.setText(notesShown[0] ? entry.notes : "••••••（点按显示）");
                n.setTextColor(notesShown[0] ? Ui.TEXT : Ui.TEXT_DIM);
                Ui.asButton(n, notesShown[0]
                        ? "备注已显示，点按隐藏" : "备注已隐藏，点按显示");
            });
            card.addView(n);
            root.addView(card);
            root.addView(Ui.spacer(this, 4)); // 1.9.8 卡距 10→4
        }

        // 关联账号（2.0.0 弹窗多选的全部方式：QQ/微信/
        // 支付宝…/其他；邮箱/手机号已在上面账号卡里，不重复）
        //
        // 存的时候塞在 custom 里（键名即方式名）——库文件
        // 格式不变、老库照读。存法藏在实现里没关系，显示上
        // 不该露馅：拎出来单独一张「关联账号」卡，别混进
        // 「自定义字段」让人以为降级了。
        renderLinkedAccounts(root);

        // 自定义字段（关联账号已经在上面单独显示，这里跳过）
        if (hasPlainCustom()) {
            LinearLayout card = Ui.compactCard(this) /*1.9.8*/;
            card.addView(Ui.labelInCard(this, "自定义字段"));
            for (Map.Entry<String, String> e : entry.custom.entrySet()) {
                if (LinkedAccounts.isLinkedKey(e.getKey())) continue;
                LinearLayout row = Ui.row(this);
                TextView k = Ui.text(this, e.getKey(), Ui.T_BODY_S, Ui.TEXT_DIM);
                row.addView(k);
                row.addView(Ui.flexible(this));

                final String key = e.getKey();
                final String val0 = e.getValue();
                boolean launchable = isLaunchable(key, val0);

                // 星N11：自定义值默认掩码，点值切换显隐，pill 复制。
                // F14 例外：过期类字段的日期不是秘密，直接显示，
                // 临期/过期标红+文字标（不只靠颜色，读屏也读得到）
                long[] daysLeft = new long[1];
                int expiry = com.kemi.vault.util.ExpiryUtil.status(
                        key, val0,
                        com.kemi.vault.util.ExpiryUtil.todayDays(),
                        daysLeft);
                boolean expiryAlert = expiry
                        == com.kemi.vault.util.ExpiryUtil.EXPIRED
                        || expiry == com.kemi.vault.util.ExpiryUtil.EXPIRING;
                TextView val;
                if (expiry != com.kemi.vault.util.ExpiryUtil.UNKNOWN) {
                    String suffix = expiry
                            == com.kemi.vault.util.ExpiryUtil.EXPIRED
                            ? "（已过期 " + (-daysLeft[0]) + " 天）"
                            : expiry == com.kemi.vault.util.ExpiryUtil.EXPIRING
                                    ? "（还有 " + daysLeft[0] + " 天到期）"
                                    : "";
                    val = Ui.text(this, val0 + suffix, Ui.T_BODY,
                            expiryAlert ? Ui.DANGER : Ui.TEXT);
                    if (expiryAlert) {
                        val.setTypeface(val.getTypeface(),
                                android.graphics.Typeface.BOLD);
                        k.setTextColor(Ui.DANGER);
                    }
                    val.setContentDescription(key + " " + val0 + suffix);
                } else {
                    val = Ui.text(this, "••••••", Ui.T_BODY, Ui.TEXT);
                    final boolean[] valShown = {false};
                    Ui.pressable(val);
                    Ui.asButton(val, key + "已隐藏，点按显示");
                    val.setOnClickListener(v -> {
                        valShown[0] = !valShown[0];
                        val.setText(valShown[0] ? val0 : "••••••");
                        Ui.asButton(val, key + (valShown[0]
                                ? "已显示，点按隐藏" : "已隐藏，点按显示"));
                    });
                }
                val.setMaxLines(2); // 星A7 大字体允许两行
                val.setEllipsize(android.text.TextUtils.TruncateAt.END);
                val.setGravity(Gravity.END);
                val.setMinHeight(Ui.dp(this, 48));
                row.addView(val, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
                TextView cp = Ui.pill(this, "复制", Ui.accent(this), 0x1A000000);
                cp.setContentDescription("复制" + key);
                LinearLayout.LayoutParams cpLp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT);
                cpLp.leftMargin = Ui.dp(this, 16); // 星I6 复制/相邻按钮间距
                cp.setOnClickListener(v -> { copy(val0, key); Motion.copied(cp); });
                row.addView(cp, cpLp);

                // QQ / 微信：多给一个「打开」按钮，省得自己去翻手机
                if (launchable) {
                    TextView open = Ui.text(this, "打开", Ui.T_BODY_S, Ui.accent(this));
                    open.setPadding(Ui.dp(this, 14), Ui.dp(this, 10), Ui.dp(this, 14), Ui.dp(this, 10)); open.setMinHeight(Ui.dp(this,48)); open.setMinWidth(Ui.dp(this,48)); open.setGravity(Gravity.CENTER); Ui.asButton(open, "打开");
                    open.setBackground(Ui.roundRectStroke(0x1FFFFFFF, Ui.R_SMALL, 0x40FFFFFF, 1, this));
                    Ui.pressable(open);
                    open.setOnClickListener(v -> launchApp(key, val0));
                    LinearLayout.LayoutParams olp = new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.WRAP_CONTENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT);
                    olp.leftMargin = Ui.dp(this, 8);
                    row.addView(open, olp);
                }
                row.setPadding(0, Ui.dp(this, 4), 0, Ui.dp(this, 4)); // 1.9.8
                card.addView(row);
            }
            root.addView(card);
            root.addView(Ui.spacer(this, 4)); // 1.9.8 卡距 10→4
        }

        // 密码历史
        if (!entry.history.isEmpty()) {
            LinearLayout card = Ui.compactCard(this) /*1.9.8*/;
            card.addView(Ui.labelInCard(this, "密码历史（" + entry.history.size() + " 条）"));
            SimpleDateFormat f = new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault());
            for (Entry.PasswordHistory h : entry.history) {
                LinearLayout row = Ui.row(this);
                TextView t = Ui.text(this, f.format(new Date(h.changedAt)), Ui.T_LABEL, Ui.TEXT_DIM);
                row.addView(t);
                row.addView(Ui.flexible(this));

                final String oldPw = h.password;
                final TextView show = Ui.text(this, "••••••", Ui.T_BODY_S, Ui.TEXT);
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
                show.setMinHeight(Ui.dp(this,48));
                Ui.asButton(show, "显示或隐藏旧密码");
                row.addView(show);
                TextView hcp = Ui.pill(this, "复制", Ui.accent(this), 0x1A000000);
                hcp.setOnClickListener(v -> { copy(oldPw, "旧密码"); Motion.copied(hcp); });
                row.addView(hcp);
                TextView restore = Ui.pill(this, "恢复", Ui.accent(this), 0x1A000000);
                restore.setOnClickListener(v -> confirmRestoreHistory(oldPw));
                row.addView(restore);
                row.setPadding(0, Ui.dp(this, 4), 0, Ui.dp(this, 4)); // 1.9.8
                card.addView(row);
            }
            TextView clearHist = Ui.pill(this, "清空历史", Ui.DANGER, 0x1A000000);
            clearHist.setOnClickListener(v -> {
                android.app.AlertDialog d = Ui.showSecure(new android.app.AlertDialog.Builder(this, Ui.dialogTheme(this))
                    .setTitle("清空密码历史？")
                    .setMessage("旧密码记录会全部删掉，找不回来。当前密码不受影响。")
                    .setNegativeButton("取消", null)
                    .setPositiveButton("清空", (dd, w) -> {
                        entry.history.clear();
                        saveEntry("历史已清空");
                    }).create());
                android.widget.Button pos = d.getButton(android.app.AlertDialog.BUTTON_POSITIVE);
                if (pos != null) pos.setTextColor(Ui.DANGER);
            });
            card.addView(clearHist);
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
        qrLp.topMargin = Ui.dp(this, 8);
        root.addView(qrBtn, qrLp);

        // 时间信息
        SimpleDateFormat f2 = new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault());
        TextView meta = Ui.text(this,
            "创建 " + f2.format(new Date(entry.createdAt))
            + "　·　改动 " + f2.format(new Date(entry.updatedAt)),
            // 这行在气泡外面，直接压在渐变背景上。
            // 原来用的深灰 (0xFF5C5C68) 压在深紫底色上等于看不见，
            // 换成背景专用的半透明白。
            Ui.T_LABEL, Ui.TEXT_ON_BG_DIM);
        meta.setPadding(Ui.dp(this, 4), Ui.dp(this, 6), 0, 0);
        Ui.onBgBackdrop(meta, Ui.R_PILL); // 星V2/V5
        root.addView(meta);

        outer = Ui.pinnedTop(this, titleBar, scroll);
        outer.setBackground(com.kemi.vault.ui.Wallpaper.create(this,
                com.kemi.vault.ui.Wallpaper.current(this)));
        setContentView(outer);
        Ui.applySystemBarInsets(outer);
        Ui.useLightSystemBarIcons(this);
    }

    /** 分类名走库内定义（v3 随库）；未知 categoryId 显示未分类不串类 */
    private String categoryName() {
        Vault v = App.get().getVault();
        if (v != null && v.isUnlocked()) {
            Ui.ensureCategoriesInVault(this, v);
            return v.categoryDisplayName(entry);
        }
        if (entry.categoryId != null && !entry.categoryId.isEmpty()) {
            return com.kemi.vault.data.FieldStore.displayName(this, entry.categoryId);
        }
        return com.kemi.vault.data.FieldStore.displayName(this,
                com.kemi.vault.data.FieldStore.idOfType(this, entry.type));
    }

    /** 详情 ⋯ 菜单（C3-4）：移入回收站 */
    private void showDetailOverflow() {
        Ui.showSecure(new android.app.AlertDialog.Builder(this,
                Ui.dialogTheme(this))
            .setTitle(entry.title.isEmpty() ? "(未命名)" : entry.title)
            .setItems(new String[]{"移入回收站"}, (d, which) ->
                    confirmDeleteFromDetail())
            .create());
    }

    /**
     * 详情页移入回收站：与列表长按同一确认门口径
     * （派单未明说，按确认门一致性处理）；删后落盘、
     * finish 回列表，列表刷新与 ⋯ 红点随 onResume 更新。
     */
    private void confirmDeleteFromDetail() {
        String who = !entry.username.isEmpty() ? entry.username
                : (!entry.email.isEmpty() ? entry.email
                : (!entry.phone.isEmpty() ? entry.phone : ""));
        String msg = "「" + (entry.title.isEmpty() ? "(未命名)"
                : entry.title) + "」";
        if (!who.isEmpty()) msg += " / " + who;
        msg += "\n\n会移入回收站，30 天内可以在「回收站」里恢复。";
        Ui.showSecure(new android.app.AlertDialog.Builder(this,
                Ui.dialogTheme(this))
            .setTitle("移入回收站？")
            .setMessage(msg)
            .setNegativeButton("取消", null)
            .setPositiveButton("移入回收站", (d, w) -> {
                Vault v = App.get().getVault();
                if (v == null || !v.delete(entry.id)) {
                    Toast.makeText(this, "没移成，再试一次",
                            Toast.LENGTH_SHORT).show();
                    return;
                }
                com.kemi.vault.data.VaultSaver.saveAsync(this, v,
                    new com.kemi.vault.data.VaultSaver.Done() {
                        @Override public void onSaved() {
                            Toast.makeText(DetailActivity.this,
                                    "已移入回收站",
                                    Toast.LENGTH_SHORT).show();
                            finish();
                        }
                        @Override public void onError(String m) {
                            Toast.makeText(DetailActivity.this,
                                    "移入回收站后保存失败：" + m,
                                    Toast.LENGTH_LONG).show();
                            finish();
                        }
                    });
            })
            .create());
    }

    /** 置顶/取消置顶（核心刷 updatedAt），落盘后重建本页 */
    private void togglePin() {
        Vault v = App.get().getVault();
        if (v == null) {
            Toast.makeText(this, "库已锁定，先解锁", Toast.LENGTH_SHORT).show();
            return;
        }
        if (!v.togglePinned(entry.id)) {
            Toast.makeText(this, "没找到这条，再试一次", Toast.LENGTH_SHORT).show();
            return;
        }
        Entry fresh = v.findById(entryId);
        if (fresh != null) entry = fresh;
        persistOnly(entry.pinned ? "已置顶，列表里排前面" : "已取消置顶");
    }

    /** 只落盘不 v.save（置顶/恢复已由核心改好，别再刷一遍） */
    private void persistOnly(String okMsg) {
        Vault v = App.get().getVault();
        if (v == null) return;
        animateRebuild = true;
        com.kemi.vault.data.VaultSaver.saveAsync(this, v,
            new com.kemi.vault.data.VaultSaver.Done() {
                @Override public void onSaved() {
                    Toast.makeText(DetailActivity.this, okMsg,
                            Toast.LENGTH_SHORT).show();
                    rebuild();
                }
                @Override public void onError(String msg) {
                    Toast.makeText(DetailActivity.this, msg,
                            Toast.LENGTH_LONG).show();
                    rebuild();
                }
            });
    }

    private void renderPassword() {
        if (pwValueView != null) {
            pwValueView.setText(pwShown
                ? entry.password
                : repeat("•", 12)); // X21 固定圆点不泄露长度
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
    /** 除了关联账号，还有没有别的自定义字段 */
    private boolean hasPlainCustom() {
        for (String k : entry.custom.keySet()) {
            if (!LinkedAccounts.isLinkedKey(k)) return true;
        }
        return false;
    }

    /**
     * 「关联账号」卡（2.0.0）：弹窗多选的全部方式按正式
     * 账号只读展示（标签+值+复制，QQ/微信另挂「打开」），
     * 紧凑口径同账号卡。邮箱/手机号已在账号卡展示，
     * 这里跳过不重复；其他方式显示名去掉「关联·」前缀。
     */
    private void renderLinkedAccounts(LinearLayout root) {
        java.util.Map<String, String> linked = LinkedAccounts.read(entry);
        linked.remove(LinkedAccounts.EMAIL);
        linked.remove(LinkedAccounts.PHONE);
        if (linked.isEmpty()) return;

        LinearLayout card = Ui.compactCard(this) /*1.9.8*/;
        card.addView(Ui.labelInCard(this, "关联账号"));
        boolean first = true;
        for (Map.Entry<String, String> en : linked.entrySet()) {
            if (!first) card.addView(Ui.spacer(this, 4));
            first = false;
            addAccountRow(card, LinkedAccounts.displayName(en.getKey()),
                    en.getValue(), true);
        }
        root.addView(card);
        root.addView(Ui.spacer(this, 4)); // 1.9.8 卡距 10→4
    }

    /** 一行「标签 + 值 + 复制」，可选再挂个「打开」 */
    private void addAccountRow(LinearLayout card, String label, String value, boolean launchable) {
        LinearLayout row = Ui.row(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, Ui.dp(this, 4), 0, Ui.dp(this, 4)); // 1.9.8

        LinearLayout box = Ui.column(this);
        box.addView(Ui.text(this, label, Ui.T_LABEL, Ui.TEXT_DIM));
        TextView v = Ui.text(this, value, Ui.T_BUTTON, Ui.TEXT);
        v.setPadding(0, Ui.dp(this, 2), 0, 0);
        Ui.pressable(v);
        v.setOnClickListener(x -> copy(value, label));
        v.setMaxLines(2); // 星A7 大字体允许两行不截断
        v.setEllipsize(android.text.TextUtils.TruncateAt.END);
        // REVIEW-181：值与复制 pill 合并停靠——值不单独停靠，
        // pill 描述带 label+值，读屏一站读完
        v.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        box.addView(v);
        row.addView(box, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView cp = Ui.pill(this, "复制", Ui.accent(this), 0x1A000000);
        cp.setContentDescription("复制" + label + " " + value); // 星A1
        LinearLayout.LayoutParams cpLp2 = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        cpLp2.leftMargin = Ui.dp(this, 16); // 星I6 间距防误触
        cp.setOnClickListener(x -> { copy(value, label); Motion.copied(cp); });
        row.addView(cp, cpLp2);

        if (launchable && isLaunchable(label, value)) {
            TextView open = Ui.text(this, "打开", Ui.T_BODY_S, Ui.accent(this));
            open.setPadding(Ui.dp(this, 14), Ui.dp(this, 10), Ui.dp(this, 14), Ui.dp(this, 10)); open.setMinHeight(Ui.dp(this,48)); open.setMinWidth(Ui.dp(this,48)); open.setGravity(Gravity.CENTER); Ui.asButton(open, "打开");
            open.setBackground(Ui.roundRectStroke(0x1FFFFFFF, Ui.R_SMALL, 0x40FFFFFF, 1, this));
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
            Toast.makeText(this, "打不开这个应用，账号已复制，手动打开粘贴吧", Toast.LENGTH_LONG).show();
        }
    }

    private void addFieldCard(LinearLayout root, String label, String value, boolean secret) {
        LinearLayout card = Ui.compactCard(this) /*1.9.8*/;
        LinearLayout head = Ui.row(this);
        head.addView(Ui.text(this, label, Ui.T_LABEL, Ui.TEXT_DIM));
        head.addView(Ui.flexible(this));
        TextView cp = Ui.text(this, "复制", Ui.T_BODY_S, Ui.accent(this));
        cp.setPadding(Ui.dp(this, 10), Ui.dp(this, 4), 0, Ui.dp(this, 4));
        Ui.pressable(cp);
        cp.setOnClickListener(v -> { copy(value, label); Motion.copied(cp); });
        head.addView(cp);
        card.addView(head);

        TextView v = Ui.text(this, value, Ui.T_BUTTON, Ui.TEXT);
        v.setPadding(0, Ui.dp(this, 4), 0, Ui.dp(this, 2));
        card.addView(v);

        root.addView(card);
        root.addView(Ui.spacer(this, 4)); // 1.9.8 卡距 10→4
    }

    /** TOTP 定时链具名 Runnable，排程前先撤旧的防叠加（P4） */
    private final Runnable totpTick = this::tickTotp;

    private void tickTotp() {
        if (!running) return;
        if (entry.totpSecret == null || entry.totpSecret.isEmpty()) return;
        if (totpCodeView == null) return;

        try {
            // 用条目自己的算法/位数/周期（otpauth 导入的非默认参数靠这个生效）
            String code = Totp.generate(entry.totpSecret, System.currentTimeMillis(),
                    entry.totpDigits, entry.totpPeriod, entry.totpAlgo);
            if (!code.equals(lastTotpCode)) {
                lastTotpCode = code;
                totpCodeView.setText(Totp.format(code));
            }
            int rem = Totp.secondsRemaining(entry.totpPeriod);
            if (totpTimerView != null) {
                String timerText = rem <= 5 ? rem + " 秒后刷新，快过期了" : rem + " 秒后刷新";
                if (!timerText.equals(totpTimerView.getText().toString())) totpTimerView.setText(timerText);
                totpTimerView.setTextColor(rem <= 5 ? Ui.WARN : Ui.TEXT_DIM);
                totpTimerView.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            }
            totpCodeView.setContentDescription("动态验证码 " + Totp.format(code) + "，" + rem + " 秒后刷新，点按复制");
            if (totpBar != null && totpBar.getParent() instanceof View) {
                int parentW = ((View) totpBar.getParent()).getWidth();
                if (parentW > 0) {
                    float frac = entry.totpPeriod <= 0 ? 1f : rem / (float) entry.totpPeriod;
                    LinearLayout.LayoutParams lp = (LinearLayout.LayoutParams) totpBar.getLayoutParams();
                    lp.width = Math.max(Ui.dp(this, 8), (int) (parentW * frac));
                    totpBar.setLayoutParams(lp);
                    totpBar.setBackground(Ui.roundRect(rem <= 5 ? Ui.DANGER : Ui.accent(this), Ui.R_MICRO, this));
                }
            }
        } catch (Exception e) {
            totpCodeView.setText("密钥有误");
        }

        if (handler != null) {
            handler.removeCallbacks(totpTick);
            handler.postDelayed(totpTick, 1000);
        }
    }

    private void copyTotpNow() {
        if (totpCodeView == null) return;
        // 1.8.8 BUG-2：密钥无效时码面是「密钥有误」，旧版只拦
        // 含 - 的占位符，会把提示文字复制进剪贴板。先验密钥、
        // 再验码面是纯数字，都过才复制。
        if (entry.totpSecret == null
                || !Totp.isValidSecret(entry.totpSecret)) {
            Toast.makeText(this, "动态验证码密钥有误，复制不了",
                    Toast.LENGTH_SHORT).show();
            return;
        }
        String c = totpCodeView.getText().toString().replace(" ", "");
        if (!c.matches("[0-9]+")) return;
        int rem = Totp.secondsRemaining(entry.totpPeriod);
        copy(c, "验证码");
        if (rem <= 3) Toast.makeText(this, "这个码快刷新了，粘贴后核对一下", Toast.LENGTH_LONG).show();
    }

    private void confirmRestoreHistory(String oldPw) {
        Ui.showSecure(new android.app.AlertDialog.Builder(this, Ui.dialogTheme(this))
            .setTitle("恢复成这个旧密码？")
            .setMessage("当前密码会进历史，不会丢。")
            .setNegativeButton("取消", null)
            .setPositiveButton("恢复", (d, w) -> {
                entry.changePassword(oldPw);
                saveEntry("已恢复旧密码");
            }).create());
    }

    private void saveEntry(String okMsg) {
        Vault v = App.get().getVault();
        if (v == null) { Toast.makeText(this, "库已锁定，先解锁", Toast.LENGTH_SHORT).show(); return; }
        v.save(entry);
        com.kemi.vault.data.VaultSaver.saveAsync(this, v, new com.kemi.vault.data.VaultSaver.Done() {
            @Override public void onSaved() { Toast.makeText(DetailActivity.this, okMsg, Toast.LENGTH_SHORT).show(); rebuild(); }
            @Override public void onError(String msg) { Toast.makeText(DetailActivity.this, msg, Toast.LENGTH_LONG).show(); }
        });
    }

    private void copy(String text, String what) {
        if (text == null || text.isEmpty()) {
            Toast.makeText(this, "没有内容可复制", Toast.LENGTH_SHORT).show();
            return;
        }
        // 统一走 ClipboardUtil：到期时比对内容，还是这份才清
        // （以前这里无条件清，会误清用户后来复制的东西）
        com.kemi.vault.util.ClipboardUtil.copy(this, what, text);
        Toast.makeText(this, "已复制「" + entry.title + "」的" + what, Toast.LENGTH_SHORT).show();
    }

    @Override
    public void onBackPressed() {
        finish();
    }
}
