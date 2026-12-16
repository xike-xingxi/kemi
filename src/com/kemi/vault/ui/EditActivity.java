package com.kemi.vault.ui;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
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
import com.kemi.vault.crypto.Crypto;
import com.kemi.vault.crypto.PasswordGenerator;
import com.kemi.vault.crypto.Totp;
import com.kemi.vault.data.Entry;
import com.kemi.vault.data.FieldStore;
import com.kemi.vault.data.LinkedAccounts;
import com.kemi.vault.data.Vault;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 新增 / 编辑一条密码。
 *
 * 宝宝列的那几样（名称、网址、账号、密码、邮箱）都在，
 * 再补了手机号、TOTP、备注、自定义字段。
 */
public class EditActivity extends BaseActivity implements App.IdleLockGuard {

    private String entryId;
    private Entry editing;
    private boolean isNew;

    // 输入控件
    private EditText titleInput;
    private EditText urlInput;
    private EditText usernameInput;
    /**
     * 关联账号（2.0.0 弹窗多选）：已选方式键（主流名或
     * 「关联·名字」）按清单顺序 + 各自填写框。勾选确认后
     * 填写框出现在常用组对应位置；值只活在输入框里，
     * 保存时经 LinkedAccounts.apply 落位（邮箱/手机走
     * 专用字段，其余走 custom，数据格式不变）。
     */
    private final List<String> linkedSelected = new ArrayList<>();
    private final java.util.Map<String, EditText> linkedInputs =
            new java.util.LinkedHashMap<>();
    private LinearLayout linkedBox;
    private TextView linkedBtn;
    private EditText passwordInput;
    private EditText totpInput;
    /** TOTP 非默认参数时的一行小字提示（算法/位数/周期） */
    private TextView totpParamsView;
    /** 当前条目的 TOTP 参数，随 otpauth 粘贴或原条目带入 */
    private String totpAlgo = "SHA1";
    private int totpDigits = 6;
    private int totpPeriod = 30;
    private EditText notesInput;
    private LinearLayout customContainer;
    private int type = Entry.TYPE_LOGIN;
    /** 当前选中的字段 id（FieldStore 那套） */
    private String fieldId = FieldStore.ID_LOGIN;
    /** 「字段」那一行右边显示当前字段名的控件 */
    private TextView fieldValueView;
    private TextView[] typeButtons;
    private TextView strengthView;
    private String lastStrengthLabel; // 星A5 强度播报去重
    private boolean passwordVisible = false;
    private TextView saveBtn;

    /** 自定义字段的内存列表，界面重建时按它渲染 */
    private final List<String[]> customs = new ArrayList<>();
    /** 网址多条 */
    private final List<String> urls = new ArrayList<>();
    /** v3 关联的 App 包名（内存列表，保存时写进条目） */
    private final List<String> packages = new ArrayList<>();
    private LinearLayout packageBox;
    private EditText packageInput;
    /** 已关联包名计数（多选一眼可见，renderPackages 同步） */
    private TextView packageCountView;
    /** 分类选择行（NEXT 链网址→分类→备注要用） */
    private LinearLayout fieldRow;
    /** 网址输入框（renderUrls 重建时同步，NEXT 链用） */
    private final List<EditText> urlInputs = new ArrayList<>();
    /** 自定义字段输入框（renderCustoms 重建时同步，NEXT 链用） */
    private final List<EditText> customInputs = new ArrayList<>();
    /** 高级组：折叠容器/标题行/状态字/展开态（折叠不算脏） */
    private LinearLayout advancedBody;
    private LinearLayout advancedHeader;
    private TextView advancedStateView;
    private View advancedCaretDown;
    private View advancedCaretUp;
    private boolean advancedExpanded = false;
    private android.animation.ValueAnimator advancedAnimator;
    /** 「同站其他账号」区块，网址变化时重画 */
    private LinearLayout otherAccountsBox;
    /** 网址输入区容器 */
    private LinearLayout urlBox;
    /** 输入网址时的防抖任务：停手 400ms 才重算同站账号 */
    private final Runnable otherRefresh = new Runnable() {
        @Override
        public void run() {
            refreshOtherAccounts();
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        // 编辑页全是明文凭据，不许截图/进最近任务缩略图
        getWindow().setFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE,
                android.view.WindowManager.LayoutParams.FLAG_SECURE);

        entryId = getIntent().getStringExtra("entryId");
        isNew = entryId == null;

        Vault vault = App.get().getVault();
        if (vault == null) {
            finish();
            return;
        }

        if (!isNew) {
            Entry found = vault.findById(entryId);
            if (found == null) {
                Toast.makeText(this, "找不到这条", Toast.LENGTH_SHORT).show();
                finish();
                return;
            }
            editing = found.copy();
            type = editing.type;
        } else {
            editing = new Entry();
        }

        // 把已有的网址和自定义字段装进内存列表
        urls.clear();
        urls.addAll(editing.urls);
        if (urls.isEmpty()) urls.add("");
        customs.clear();
        for (Map.Entry<String, String> e : editing.custom.entrySet()) {
            // 关联账号的键（QQ/微信/支付宝…/关联·名字）有自己的
            // 填写框，不再当普通自定义字段重复显示
            if (LinkedAccounts.isLinkedKey(e.getKey())) continue;
            customs.add(new String[]{e.getKey(), e.getValue()});
        }

        packages.clear();
        if (editing.packageNames != null) packages.addAll(editing.packageNames);

        // 分类 id 优先用条目自带的 categoryId（v3 随库），老数据按 type 还原
        fieldId = editing.categoryId != null && !editing.categoryId.isEmpty()
                ? editing.categoryId
                : FieldStore.idOfType(this, editing.type);
        type = editing.type;

        buildUi();
        fillFromEntry();
        // 旋转/被系统回收重建时，把上次没保存的输入恢复回来
        if (savedInstanceState != null) restoreInputs(savedInstanceState);
        refreshFieldRow();
        // 1.9.10 分组：编辑已有高级值（包名/TOTP/自定义含过期）
        // 自动展开，不把已有数据藏进折叠区；全空保持折叠。
        // 展开态不进 snapshot，折叠/展开本身不算脏。
        if (advancedHasValue()) setAdvancedExpanded(true, false);
        snapshot = formSnapshot();
    }

    private String snapshot = "";
    private String formSnapshot() {
        if (titleInput == null) return "";
        StringBuilder sb = new StringBuilder();
        EditText[] ins = {titleInput, usernameInput,
                passwordInput, totpInput, notesInput};
        for (EditText e : ins) sb.append(e == null ? "" : e.getText().toString()).append('\n');
        // 关联账号：勾选变化本身算脏（哪怕还没填值），值也算
        for (String k : linkedSelected) {
            EditText in = linkedInputs.get(k);
            sb.append("linked:").append(k).append('=')
              .append(in == null ? "" : in.getText().toString()).append('\n');
        }
        sb.append(fieldId).append('\n').append(urls).append('\n');
        sb.append(packages).append('\n')
          .append(packageInput == null ? "" : packageInput.getText().toString())
          .append('\n');
        for (String[] kv : customs) sb.append(kv[0]).append('=').append(kv[1]).append('\n');
        return sb.toString();
    }
    private boolean isDirty() { return !formSnapshot().equals(snapshot); }

    /** B-1：有未保存改动时闲置锁暂缓，不强锁丢输入（理由见 App 闲置 watcher） */
    @Override public boolean hasUnsavedInput() { return isDirty(); }

    /**
     * 保存界面输入，治「横竖屏一切/切后台被回收，整页白填」。
     * 网址和自定义字段的内存列表由 TextWatcher 实时同步，直接序列化它们；
     * 其余读输入框当前值。
     */
    /**
     * 星N10：Bundle 只留勾选态/fieldId/TOTP 参数，不存任何
     * 明文内容（标题/账号/备注/网址/自定义键都不进——Bundle
     * 会被系统保管甚至落盘）。旋转有 configChanges 不重建，
     * 输入不丢；进程被杀时库已锁、本页直接 finish，内容
     * 恢复本来就走不到，与星I3 口径一致。
     */
    @Override
    protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        if (titleInput == null) return;
        // 只存勾选了哪些方式（方式名不是明文账号值），不存值
        out.putStringArrayList("linkedSelected",
                new ArrayList<>(linkedSelected));
        out.putString("fieldId", fieldId);
        out.putString("totpAlgo", totpAlgo);
        out.putInt("totpDigits", totpDigits);
        out.putInt("totpPeriod", totpPeriod);
    }

    /** 恢复非明文状态（勾选/分类/TOTP 参数），内容靠 fillFromEntry */
    private void restoreInputs(Bundle b) {
        ArrayList<String> sel = b.getStringArrayList("linkedSelected");
        if (sel != null) {
            // 恢复勾选态（含勾了没填的），已回填的值保留
            java.util.Map<String, String> cur = currentLinkedValues();
            List<String> keys = new ArrayList<>();
            for (String k : sel) {
                String nk = LinkedAccounts.normalizeKey(k);
                if (nk != null && !keys.contains(nk)) keys.add(nk);
            }
            applyLinkedSelection(keys, cur);
        }
        String fid = b.getString("fieldId", null);
        if (fid != null) {
            fieldId = fid;
            type = categoryNumber(fid);
        }
        totpAlgo = b.getString("totpAlgo", "SHA1");
        totpDigits = b.getInt("totpDigits", 6);
        totpPeriod = b.getInt("totpPeriod", 30);
        updateTotpParamsHint();
        updateStrength(passwordInput.getText().toString());
        refreshOtherAccounts();
    }

    /** 页根，onResume 里要重铺背景 */
    private ScrollView scroll;
    private LinearLayout outer;

    @Override
    protected void onResume() {
        super.onResume();
        // 和其他页面对齐：离开太久被自动锁定时，这一页还开着就是明文摊在屏幕上，
        // 以前这页漏了这道检查（详情/列表/设置/待确认都有，就这页没有）。
        // 全局监听负责锁库，这里负责把页面送回解锁页
        if (App.get().requireReauthIfNeeded()) {
            startActivity(new android.content.Intent(this,
                    com.kemi.vault.ui.UnlockActivity.class));
            finish();
            return;
        }
        if (!App.get().hasVault()) { finish(); return; }
        if (outer != null) {
            com.kemi.vault.ui.Wallpaper.applyCurrent(outer, this);
        }
    }

    @Override
    protected void onPause() {
        // 高级组高度动画切后台即停并按展开态落位，不留半截残影
        if (advancedAnimator != null) {
            advancedAnimator.cancel();
            advancedAnimator = null;
        }
        if (advancedBody != null) {
            advancedBody.setAlpha(1f);
            ViewGroup.LayoutParams lp = advancedBody.getLayoutParams();
            if (lp != null) {
                lp.height = ViewGroup.LayoutParams.WRAP_CONTENT;
                advancedBody.setLayoutParams(lp);
            }
            advancedBody.setVisibility(
                    advancedExpanded ? View.VISIBLE : View.GONE);
        }
        super.onPause();
    }

    private void buildUi() {
        this.scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        // 1.9.9 R1：保存面板避让不在这里做。1.9.8 给 ScrollView 加
        // 74dp 下内距只扩大可滚范围——ScrollView 焦点矩形计算
        // （computeScrollDeltaToGetChildRectOnScreen）不计 paddingBottom，
        // 键盘 NEXT 链自动滚入时聚焦字段仍可对齐滚动区底边、钻到
        // 保存面板底下。真修在下方 outer 等高下内距：滚动区底边
        // 直接抬到面板顶边，字段物理上进不了面板区。

        LinearLayout root = Ui.column(this);
        int pad = Ui.dp(this, 18);
        // X01 删除钮不被保存栏面板压：滚动区底边已抬到面板顶边
        // （见下方 outer 下内距），滚到底时删除钮距面板顶 36dp
        root.setPadding(pad, Ui.dp(this, 2), pad, Ui.dp(this, 36));
        scroll.addView(root, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // ---- 顶栏 ----
        LinearLayout top = Ui.row(this);
        // 1.9.1：左上角「取消」改成设置页那种返回样式（图标 + 返回）
        LinearLayout cancel = Ui.backButton(this);
        cancel.setOnClickListener(v -> onCancel());
        top.addView(cancel);

        // 保存挪到底部大按钮了，顶部只留「取消」和右边的「识别」。
        // 中间用 flexible 把识别顶到最右 —— 标题由下面的叠层单独居中，
        // 所以这里占掉的宽度不会把标题拉偏。
        top.addView(Ui.flexible(this));

        TextView paste = Ui.text(this, "粘贴识别", Ui.T_BUTTON, Ui.TEXT_ON_BG_DIM);
        paste.setPadding(Ui.dp(this, 12), Ui.dp(this, 10), 0, Ui.dp(this, 10));
        paste.setMinHeight(Ui.dp(this, 48)); paste.setMinWidth(Ui.dp(this, 48));
        paste.setGravity(Gravity.CENTER_VERTICAL);
        Ui.asButton(paste, "粘贴识别");
        Ui.pressable(paste);
        paste.setOnClickListener(v -> showPasteDialog());
        top.addView(paste);

        // 真正的居中实现：外层 FrameLayout，底层是居中标题，
        // 上层是左右按钮那一行。这样标题永远在屏幕正中，不会被
        // 「取消」和「识别/保存」两边宽度差拉偏。
        android.widget.FrameLayout topWrap = new android.widget.FrameLayout(this);

        TextView titleLabel = Ui.labelOnBg(this, isNew ? "新增" : "编辑", Ui.T_PAGE_TITLE);
        android.widget.FrameLayout.LayoutParams tlp =
                new android.widget.FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT);
        tlp.gravity = Gravity.CENTER;
        topWrap.addView(titleLabel, tlp);

        topWrap.addView(top, new android.widget.FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));

        // ---- 1.9.10 分组：常用 / 次要 / 高级（默认折叠）----
        // 只重排视图树：字段控件实例与校验逻辑不动。字段名
        // 小字标签贴输入框上方（Ui.label 已去黑胶囊），都在
        // 浅卡内（compactCard 上下 2+2、圆角 16、描边渐隐）。

        // ===== 常用：名称、账号、关联账号、密码+生成 =====
        root.addView(sectionHeader("常用", "一屏填完"));
        LinearLayout commonCard = Ui.compactCard(this);
        root.addView(commonCard);

        TextView nameLabel = Ui.label(this, "名称");
        commonCard.addView(nameLabel);
        titleInput = Ui.input(this, "APP 名或网站名，比如 阿里云 / 招商银行");
        Ui.bindLabel(nameLabel, titleInput); // 星A4
        commonCard.addView(titleInput);

        TextView userLabel = Ui.label(this, "账号");
        commonCard.addView(userLabel);
        usernameInput = Ui.input(this, "用户名 / 账号");
        Ui.bindLabel(userLabel, usernameInput); // 星A4
        commonCard.addView(usernameInput);

        // 关联账号（2.0.0）：按键弹窗多选第三方登录方式
        // （QQ/微信/支付宝…/手机号/邮箱/其他），确认后各
        // 方式填写框出现在这里（常用组紧跟账号，老大口径
        // 「新建页对应位置出现填写框」）。替代旧版固定四行
        // 勾选框，不留两个同名入口；与高级组「关联的 App
        // （包名，自动填认 App）」是两回事，文案分清。
        commonCard.addView(Ui.label(this, "关联账号（选填，第三方登录）"));
        linkedBtn = Ui.surfaceButton(this, "关联账号：未选，点按选择");
        Ui.pressable(linkedBtn);
        linkedBtn.setOnClickListener(v -> showLinkedPicker());
        commonCard.addView(linkedBtn, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        linkedBox = Ui.column(this);
        commonCard.addView(linkedBox);
        renderLinked();

        TextView pwLabel = Ui.label(this, "密码");
        commonCard.addView(pwLabel);
        LinearLayout pwRow = Ui.row(this);
        passwordInput = Ui.input(this, "密码");
        Ui.bindLabel(pwLabel, passwordInput); // 星A4
        passwordInput.setInputType(InputType.TYPE_CLASS_TEXT
                | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        pwRow.addView(passwordInput, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView eye = Ui.text(this, "阴", Ui.T_BODY, Ui.TEXT);
        eye.setBackground(Ui.roundRectStroke(0x1A000000, Ui.R_INPUT, 0x664A4A58, 1, this));
        eye.setPadding(Ui.dp(this, 14), Ui.dp(this, 10), Ui.dp(this, 14), Ui.dp(this, 10)); eye.setMinHeight(Ui.dp(this,48)); eye.setMinWidth(Ui.dp(this,56)); eye.setGravity(Gravity.CENTER); Ui.asButton(eye, "显示密码");
        Ui.pressable(eye);
        eye.setOnClickListener(v -> {
            passwordVisible = !passwordVisible;
            passwordInput.setInputType(InputType.TYPE_CLASS_TEXT
                | (passwordVisible
                    ? InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
                    : InputType.TYPE_TEXT_VARIATION_PASSWORD));
            eye.setText(passwordVisible ? "阳" : "阴");
            eye.setContentDescription(passwordVisible ? "隐藏密码" : "显示密码");
            passwordInput.setSelection(passwordInput.getText().length());
        });
        pwRow.addView(eye);
        commonCard.addView(pwRow);

        // 强度条（浅卡内深字版色，不再深衬底亮字）
        strengthView = Ui.text(this, "", Ui.T_LABEL, Ui.TEXT_DIM);
        strengthView.setPadding(Ui.dp(this, 2), Ui.dp(this, 2), 0, 0);
        strengthView.setVisibility(View.GONE); // 空时不留空行
        commonCard.addView(strengthView);

        // 密码工具行：生成（主按钮）+ 复制（浅面次按钮）
        LinearLayout pwTools = Ui.row(this);
        TextView genBtn = Ui.primaryButton(this, "生成密码");
        Ui.pressable(genBtn);
        genBtn.setOnClickListener(v -> showGeneratorDialog());
        pwTools.addView(genBtn, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView copyPw = Ui.surfaceButton(this, "复制");
        Ui.pressable(copyPw);
        copyPw.setOnClickListener(v -> {
            String p = passwordInput.getText().toString();
            if (p.isEmpty()) {
                Toast.makeText(this, "密码是空的", Toast.LENGTH_SHORT).show();
                return;
            }
            com.kemi.vault.util.ClipboardUtil.copy(this, "密码", p);
            Motion.copied(copyPw);
            Toast.makeText(this, "已复制", Toast.LENGTH_SHORT).show();
        });
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        clp.leftMargin = Ui.dp(this, 10);
        pwTools.addView(copyPw, clp);
        LinearLayout.LayoutParams pwtLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        pwtLp.topMargin = Ui.dp(this, 6);
        commonCard.addView(pwTools, pwtLp);

        // ===== 次要：网址、分类、备注（选填）=====
        root.addView(sectionHeader("次要", "选填"));
        LinearLayout secondaryCard = Ui.compactCard(this);
        root.addView(secondaryCard);

        secondaryCard.addView(Ui.label(this, "网址"));
        urlBox = Ui.column(this);
        secondaryCard.addView(urlBox);
        renderUrls(urlBox);

        LinearLayout addUrl = Ui.addAction(this, "再添加一个网址", "再添加一个网址");
        addUrl.setOnClickListener(v -> {
            syncUrlInputs(urlBox);
            urls.add("");
            renderUrls(urlBox);
        });
        LinearLayout.LayoutParams auLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        auLp.topMargin = Ui.dp(this, 6);
        secondaryCard.addView(addUrl, auLp);

        // 同一站点的其他账号（网址变化时重画，贴网址下方）
        otherAccountsBox = Ui.column(this);
        secondaryCard.addView(otherAccountsBox);
        refreshOtherAccounts();

        // 分类与备注并排半宽（样图口径；大字体靠权重长高不截断）
        LinearLayout catNotesRow = Ui.row(this);
        catNotesRow.setGravity(Gravity.TOP);
        LinearLayout catCol = Ui.column(this);
        LinearLayout notesCol = Ui.column(this);
        catNotesRow.addView(catCol, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        LinearLayout.LayoutParams ncLp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        ncLp.leftMargin = Ui.dp(this, 8);
        catNotesRow.addView(notesCol, ncLp);
        secondaryCard.addView(catNotesRow);

        // 分类（原「类型」四按钮收进分类，逻辑不变）
        catCol.addView(Ui.label(this, "分类"));
        fieldRow = Ui.row(this);
        fieldRow.setBackground(Ui.slot(Ui.R_INPUT, this));
        fieldRow.setGravity(Gravity.CENTER_VERTICAL);
        int fp = Ui.dp(this, 12);
        fieldRow.setPadding(fp, Ui.dp(this, 8), fp, Ui.dp(this, 8)); fieldRow.setMinimumHeight(Ui.dp(this,48));
        Ui.pressable(fieldRow);

        fieldValueView = Ui.text(this, FieldStore.displayName(this, fieldId), Ui.T_BODY, Ui.TEXT);
        fieldValueView.setSingleLine(true);
        fieldValueView.setEllipsize(android.text.TextUtils.TruncateAt.END);
        fieldRow.addView(fieldValueView, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        fieldRow.addView(new Ui.IconView(this,
                Ui.IconView.CARET_DOWN, Ui.TEXT_DIM, 18f));

        fieldRow.setOnClickListener(v -> showFieldPicker()); Ui.asButton(fieldRow, "选择分类");
        catCol.addView(fieldRow);

        TextView notesLabel = Ui.label(this, "备注");
        notesCol.addView(notesLabel);
        notesInput = Ui.multiline(this, "密保问题答案、其他要记的");
        Ui.bindLabel(notesLabel, notesInput); // 星A4
        notesCol.addView(notesInput);

        // ===== 高级：关联 App（可多选）/ TOTP / 自定义（含过期）=====
        root.addView(sectionHeader("高级", "包名 · TOTP · 过期"));
        LinearLayout advancedCard = Ui.compactCard(this);
        root.addView(advancedCard);

        // 折叠标题行（48dp 触控，点按展开/收起）
        advancedHeader = Ui.row(this);
        advancedHeader.setMinimumHeight(Ui.dp(this, 48));
        advancedHeader.setPadding(Ui.dp(this, 2), 0, Ui.dp(this, 2), 0);
        advancedCaretDown = new Ui.IconView(this,
                Ui.IconView.CARET_DOWN, Ui.TEXT_DIM, 18f);
        advancedCaretUp = new Ui.IconView(this,
                Ui.IconView.CARET_UP, Ui.TEXT_DIM, 18f);
        advancedCaretUp.setVisibility(View.GONE);
        advancedHeader.addView(advancedCaretDown);
        advancedHeader.addView(advancedCaretUp);
        TextView advTitle = Ui.text(this, "高级选项", Ui.T_BODY, Ui.TEXT);
        advTitle.setTypeface(advTitle.getTypeface(),
                android.graphics.Typeface.BOLD);
        advTitle.setPadding(Ui.dp(this, 6), 0, 0, 0);
        advancedHeader.addView(advTitle);
        advancedHeader.addView(Ui.flexible(this));
        advancedStateView = Ui.text(this, "点开展开", Ui.T_LABEL, Ui.TEXT_DIM);
        advancedHeader.addView(advancedStateView);
        Ui.pressable(advancedHeader);
        advancedHeader.setOnClickListener(
                v -> setAdvancedExpanded(!advancedExpanded, true));
        advancedCard.addView(advancedHeader);

        // 折叠体：visibility 切换，控件不销毁、值不丢
        advancedBody = Ui.column(this);
        advancedBody.setVisibility(View.GONE);
        advancedCard.addView(advancedBody);
        advancedBody.addView(Ui.divider(this));

        // 关联的 App（可多选：QQ、微信等各一条包名，任一命中）
        advancedBody.addView(Ui.label(this, "关联的 App（可多选，选填）"));
        TextView pkgHint = Ui.text(this,
            "可关联多个 App（如 QQ、微信各一条包名），打开任一 App 都能认出这条自动填。待确认存入的自动带。这是自动填认 App 用的包名，和常用组的「关联账号」（第三方登录账号）不是一回事。",
            Ui.T_LABEL, Ui.TEXT_DIM);
        pkgHint.setLineSpacing(0, 1.15f);
        pkgHint.setPadding(Ui.dp(this, 2), 0, 0, Ui.dp(this, 2));
        advancedBody.addView(pkgHint);
        packageCountView = Ui.text(this, "", Ui.T_LABEL, Ui.TEXT_DIM);
        packageCountView.setPadding(Ui.dp(this, 2), 0, 0, Ui.dp(this, 2));
        advancedBody.addView(packageCountView);
        packageBox = Ui.column(this);
        advancedBody.addView(packageBox);
        renderPackages();
        LinearLayout pkgAddRow = Ui.row(this);
        packageInput = Ui.input(this, "包名，比如 com.example.app");
        packageInput.setSingleLine(true);
        packageInput.setInputType(InputType.TYPE_CLASS_TEXT
                | InputType.TYPE_TEXT_VARIATION_URI);
        packageInput.setContentDescription("要关联的 App 包名");
        pkgAddRow.addView(packageInput, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView pkgAdd = Ui.text(this, "添加", Ui.T_BODY_S, Ui.TEXT);
        pkgAdd.setGravity(Gravity.CENTER);
        pkgAdd.setBackground(Ui.roundRectStroke(0x1A000000, Ui.R_INPUT, 0x664A4A58, 1, this));
        pkgAdd.setPadding(Ui.dp(this, 14), Ui.dp(this, 10), Ui.dp(this, 14), Ui.dp(this, 10));
        pkgAdd.setMinHeight(Ui.dp(this, 48));
        pkgAdd.setMinWidth(Ui.dp(this, 48));
        Ui.asButton(pkgAdd, "添加这个包名");
        Ui.pressable(pkgAdd);
        pkgAdd.setOnClickListener(v -> addPackageFromInput());
        LinearLayout.LayoutParams paLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        paLp.leftMargin = Ui.dp(this, 8);
        pkgAddRow.addView(pkgAdd, paLp);
        LinearLayout.LayoutParams parLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        parLp.topMargin = Ui.dp(this, 4);
        advancedBody.addView(pkgAddRow, parLp);

        // 多选入口一眼可见：点它先把框里已填的入列，再聚焦接着填下一个
        LinearLayout addPkg = Ui.addAction(this,
                "再关联一个 App", "再关联一个 App");
        addPkg.setOnClickListener(v -> {
            if (!addPackageFromInput()) return;
            packageInput.requestFocus();
            scrollToView(packageInput);
            android.view.inputmethod.InputMethodManager imm =
                    (android.view.inputmethod.InputMethodManager)
                    getSystemService(INPUT_METHOD_SERVICE);
            if (imm != null) imm.showSoftInput(packageInput,
                    android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT);
        });
        LinearLayout.LayoutParams apLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        apLp.topMargin = Ui.dp(this, 6);
        advancedBody.addView(addPkg, apLp);

        // TOTP
        TextView totpLabel = Ui.label(this, "动态验证码密钥（选填）");
        advancedBody.addView(totpLabel);
        LinearLayout totpRow = Ui.row(this);
        totpInput = Ui.input(this, "Base32 密钥，比如 JBSWY3DPEHPK3PXP");
        Ui.bindLabel(totpLabel, totpInput); // 星A4
        totpInput.setInputType(InputType.TYPE_CLASS_TEXT
                | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        totpRow.addView(totpInput, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView totpEye = Ui.text(this, "阴", Ui.T_BODY, Ui.TEXT);
        totpEye.setBackground(Ui.roundRectStroke(0x1A000000, Ui.R_INPUT, 0x664A4A58, 1, this));
        totpEye.setPadding(Ui.dp(this, 14), Ui.dp(this, 10), Ui.dp(this, 14), Ui.dp(this, 10));
        totpEye.setMinHeight(Ui.dp(this, 48));
        totpEye.setMinWidth(Ui.dp(this, 56));
        totpEye.setGravity(Gravity.CENTER);
        Ui.asButton(totpEye, "显示动态验证码密钥");
        Ui.pressable(totpEye);
        final boolean[] totpVisible = {false};
        totpEye.setOnClickListener(v -> {
            totpVisible[0] = !totpVisible[0];
            totpInput.setInputType(InputType.TYPE_CLASS_TEXT
                | (totpVisible[0]
                    ? InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
                    : InputType.TYPE_TEXT_VARIATION_PASSWORD));
            totpEye.setText(totpVisible[0] ? "阳" : "阴");
            totpEye.setContentDescription(totpVisible[0]
                    ? "隐藏动态验证码密钥" : "显示动态验证码密钥");
            totpInput.setSelection(totpInput.getText().length());
        });
        totpRow.addView(totpEye);
        advancedBody.addView(totpRow);

        TextView totpHint = Ui.text(this,
            "两步验证的密钥填这里，可整条粘 otpauth:// 自动拆。",
            Ui.T_LABEL, Ui.TEXT_DIM);
        totpHint.setPadding(Ui.dp(this, 2), Ui.dp(this, 2), 0, 0);
        totpHint.setLineSpacing(0, 1.15f);
        advancedBody.addView(totpHint);

        totpParamsView = Ui.text(this, "", Ui.T_LABEL, Ui.LINK);
        totpParamsView.setPadding(Ui.dp(this, 2), Ui.dp(this, 2), 0, 0);
        totpParamsView.setVisibility(View.GONE);
        advancedBody.addView(totpParamsView);

        // 自定义字段（含「过期」提醒项，归高级组）
        advancedBody.addView(Ui.label(this, "自定义字段"));
        TextView expiryHint = Ui.text(this,
                "字段名带「过期」+日期（如 2027-01-31），临期标红。",
                Ui.T_LABEL, Ui.TEXT_DIM);
        expiryHint.setLineSpacing(0, 1.15f);
        expiryHint.setPadding(Ui.dp(this, 2), 0, 0, Ui.dp(this, 2));
        advancedBody.addView(expiryHint);
        customContainer = Ui.column(this);
        advancedBody.addView(customContainer);
        renderCustoms();

        LinearLayout addCustom = Ui.addAction(this, "再加一个字段", "再加一个字段");
        addCustom.setOnClickListener(v -> {
            syncCustomInputs();
            customs.add(new String[]{"", ""});
            renderCustoms();
        });
        LinearLayout.LayoutParams acLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        acLp.topMargin = Ui.dp(this, 6);
        advancedBody.addView(addCustom, acLp);

        root.addView(Ui.spacer(this, 8)); // 1.9.8 原 24

        // 删除按钮（只有编辑已有条目才显示）
        if (!isNew) {
            TextView del = Ui.dangerButton(this, "移入回收站");
            Ui.pressable(del);
            del.setOnClickListener(v -> confirmDelete());
            root.addView(del, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        }

        // ---- 底部保存大按钮 ----
        // 填完一路滑到底顺手就能点，不用再滑回顶上去。
        // 跟首页「新增一条」同一个样式，视觉统一。
        LinearLayout bottomBar = Ui.row(this);
        bottomBar.setPadding(Ui.dp(this, 18), Ui.dp(this, 6), Ui.dp(this, 18), Ui.dp(this, 10)); // 1.9.8 面板 76→64
        saveBtn = Ui.primaryButton(this, "保存");
        Ui.pressable(saveBtn);
        saveBtn.setOnClickListener(v -> onSave());
        bottomBar.addView(saveBtn, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // 叠层：顶栏固定在最上，内容在中间滚，大按钮压在底部
        topWrap.setPadding(pad, Ui.dp(this, 6), pad, Ui.dp(this, 2));
        outer = Ui.pinnedTop(this, topWrap, scroll);
        // 1.9.9 R1 真修：outer 下内距 = 保存面板叠层占高
        // （面板高 6+保存钮+10，下距 10；正常字号保存钮 48，
        // 合计 74dp）。必须在 applySystemBarInsets(outer) 之前设：
        // 那边把当前内距记为基数、再叠 max(导航栏, IME)，bottomBar
        // 同样叠同一 inset，故键盘弹起/收起时滚动区底边恒与面板
        // 顶边齐平——NEXT 链、点选、光标移动等一切自动滚入都
        // 不可能把聚焦字段送进面板区，保存钮照旧在键盘上方。
        // 保存钮高按实测取（大字体时按钮长高、面板同步长高，
        // 写死 74 会差出长高那截）；实测异常时 74dp 兜底。
        saveBtn.measure(
                View.MeasureSpec.makeMeasureSpec(
                        getResources().getDisplayMetrics().widthPixels,
                        View.MeasureSpec.AT_MOST),
                View.MeasureSpec.makeMeasureSpec(
                        0, View.MeasureSpec.UNSPECIFIED));
        int saveOverlay = Math.max(Ui.dp(this, 74),
                saveBtn.getMeasuredHeight() + Ui.dp(this, 26));
        outer.setPadding(0, 0, 0, saveOverlay);
        outer.setBackground(com.kemi.vault.ui.Wallpaper.create(this,
                com.kemi.vault.ui.Wallpaper.current(this)));

        android.widget.FrameLayout frame = new android.widget.FrameLayout(this);
        frame.addView(outer, new android.widget.FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        android.widget.FrameLayout bottomPanel =
                Ui.glassPanel(this, bottomBar, true, true);
        android.widget.FrameLayout.LayoutParams barLp = new android.widget.FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        barLp.gravity = Gravity.BOTTOM;
        barLp.setMargins(Ui.dp(this, 12), 0, Ui.dp(this, 12), Ui.dp(this, 10));
        frame.addView(bottomPanel, barLp);

        setContentView(frame);

        // ---- 避开系统栏 ----
        // 跟首页同一套：内容是滚动的、底栏是压在下面的两层结构，
        // 不能整体加内边距。
        //   root 管顶部（躲开状态栏）
        //   bottomBar 管底部（躲开导航栏）
        // 不这么做的话，大按钮会被导航栏压掉半截，点不到。
        Ui.applySystemBarInsets(outer);
        Ui.applySystemBarInsets(bottomBar);
        // scroll 不要再加一次 —— root 里已经让开状态栏了，
        // 再给 scroll 加会顶出双倍空白，这就是顶部空一块的原因
        Ui.useLightSystemBarIcons(this);

        // 1.9.10 NEXT 链（refreshNextChain 按分组/折叠/勾选
        // 动态排，见该方法注释）；TOTP 完成只收键盘不保存
        refreshNextChain();
        // 只处理 DONE（无自定义字段时 TOTP 是链尾）；展开且有
        // 自定义时 TOTP 是 NEXT，监听不许吞 NEXT（REVIEW-110 B1）
        totpInput.setOnEditorActionListener((v, a, ev) -> {
            if (a != android.view.inputmethod.EditorInfo.IME_ACTION_DONE) {
                return false;
            }
            android.view.inputmethod.InputMethodManager imm =
                    (android.view.inputmethod.InputMethodManager)
                    getSystemService(INPUT_METHOD_SERVICE);
            if (imm != null) imm.hideSoftInputFromWindow(v.getWindowToken(), 0);
            return true;
        });
        // F12 TOTP 实时预览
        totpInput.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) { updateTotpPreview(); }
            @Override public void afterTextChanged(android.text.Editable s) {}
        });

        // 密码强度实时更新
        passwordInput.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) {
                passwordInput.setTag(null); // 星I2 内容变了，「再点确认」失效
                updateStrength(s.toString());
            }
            @Override public void afterTextChanged(android.text.Editable s) {}
        });
    }


    /** 分区名行（照设置页口径：裸白字+投影、圆点 10、贴卡 1dp） */
    private LinearLayout sectionHeader(String title, String hint) {
        LinearLayout row = Ui.row(this);
        View dot = Ui.dot(this, Ui.accent(this), (int) Ui.COMPACT_DOT);
        LinearLayout.LayoutParams dlp =
                (LinearLayout.LayoutParams) dot.getLayoutParams();
        dlp.setMarginEnd(Ui.dp(this, 6));
        row.addView(dot);
        TextView t = Ui.labelOnBg(this, title, Ui.T_BODY_S);
        row.addView(t);
        row.addView(Ui.flexible(this));
        TextView h = Ui.text(this, hint, Ui.T_LABEL, Ui.TEXT_ON_BG_DIM);
        h.setShadowLayer(Ui.dp(this, 1.5f), 0, Ui.dp(this, 1), 0x66000000);
        row.addView(h);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = Ui.dp(this, 6);
        lp.bottomMargin = Ui.dp(this, Ui.COMPACT_SECTION_GAP);
        row.setLayoutParams(lp);
        return row;
    }

    /** 高级组任一字段有值（包名列表/输入框、TOTP 密钥或非默认
     *  参数、自定义字段任一键值含「过期」项） */
    private boolean advancedHasValue() {
        if (!packages.isEmpty()) return true;
        if (packageInput != null
                && !packageInput.getText().toString().trim().isEmpty()) return true;
        if (totpInput != null
                && !totpInput.getText().toString().trim().isEmpty()) return true;
        if (!"SHA1".equals(totpAlgo) || totpDigits != 6 || totpPeriod != 30) return true;
        for (String[] kv : customs) {
            if (kv == null) continue;
            if (kv.length > 0 && kv[0] != null && !kv[0].trim().isEmpty()) return true;
            if (kv.length > 1 && kv[1] != null && !kv[1].trim().isEmpty()) return true;
        }
        return false;
    }

    /**
     * 高级组展开/收起。折叠用 visibility，控件不销毁、值不丢；
     * 展开态不进脏检查 snapshot。动画：FULL 高度+淡入，
     * FADE_ONLY 只淡入，减动效（OFF）直接切。
     */
    private void setAdvancedExpanded(boolean expanded, boolean animate) {
        if (advancedBody == null) { advancedExpanded = expanded; return; }
        // REVIEW-110 B2：同态早退。已展开时校验失败再调展开
        // 不重播高度动画（不打回 0 再展开），调用方只滚动；
        // 动画进行中同态调用也不打断。visibility 与目标态
        // 不一致时（异常落位）不早退，走下面正常落位。
        if (expanded == advancedExpanded
                && (advancedAnimator != null
                    || advancedBody.getVisibility()
                            == (expanded ? View.VISIBLE : View.GONE))) {
            return;
        }
        advancedExpanded = expanded;
        if (advancedStateView != null) {
            advancedStateView.setText(expanded ? "点按收起" : "点开展开");
        }
        if (advancedCaretDown != null) {
            advancedCaretDown.setVisibility(expanded ? View.GONE : View.VISIBLE);
        }
        if (advancedCaretUp != null) {
            advancedCaretUp.setVisibility(expanded ? View.VISIBLE : View.GONE);
        }
        if (advancedHeader != null) {
            Ui.asButton(advancedHeader, expanded
                    ? "高级选项，已展开，点按收起"
                    : "高级选项，已折叠，点按展开");
        }
        if (advancedAnimator != null) {
            advancedAnimator.cancel();
            advancedAnimator = null;
        }
        // 收起时焦点若在高级组内，挪回标题行，不把焦点留在不可见控件
        if (!expanded && advancedBody.findFocus() != null
                && advancedHeader != null) {
            advancedHeader.requestFocus();
        }
        int mode = Motion.mode(this);
        if (!animate || mode == Motion.OFF) {
            advancedBody.animate().cancel();
            advancedBody.setAlpha(1f);
            ViewGroup.LayoutParams lp = advancedBody.getLayoutParams();
            lp.height = ViewGroup.LayoutParams.WRAP_CONTENT;
            advancedBody.setLayoutParams(lp);
            advancedBody.setVisibility(expanded ? View.VISIBLE : View.GONE);
            refreshNextChain();
            return;
        }
        if (mode == Motion.FADE_ONLY) {
            if (expanded) {
                advancedBody.setVisibility(View.VISIBLE);
                Motion.fadeIn(advancedBody, Motion.CHIP_MS);
            } else {
                Motion.fadeOutGone(advancedBody, Motion.CHIP_MS);
            }
            refreshNextChain();
            return;
        }
        // FULL：高度 + 淡入/淡出
        final ViewGroup.LayoutParams lp = advancedBody.getLayoutParams();
        if (expanded) {
            advancedBody.setVisibility(View.VISIBLE);
            int width = advancedBody.getWidth();
            if (width <= 0 && advancedBody.getParent() instanceof View) {
                View parent = (View) advancedBody.getParent();
                width = parent.getWidth() - parent.getPaddingLeft()
                        - parent.getPaddingRight();
            }
            advancedBody.measure(
                    View.MeasureSpec.makeMeasureSpec(
                            Math.max(width, 0), View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(
                            0, View.MeasureSpec.UNSPECIFIED));
            final int target = advancedBody.getMeasuredHeight();
            lp.height = 0;
            advancedBody.setLayoutParams(lp);
            advancedBody.setAlpha(0f);
            advancedAnimator = android.animation.ValueAnimator.ofInt(0, target);
            advancedAnimator.setDuration(Motion.LIST_ITEM_MS);
            advancedAnimator.addUpdateListener(a -> {
                lp.height = (Integer) a.getAnimatedValue();
                advancedBody.setLayoutParams(lp);
                advancedBody.setAlpha(a.getAnimatedFraction());
            });
            advancedAnimator.addListener(new android.animation.AnimatorListenerAdapter() {
                @Override public void onAnimationEnd(android.animation.Animator a) {
                    lp.height = ViewGroup.LayoutParams.WRAP_CONTENT;
                    advancedBody.setLayoutParams(lp);
                    advancedBody.setAlpha(1f);
                    advancedAnimator = null;
                }
                @Override public void onAnimationCancel(android.animation.Animator a) {
                    lp.height = ViewGroup.LayoutParams.WRAP_CONTENT;
                    advancedBody.setLayoutParams(lp);
                    advancedBody.setAlpha(1f);
                    advancedAnimator = null;
                }
            });
            advancedAnimator.start();
        } else {
            final int startH = advancedBody.getHeight();
            if (startH <= 0) {
                advancedBody.setVisibility(View.GONE);
                refreshNextChain();
                return;
            }
            advancedAnimator = android.animation.ValueAnimator.ofInt(startH, 0);
            advancedAnimator.setDuration(Motion.LIST_ITEM_MS);
            advancedAnimator.addUpdateListener(a -> {
                lp.height = (Integer) a.getAnimatedValue();
                advancedBody.setLayoutParams(lp);
                advancedBody.setAlpha(1f - a.getAnimatedFraction());
            });
            advancedAnimator.addListener(new android.animation.AnimatorListenerAdapter() {
                @Override public void onAnimationEnd(android.animation.Animator a) {
                    advancedBody.setVisibility(View.GONE);
                    lp.height = ViewGroup.LayoutParams.WRAP_CONTENT;
                    advancedBody.setLayoutParams(lp);
                    advancedBody.setAlpha(1f);
                    advancedAnimator = null;
                }
                @Override public void onAnimationCancel(android.animation.Animator a) {
                    // 取消（切后台 cancelAll 等）：按当前展开态落位
                    advancedBody.setVisibility(
                            advancedExpanded ? View.VISIBLE : View.GONE);
                    lp.height = ViewGroup.LayoutParams.WRAP_CONTENT;
                    advancedBody.setLayoutParams(lp);
                    advancedBody.setAlpha(1f);
                    advancedAnimator = null;
                }
            });
            advancedAnimator.start();
        }
        refreshNextChain();
    }

    /** 校验/粘贴填入高级字段时：展开并滚到该控件 */
    private void expandAdvancedAndScroll(final View target) {
        boolean was = advancedExpanded;
        setAdvancedExpanded(true, true);
        if (target == null) return;
        if (was || Motion.mode(this) == Motion.OFF) {
            scrollToView(target);
        } else {
            // 等高度动画落位再滚，位置才准
            target.postDelayed(() -> scrollToView(target),
                    Motion.LIST_ITEM_MS + 40);
        }
    }

    /**
     * 键盘 NEXT 链（1.9.10 分组版）：
     * 名称→账号→关联账号(已选方式填写框，按清单顺序)→密码
     * →网址(多条逐个)→分类→备注→高级展开时 包名→TOTP
     * →自定义字段(键→值逐对，含过期项)→完成(收键盘)；
     * 高级折叠时备注直达保存钮，焦点不进不可见控件。
     * 备注多行：回车保留换行不劫持，只设 nextFocusForward
     * 供键盘/读屏导航。分类是按钮行，网址 NEXT 落到它。
     */
    private void refreshNextChain() {
        if (titleInput == null || saveBtn == null || fieldRow == null) return;
        List<View> chain = new ArrayList<>();
        chain.add(titleInput);
        chain.add(usernameInput);
        for (String k : linkedSelected) {
            EditText in = linkedInputs.get(k);
            if (in != null) chain.add(in);
        }
        chain.add(passwordInput);
        chain.addAll(urlInputs);
        chain.add(fieldRow);
        chain.add(notesInput);
        if (advancedExpanded) {
            chain.add(packageInput);
            chain.add(totpInput);
            chain.addAll(customInputs);
        }
        if (saveBtn.getId() == View.NO_ID) saveBtn.setId(View.generateViewId());
        for (int i = 0; i < chain.size(); i++) {
            View v = chain.get(i);
            if (v == null) continue;
            if (v.getId() == View.NO_ID) v.setId(View.generateViewId());
            View next = i + 1 < chain.size() ? chain.get(i + 1) : null;
            v.setNextFocusForwardId(next != null ? next.getId() : saveBtn.getId());
            if (v instanceof EditText) {
                v.setSaveEnabled(false); // 星N10：明文不进 Bundle
                EditText et = (EditText) v;
                if (et == notesInput) {
                    // 多行回车换行，不设 IME NEXT
                    et.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_NONE);
                    et.setOnEditorActionListener(null);
                } else if (next != null) {
                    et.setImeOptions(
                            android.view.inputmethod.EditorInfo.IME_ACTION_NEXT);
                    // REVIEW-110 B1：曾是链尾装过收键盘监听的框
                    // （TOTP/自定义末项）改 NEXT 时清掉，不吞 NEXT
                    et.setOnEditorActionListener(null);
                } else {
                    et.setImeOptions(
                            android.view.inputmethod.EditorInfo.IME_ACTION_DONE);
                    et.setOnEditorActionListener((vv, a, ev) -> {
                        android.view.inputmethod.InputMethodManager imm =
                                (android.view.inputmethod.InputMethodManager)
                                getSystemService(INPUT_METHOD_SERVICE);
                        if (imm != null) imm.hideSoftInputFromWindow(
                                vv.getWindowToken(), 0);
                        return true;
                    });
                }
            }
        }
        // 折叠时高级控件的去向也指保存，双保险不送进不可见区
        if (!advancedExpanded) {
            View[] adv = {packageInput, totpInput};
            for (View v : adv) {
                if (v != null) v.setNextFocusForwardId(saveBtn.getId());
            }
            for (EditText et : customInputs) {
                et.setNextFocusForwardId(saveBtn.getId());
            }
        }
    }

    /** 分类 id -> 本机编号（库内定义优先，老 SP 兜底） */
    private int categoryNumber(String catId) {
        Vault v = App.get().getVault();
        if (v != null && v.isUnlocked()) {
            Ui.ensureCategoriesInVault(this, v);
            com.kemi.vault.data.Category c = v.categoryById(catId);
            if (c != null) return c.number;
        }
        return FieldStore.typeOfId(this, catId);
    }

    private String categoryDisplayName(String catId) {
        Vault v = App.get().getVault();
        if (v != null && v.isUnlocked()) {
            Ui.ensureCategoriesInVault(this, v);
            com.kemi.vault.data.Category c = v.categoryById(catId);
            if (c != null && c.name != null && !c.name.isEmpty()) return c.name;
        }
        return FieldStore.displayName(this, catId);
    }

    /** 分类变了就刷新那一行显示 */
    private void refreshFieldRow() {
        if (fieldValueView != null) {
            fieldValueView.setText(categoryDisplayName(fieldId));
        }
        type = categoryNumber(fieldId);
    }

    /**
     * 分类选择弹框（v3：列库内分类，最后一行「＋ 新建分类」当场加，
     * 新建走 Vault.addCategory + syncFromVault + 落盘，随备份走）。
     */
    private void showFieldPicker() {
        Vault v = App.get().getVault();
        if (v == null || !v.isUnlocked()) {
            toast("库已锁定，先解锁");
            return;
        }
        Ui.ensureCategoriesInVault(this, v);
        final java.util.List<com.kemi.vault.data.Category> cats =
                new java.util.ArrayList<>();
        for (com.kemi.vault.data.Category c : v.categories()) {
            if (com.kemi.vault.data.Category.ID_NOTE.equals(c.id)) continue;
            cats.add(c);
        }
        String[] names = new String[cats.size() + 1];
        for (int i = 0; i < cats.size(); i++) {
            String n = cats.get(i).name;
            if (cats.get(i).id.equals(fieldId)) n = "✓ " + n + "（当前）";
            names[i] = n;
        }
        names[cats.size()] = "＋ 新建分类";

        Ui.showSecure(new AlertDialog.Builder(this, Ui.dialogTheme(this))
            .setTitle("选分类")
            .setItems(names, (d, which) -> {
                if (which == cats.size()) {
                    showNewFieldDialog();
                } else {
                    fieldId = cats.get(which).id;
                    refreshFieldRow();
                }
            })
            .setNegativeButton("取消", null)
            .create());
    }

    /** 当场新建一个分类（进加密库，随备份走） */
    private void showNewFieldDialog() {
        final EditText in = new EditText(this);
        in.setSaveEnabled(false); // 星N10 加固：直建框也不进 Bundle
        Ui.disableAutofill(in);
        in.setHint("比如 API / 工作 / 私人 / 游戏");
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
        TextView tip = Ui.text(this, "随加密备份走，设置里可改名/删除。",
                Ui.T_LABEL, Ui.TEXT_DIM);
        tip.setPadding(0, 0, 0, Ui.dp(this, 6));
        box.addView(tip);
        box.addView(in);

        in.requestFocus();
        android.app.AlertDialog nfDlg = Ui.showSecure(new AlertDialog.Builder(this, Ui.dialogTheme(this))
            .setTitle("新建分类")
            .setView(Ui.dialogScroll(this, box))
            .setNegativeButton("取消", null)
            .setPositiveButton("建好", null)
            .create());
        Ui.keepOpen(nfDlg, () -> {
                String name = in.getText().toString().trim();
                if (name.isEmpty()) {
                    in.setError("分类名不能空"); in.requestFocus();
                    return false;
                }
                Vault v = App.get().getVault();
                if (v == null || !v.isUnlocked()) {
                    toast("库已锁定，先解锁");
                    return false;
                }
                Ui.ensureCategoriesInVault(this, v);
                if (v.categoryByName(name) != null) {
                    in.setError("这个名字已经有了"); in.requestFocus();
                    return false;
                }
                com.kemi.vault.data.Category created = v.addCategory(name);
                if (created == null) {
                    in.setError("分类名不能空"); in.requestFocus();
                    return false;
                }
                // 写回本机缓存并落盘：分类已进库，取消编辑也不会丢
                FieldStore.syncFromVault(this, v);
                com.kemi.vault.data.VaultSaver.saveAsync(this, v,
                    new com.kemi.vault.data.VaultSaver.Done() {
                        @Override public void onSaved() { }
                        @Override public void onError(String msg) {
                            toast("分类建了但没存上：" + msg);
                        }
                    });
                fieldId = created.id;
                refreshFieldRow();
                return true;
        });
    }

    /** 包名列表渲染：每行包名 + 删除 */
    private void renderPackages() {
        if (packageBox == null) return;
        packageBox.removeAllViews();
        if (packageCountView != null) {
            packageCountView.setText(packages.isEmpty()
                    ? "还没关联 App"
                    : "已关联 " + packages.size() + " 个 App，任一打开都能认出这条");
            packageCountView.setVisibility(View.VISIBLE);
        }
        if (packages.isEmpty()) {
            return;
        }
        for (final String pkg : packages) {
            LinearLayout row = Ui.row(this);
            row.setBackground(Ui.slot(Ui.R_INPUT, this));
            row.setPadding(Ui.dp(this, 12), Ui.dp(this, 6),
                    Ui.dp(this, 6), Ui.dp(this, 6));
            row.setMinimumHeight(Ui.dp(this, 48));
            TextView pv = Ui.text(this, pkg, Ui.T_BODY_S, Ui.TEXT);
            pv.setTypeface(android.graphics.Typeface.MONOSPACE);
            pv.setSingleLine(true);
            pv.setEllipsize(android.text.TextUtils.TruncateAt.END);
            row.addView(pv, new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            TextView rm = Ui.text(this, "删除", Ui.T_BODY_S, Ui.DANGER);
            rm.setPadding(Ui.dp(this, 12), Ui.dp(this, 10),
                    Ui.dp(this, 12), Ui.dp(this, 10));
            rm.setMinHeight(Ui.dp(this, 48));
            rm.setMinWidth(Ui.dp(this, 48));
            rm.setGravity(Gravity.CENTER);
            Ui.asButton(rm, "取消关联 " + pkg);
            Ui.pressable(rm);
            rm.setOnClickListener(v -> {
                packages.remove(pkg);
                renderPackages();
            });
            row.addView(rm);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.topMargin = Ui.dp(this, 4);
            packageBox.addView(row, lp);
        }
    }

    /**
     * 把输入框里的包名加进列表（可一次粘多个，分号/逗号/空格分隔）。
     * 非法当场提示且不丢输入；全合法才加。返回是否处理成功
     * （输入为空也算成功，保存时用）。
     */
    private boolean addPackageFromInput() {
        if (packageInput == null) return true;
        String raw = packageInput.getText().toString().trim();
        if (raw.isEmpty()) return true;
        java.util.List<String> tokens = new java.util.ArrayList<>();
        for (String t : raw.split("[;,\\s]+")) {
            String x = t.trim();
            // 同次粘贴内部去重（P4：旧版只查已有列表，
            // 粘两个相同包名界面出现两行）
            if (!x.isEmpty() && !tokens.contains(x)) tokens.add(x);
        }
        for (String t : tokens) {
            if (!Entry.isValidPackageName(t)) {
                packageInput.setError("「" + t + "」不像包名：至少两段、"
                        + "每段字母开头，比如 com.example.app");
                expandAdvancedAndScroll(packageInput);
                packageInput.requestFocus();
                return false;
            }
            if (packages.contains(t)) {
                packageInput.setError("「" + t + "」已经关联过了");
                expandAdvancedAndScroll(packageInput);
                packageInput.requestFocus();
                return false;
            }
        }
        packages.addAll(tokens);
        packageInput.setText("");
        packageInput.setError(null);
        renderPackages();
        return true;
    }

    private void renderUrls(LinearLayout box) {
        box.removeAllViews();
        urlInputs.clear();
        for (int i = 0; i < urls.size(); i++) {
            final int idx = i;

            // 每条网址一个竖列：输入行 + 可能出现的建议条
            LinearLayout one = Ui.column(this);

            LinearLayout row = Ui.row(this);
            final EditText in = Ui.input(this, "https://");
            urlInputs.add(in);
            in.setContentDescription("网址 " + (i + 1));
            in.setText(urls.get(i));
            in.setInputType(InputType.TYPE_CLASS_TEXT
                | InputType.TYPE_TEXT_VARIATION_URI);
            row.addView(in, new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            if (urls.size() > 1) {
                View rm = Ui.iconButton(this, Ui.IconView.CLOSE,
                        Ui.TEXT_DIM, "删除这条网址", null);
                rm.setOnClickListener(v -> {
                    syncUrlInputs(box);
                    String val = idx < urls.size() ? urls.get(idx) : "";
                    if (val == null || val.trim().isEmpty()) {
                        if (idx < urls.size()) urls.remove(idx);
                        renderUrls(box);
                    } else {
                        Ui.showSecure(new AlertDialog.Builder(this, Ui.dialogTheme(this))
                            .setTitle("删掉这个网址？").setMessage(val)
                            .setNegativeButton("取消", null)
                            .setPositiveButton("删除", (d, w) -> {
                                if (idx < urls.size()) urls.remove(idx);
                                renderUrls(box);
                            }).create());
                    }
                });
                row.addView(rm);
            }
            one.addView(row);

            // ---- 自动补全建议条 ----
            // 记不住域名是常事，边输边给建议。点一下直接填进去。
            final LinearLayout suggestBar = Ui.row(this);
            suggestBar.setVisibility(View.GONE);
            LinearLayout.LayoutParams sbLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT);
            sbLp.topMargin = Ui.dp(this, 4);
            one.addView(suggestBar, sbLp);

            // 基线修复：View 没有 removeCallbacksAndMessages（那是 Handler 的），
            // 用 holder 记住待跑的 Runnable 再 removeCallbacks 防抖
            final Runnable[] suggestPending = new Runnable[1];
            in.addTextChangedListener(new android.text.TextWatcher() {
                @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
                @Override public void onTextChanged(CharSequence s, int a, int b, int c) {
                    if (idx < urls.size()) urls.set(idx, s.toString());
                }
                @Override public void afterTextChanged(android.text.Editable s) {
                    if (suggestPending[0] != null) {
                        suggestBar.removeCallbacks(suggestPending[0]);
                    }
                    String typed = s == null ? "" : s.toString();
                    suggestPending[0] = () -> refreshSuggestions(suggestBar, in, typed, idx);
                    suggestBar.postDelayed(suggestPending[0], 150);
                    // 同站账号也顺手刷一下，但延后执行：
                    // 每敲一个字就重建一片卡片会很卡，等停手 400ms 再算
                    if (otherAccountsBox != null) {
                        otherAccountsBox.removeCallbacks(otherRefresh);
                        otherAccountsBox.postDelayed(otherRefresh, 400);
                    }
                }
            });

            // 打开编辑页时，已有内容也按一次建议逻辑
            // （只有空的时候才给，避免一进页面就糊一片）
            refreshSuggestions(suggestBar, in, urls.get(i), idx);

            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            if (i > 0) lp.topMargin = Ui.dp(this, 4);
            box.addView(one, lp);
        }
        refreshNextChain();
    }

    /**
     * 把「同一个网站的其他账号」找出来显示。
     *
     * 思路：拿当前这条记录的网址算出主域名，
     * 然后在库里找所有域名相同的其他记录，列出来。
     * 不合并数据、不改格式 —— 每条账号还是独立的记录，
     * 只是在这里被看见、被方便地跳过去。
     */
    /**
     * 「从文字识别」：粘一段东西进来，自动拆成各字段。
     *
     * 这个是给"不想一个个敲"准备的。别人发来一句「淘宝账号 xxx 密码 yyy」、
     * 或者从某个网站复制的注册信息，整段贴进来就能拆开。
     *
     * 拆完先给用户看一眼确认，不直接覆盖 —— 认错了还能改，
     * 总比默默填错强。
     */
    private void showPasteDialog() {
        showPasteDialog(null);
    }

    private void showPasteDialog(String prefill) {
        LinearLayout box = Ui.column(this);
        int pad = Ui.dp(this, 18);
        box.setPadding(pad, Ui.dp(this, 8), pad, Ui.dp(this, 8));

        TextView tip = Ui.text(this,
                "整段粘进来自动认，如：淘宝账号 xingxi 密码 abc123",
                Ui.T_LABEL, Ui.TEXT_DIM);
        tip.setPadding(0, 0, 0, Ui.dp(this, 6));
        box.addView(tip);

        final EditText pasteInput = new EditText(this);
        pasteInput.setSaveEnabled(false); // 星N10 加固：直建框也不进 Bundle
        Ui.disableAutofill(pasteInput);
        pasteInput.setHint("在这里粘贴");
        pasteInput.setHintTextColor(Ui.HINT);
        pasteInput.setTextColor(Ui.TEXT);
        pasteInput.setTextSize(Ui.T_BODY);
        pasteInput.setBackground(Ui.slot(Ui.R_INPUT, this));
        pasteInput.setPadding(Ui.dp(this, 12), Ui.dp(this, 10),
                Ui.dp(this, 12), Ui.dp(this, 10));
        pasteInput.setMinLines(4);
        if (prefill != null) pasteInput.setText(prefill);
        pasteInput.setGravity(Gravity.TOP | Gravity.START);
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(this, 112)); // 1.9.8 原 140
        box.addView(pasteInput, ilp);

        android.app.AlertDialog pasteDlg = Ui.showSecure(new AlertDialog.Builder(this, Ui.dialogTheme(this))
            .setTitle("从文字识别")
            .setView(Ui.dialogScroll(this, box))
            .setNegativeButton("取消", null)
            .setNeutralButton("从剪贴板取", null)
            .setPositiveButton("识别", null)
            .create());
        pasteDlg.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(v -> {
                android.content.ClipboardManager cm =
                        (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
                if (cm != null && cm.hasPrimaryClip()
                        && cm.getPrimaryClip().getItemCount() > 0) {
                    CharSequence t = cm.getPrimaryClip().getItemAt(0).coerceToText(this);
                    if (t != null && t.length() > 0) {
                        pasteInput.setText(t);
                        // 取完直接认，不用再点一次
                        confirmParsed(t.toString(), pasteDlg);
                        return;
                    }
                }
                pasteInput.setError("剪贴板是空的，先复制再来");
        });
        Ui.keepOpen(pasteDlg, () -> {
            String raw = pasteInput.getText().toString();
            if (raw.trim().isEmpty()) {
                pasteInput.setError("还没粘东西进来"); pasteInput.requestFocus();
                return false;
            }
            confirmParsed(raw, pasteDlg);
            return true;
        });
    }

    /** 认出结果，先给用户看一眼再决定填不填 */
    /**
     * 取消 / 返回时问一句。
     *
     * 以前直接 finish()，手指滑一下误碰就退出去，填了半天全没了。
     * 只有真填过东西才问 —— 什么都没写的话直接退，不啰嗦。
     */
    private void onCancel() {
        if (!isDirty()) {
            finish();
            return;
        }
        Ui.showSecure(new AlertDialog.Builder(this, Ui.dialogTheme(this))
            .setTitle("不保存了？")
            .setMessage(isNew ? "这条还没保存，退出就没了。" : "改动还没保存，退出就丢了。")
            .setNegativeButton("继续填", null)
            .setPositiveButton("退出", (d, w) -> finish())
            .create());
    }

    @Override
    @SuppressWarnings("deprecation")
    public void onBackPressed() {
        // 返回键和「取消」走同一条路，别让误碰把填的东西弄丢
        onCancel();
    }

    /** 有没有填过东西 */
    private boolean hasAnyInput() {
        if (nonEmpty(titleInput) || nonEmpty(urlInput) || nonEmpty(usernameInput)
                || nonEmpty(passwordInput) || nonEmpty(notesInput)
                || nonEmpty(totpInput)) {
            return true;
        }
        for (EditText in : linkedInputs.values()) {
            if (nonEmpty(in)) return true;
        }
        // 网址不在 urlInput 里（那个字段从未被赋值，恒为 null）：
        // 网址框的内容由 TextWatcher 实时同步进 urls 列表，要查列表本身
        for (String u : urls) {
            if (u != null && !u.trim().isEmpty()) return true;
        }
        // 自定义字段同理，内容在 customs 列表里（键或值任一非空就算填过）
        for (String[] kv : customs) {
            if (kv == null) continue;
            if (kv.length > 0 && kv[0] != null && !kv[0].trim().isEmpty()) return true;
            if (kv.length > 1 && kv[1] != null && !kv[1].trim().isEmpty()) return true;
        }
        return false;
    }

    private boolean nonEmpty(EditText e) {
        return e != null && e.getText() != null && e.getText().toString().trim().length() > 0;
    }

    private void confirmParsed(String raw, android.app.AlertDialog pasteDlg) {
        if (raw == null || raw.trim().isEmpty()) {
            toast("还没粘东西进来");
            return;
        }
        // 星P3：粘贴大小上限，超大直接拒（防主线程解析卡死/内存爆）
        if (raw.length() > 2_000_000) {
            toast("粘的内容太大了（超过 200 万字），分批导入");
            return;
        }
        if (raw.length() > 20_000) {
            // 大文本后台解析，解析完回主线程走同一预览
            toast("内容较大，正在识别…");
            new Thread(() -> {
                com.kemi.vault.util.PasteParser.Result r =
                        com.kemi.vault.util.PasteParser.parse(raw);
                java.util.List<String[]> rows =
                        raw.contains(",") && raw.contains("\n")
                                ? com.kemi.vault.util.PasteParser.parseCsv(raw)
                                : null;
                runOnUiThread(() -> showParsedPreview(raw, pasteDlg, r, rows));
            }).start();
            return;
        }
        com.kemi.vault.util.PasteParser.Result r =
                com.kemi.vault.util.PasteParser.parse(raw);
        java.util.List<String[]> rows =
                raw.contains(",") && raw.contains("\n")
                        ? com.kemi.vault.util.PasteParser.parseCsv(raw) : null;
        showParsedPreview(raw, pasteDlg, r, rows);
    }

    private void showParsedPreview(String raw,
            android.app.AlertDialog pasteDlg,
            com.kemi.vault.util.PasteParser.Result r,
            java.util.List<String[]> rows) {
        // CSV 的话单独走（行数上限 5000，星P3）。单行数据
        // CSV（表头+1 条）也走这里，不落通用识别（BUG-4a）
        if (rows != null && (rows.size() >= 2
                || (rows.size() == 1
                    && com.kemi.vault.util.PasteParser.hasCsvHeader(raw)))) {
            if (rows.size() > 5000) {
                toast("清单太大了（超过 5000 条），分批导入");
                return;
            }
            if (pasteDlg != null) pasteDlg.dismiss(); // 星I1 不叠层
            askCsvImport(rows);
            return;
        }

        if (r.isEmpty()) {
            toast("没认出东西来，看看是不是粘错了");
            return;
        }

        // 拼一段预览
        StringBuilder sb = new StringBuilder();
        if (!r.title.isEmpty()) sb.append("名称：").append(r.title).append("\n");
        if (!r.url.isEmpty()) sb.append("网址：").append(r.url).append("\n");
        if (!r.username.isEmpty()) sb.append("账号：").append(r.username).append("\n");
        if (!r.email.isEmpty()) sb.append("邮箱：").append(r.email).append("\n");
        if (!r.phone.isEmpty()) sb.append("手机：").append(r.phone).append("\n");
        if (!r.password.isEmpty()) sb.append("密码：••••••（已认出，填入后可点显示核对）\n");
        if (!r.notes.isEmpty()) sb.append("备注：").append(r.notes).append("\n");

        StringBuilder ow = new StringBuilder();
        if (!r.title.isEmpty() && nonEmpty(titleInput)) ow.append("名称 ");
        if (!r.username.isEmpty() && nonEmpty(usernameInput)) ow.append("账号 ");
        if (!r.password.isEmpty() && nonEmpty(passwordInput)) ow.append("密码 ");
        if (ow.length() > 0) sb.append("\n注意：将覆盖已填的 ").append(ow.toString().trim()).append("\n");
        if (pasteDlg != null) pasteDlg.dismiss(); // 星I1 预览前关识别层，填完不残留
        Ui.showSecure(new AlertDialog.Builder(this, Ui.dialogTheme(this))
            .setTitle("认出来这些，对吗")
            .setMessage(sb.toString().trim())
            // REVIEW-181 星I1：重来保留粘贴原文，不用重新粘
            .setNegativeButton("重来", (d, w) -> showPasteDialog(raw))
            .setPositiveButton("填进去", (d, w) -> applyParsed(r))
            .create());
    }

    /** 把识别结果填进界面（空的不覆盖已填的） */
    private void applyParsed(com.kemi.vault.util.PasteParser.Result r) {
        boolean advBefore = advancedHasValue();
        if (!r.title.isEmpty()) titleInput.setText(r.title);
        if (!r.username.isEmpty()) usernameInput.setText(r.username);
        if (!r.email.isEmpty()) setLinkedValue(LinkedAccounts.EMAIL, r.email);
        if (!r.phone.isEmpty()) setLinkedValue(LinkedAccounts.PHONE, r.phone);
        if (!r.password.isEmpty()) {
            passwordInput.setText(r.password);
            updateStrength(r.password);
        }
        if (!r.notes.isEmpty()) notesInput.setText(r.notes);
        if (!r.url.isEmpty()) {
            // 填到第一个网址框，没有就加一个
            if (urls.isEmpty()) urls.add(r.url);
            else urls.set(0, r.url);
            if (urlBox != null) renderUrls(urlBox);
        }
        // 1.9.10：粘贴填入高级字段（现行 PasteParser 只产出
        // 常用/次要字段，此钩子保证日后产出包名/TOTP/过期时
        // 自动展开并滚到高级组，让用户看见填了什么）
        if (!advBefore && advancedHasValue()) {
            expandAdvancedAndScroll(advancedHeader);
        }
        toast("填好了，核对一下再保存");
    }

    /** CSV 有多条，问要不要一次全导进来 */
    private void askCsvImport(final java.util.List<String[]> rows) {
        int dup = 0, trashDup = 0, badTotp = 0;
        com.kemi.vault.data.Vault v = App.get().getVault();
        java.util.Set<String> seen = new java.util.HashSet<>();
        java.util.Set<String> trashKeys = new java.util.HashSet<>();
        if (v != null) {
            for (Entry e : v.entries()) seen.add(e.title + "\n" + e.username);
            for (Entry e : v.trashEntries()) trashKeys.add(e.title + "\n" + e.username);
        }
        java.util.Set<String> trashCounted = new java.util.HashSet<>();
        for (String[] row : rows) {
            if (com.kemi.vault.util.PasteParser.csvRowTotpInvalid(row)) badTotp++;
            String title = row[0] == null ? "" : row[0].trim();
            // 与 csvRowToEntry 的标题兜底同口径，计数才对得上
            if (title.isEmpty() && row.length > 5
                    && row[5] != null && !row[5].trim().isEmpty()
                    && (row.length <= 1 || row[1] == null
                        || row[1].trim().isEmpty())) {
                title = "动态验证码";
            }
            String key = title + "\n"
                    + (row.length > 2 && row[2] != null ? row[2].trim() : "");
            // 文件内重复也算重复（BUG-4b：旧版只数与库内重复，
            // 确认框「新增 N 条」虚报）
            if (!seen.add(key)) dup++;
            else if (trashKeys.contains(key) && trashCounted.add(key)) trashDup++;
        }
        final int badTotpCount = badTotp;
        Ui.showSecure(new AlertDialog.Builder(this, Ui.dialogTheme(this))
            .setTitle("这是一个批量清单")
            .setMessage("认出来 " + rows.size() + " 条账号。\n\n"
                    + "新增 " + (rows.size() - dup) + " 条，跳过重复 " + dup + " 条。"
                    + (trashDup > 0
                        ? "其中 " + trashDup + " 条在回收站有同名条目，导入会新建、不会自动恢复回收站那条。"
                        : "")
                    + (badTotpCount > 0
                        ? "有 " + badTotpCount + " 条动态验证码密钥无效，导入时不会带上该密钥（条目照常导入）。"
                        : "")
                    + "不会动你正在编辑的这条。")
            .setNegativeButton("取消", null)
            .setPositiveButton("全部导入", (d, w) -> doCsvImport(rows))
            .create());
    }

    private void doCsvImport(java.util.List<String[]> rows) {
        com.kemi.vault.data.Vault vault = com.kemi.vault.App.get().getVault();
        if (vault == null) {
            toast("库已锁定，先解锁");
            return;
        }
        // 星P3：批量组装移后台线程（几千行主线程组装会冻屏），
        // 落盘仍走 VaultSaver 异步，回调回主线程
        toast("正在导入 " + rows.size() + " 条…");
        new Thread(() -> doCsvImportBg(rows, vault)).start();
    }

    private void doCsvImportBg(java.util.List<String[]> rows,
                               com.kemi.vault.data.Vault vault) {
        // B-1：分类门控开时灌入 SP 定义，门控关时以库内分类为准；
        // 组装走核心 csvRowToEntry（分类按名落位/新建、置顶、包名、多网址）
        FieldStore.reconcileCategories(this, vault);
        // 星语 N5：导入前拍快照，落盘失败把内存退回去，
        // 免得条目留在内存里、下次保存静默持久化且重试被查重挡
        final com.kemi.vault.data.Vault.StateSnapshot beforeImport =
                vault.snapshotState();
        int ok = 0, skippedDup = 0, trashDup = 0, badTotp = 0;
        java.util.Set<String> seen = new java.util.HashSet<>();
        for (Entry e : vault.entries()) seen.add(e.title + "\n" + e.username);
        java.util.Set<String> trashKeys = new java.util.HashSet<>();
        for (Entry e : vault.trashEntries()) trashKeys.add(e.title + "\n" + e.username);
        for (String[] row : rows) {
            if (com.kemi.vault.util.PasteParser.csvRowTotpInvalid(row)) badTotp++;
            com.kemi.vault.data.Entry e =
                    com.kemi.vault.util.PasteParser.csvRowToEntry(row, vault);
            if (e == null) continue;
            String key = e.title + "\n" + e.username;
            if (!seen.add(key)) { skippedDup++; continue; }
            if (trashKeys.contains(key)) trashDup++;
            vault.save(e);
            ok++;
        }
        // CSV 可能新建了分类，写回本机缓存再落盘
        FieldStore.syncFromVault(this, vault);

        final int okCount = ok;
        final int dupCount = skippedDup;
        final int trashDupCount = trashDup;
        final int badTotpCount = badTotp;
        final com.kemi.vault.data.Vault.StateSnapshot afterImport =
                vault.snapshotState();
        com.kemi.vault.data.VaultSaver.saveAsync(this, vault,
            new com.kemi.vault.data.VaultSaver.Done() {
                @Override public void onSaved() {
                    // 不 finish：用户可能正在编辑一条还没保存，
                    // 导入完就退出等于把手头这条没保存的输入丢了。
                    toast("导进 " + okCount + " 条"
                            + (dupCount > 0 ? "，跳过重复 " + dupCount + " 条" : "")
                            + (trashDupCount > 0
                                ? "，" + trashDupCount + " 条在回收站有同名（未自动恢复）"
                                : "")
                            + (badTotpCount > 0
                                ? "，" + badTotpCount + " 条动态验证码密钥无效未带上"
                                : "")
                            + "，接着填你这条就行");
                }
                @Override public void onError(String msg) {
                    com.kemi.vault.data.Vault cur =
                            com.kemi.vault.App.get().getVault();
                    boolean rolledBack = cur != null && cur
                            .restoreStateIfUnchanged(
                                    beforeImport, afterImport);
                    if (rolledBack) {
                        FieldStore.syncFromVault(EditActivity.this, cur);
                        toast("导入没存上，已退回导入前。检查存储空间后重新导入");
                    } else {
                        toast("导入没存上，导入内容还留在内存里，请尽快再保存一次");
                    }
                }
            });
    }

    /** 一句话提示 */
    private void toast(String msg) {
        android.widget.Toast.makeText(this, msg, android.widget.Toast.LENGTH_SHORT).show();
    }

    private void refreshOtherAccounts() {
        if (otherAccountsBox == null) return;
        otherAccountsBox.removeAllViews();

        // 正在编辑新记录、还没网址，没什么可比的
        java.util.List<String> mine = new ArrayList<>();
        for (String u : urls) {
            String t = u == null ? "" : u.trim();
            if (!t.isEmpty()) mine.add(t);
        }
        if (mine.isEmpty()) return;

        java.util.List<String> myKeys =
                com.kemi.vault.util.DomainUtil.domainKeys(mine);
        if (myKeys.isEmpty()) return;

        com.kemi.vault.data.Vault v = com.kemi.vault.App.get().getVault();
        if (v == null) return;

        // 找同站的其他记录
        java.util.List<com.kemi.vault.data.Entry> same = new ArrayList<>();
        for (com.kemi.vault.data.Entry e : v.entries()) {
            if (e.id != null && e.id.equals(editing.id)) continue;   // 自己不算
            java.util.List<String> keys =
                    com.kemi.vault.util.DomainUtil.domainKeys(e.urls);
            boolean hit = false;
            for (String k : keys) {
                if (myKeys.contains(k)) { hit = true; break; }
            }
            if (hit) same.add(e);
        }
        if (same.isEmpty()) return;

        // 标题
        TextView head = Ui.text(this,
                "这个网站你还有 " + same.size() + " 个账号", Ui.T_LABEL, Ui.TEXT_DIM);
        head.setTypeface(head.getTypeface(), android.graphics.Typeface.BOLD);
        head.setPadding(Ui.dp(this, 2), Ui.dp(this, 6), 0, Ui.dp(this, 1));
        otherAccountsBox.addView(head);

        for (com.kemi.vault.data.Entry e : same) {
            // 1.9.10 已在次要卡内：改条目圆角 12 的 slot 面，不再卡套卡
            LinearLayout card = Ui.column(this);
            card.setBackground(Ui.slot(Ui.R_ROW, this));
            card.setPadding(Ui.dp(this, 12), Ui.dp(this, 2),
                    Ui.dp(this, 12), Ui.dp(this, 2));
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT);
            clp.topMargin = Ui.dp(this, 4);

            LinearLayout row = Ui.row(this);
            LinearLayout texts = Ui.column(this);
            String who = !e.username.isEmpty() ? e.username
                    : (!e.email.isEmpty() ? e.email
                    : (!e.phone.isEmpty() ? e.phone : "（没填账号）"));
            TextView whoTv = Ui.text(this, who, Ui.T_BODY, Ui.TEXT);
            whoTv.setSingleLine(true);
            whoTv.setEllipsize(android.text.TextUtils.TruncateAt.END);
            texts.addView(whoTv);
            String sub = e.title == null || e.title.isEmpty() ? "未命名" : e.title;
            TextView subTv = Ui.text(this, sub, Ui.T_LABEL, Ui.TEXT_DIM);
            subTv.setSingleLine(true);
            subTv.setEllipsize(android.text.TextUtils.TruncateAt.END);
            texts.addView(subTv);
            row.addView(texts, new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            // 复制密码 —— 最常见的需求就是「我要用另一个号登」
            TextView cp = Ui.text(this, "复制密码", Ui.T_BODY_S, Ui.accent(this));
            cp.setPadding(Ui.dp(this, 10), Ui.dp(this, 6), Ui.dp(this, 4), Ui.dp(this, 6)); cp.setMinHeight(Ui.dp(this,48)); cp.setGravity(Gravity.CENTER); Ui.asButton(cp, "复制密码");
            Ui.pressable(cp);
            cp.setOnClickListener(x -> {
                com.kemi.vault.util.ClipboardUtil.copy(this, "密码", e.password);
                toast("已复制「" + sub + "/" + who + "」的密码");
            });
            row.addView(cp);

            card.addView(row);
            otherAccountsBox.addView(card, clp);
        }
    }

    /**
     * 浏览器那种下拉列表式的网址补全。
     *
     * 和之前横排小标签的区别：
     *   - 竖着排，一行一个网址，能看清楚完整域名（标签太窄只能写名字）
     *   - 最多 6 条，不够就模糊匹配往下找
     *   - 每条显示「显示名」+ 右边灰色「域名」，跟浏览器一致
     *   - 自己存过的站标个「用过」，排最前面
     *
     * 顺序：自己用过的 > 内置常见站。宝宝记不全网址，
     * 最想看到的就是「我以前记过的那个」。
     */
    private void refreshSuggestions(LinearLayout bar, EditText input,
                                    String typed, int idx) {
        bar.removeAllViews();

        java.util.List<String[]> list = new ArrayList<>();
        java.util.List<String[]> mine = new ArrayList<>();

        // 1) 自己存过的站
        java.util.List<String[]> known = collectKnownSites();
        java.util.List<String[]> fromMine =
                com.kemi.vault.util.DomainUtil.suggestFromKnown(typed, known, null, 4);
        mine.addAll(fromMine);
        list.addAll(fromMine);

        // 2) 内置常见站补齐
        java.util.List<String[]> common =
                com.kemi.vault.util.DomainUtil.suggest(typed, 8);
        for (String[] c : common) {
            if (list.size() >= 4) break; // X15 限高4条
            boolean dup = false;
            for (String[] x : list) {
                if (x[1] != null && x[1].equals(c[1])) { dup = true; break; }
            }
            if (!dup) list.add(c);
        }

        if (list.isEmpty()) {
            bar.setVisibility(View.GONE);
            return;
        }

        // 下拉面板的底色和细边，像一个真的列表
        bar.setBackground(Ui.cardStardust(this));
        int pad = Ui.dp(this, 4);
        bar.setPadding(pad, pad, pad, pad);

        for (int n = 0; n < list.size(); n++) {
            final String[] site = list.get(n);
            boolean usedBefore = containsSite(mine, site);

            LinearLayout item = Ui.row(this);
            item.setPadding(Ui.dp(this, 10), Ui.dp(this, 6),
                    Ui.dp(this, 10), Ui.dp(this, 6));
            item.setMinimumHeight(Ui.dp(this, 48)); // 星A8
            Ui.asButton(item, "填入网址 " + site[1] + "，域名 " + site[0]); // 星A8
            // 按下有反馈
            Ui.pressable(item);

            // 左边：显示名（自己用过的后面加个浅色「用过」）
            LinearLayout left = Ui.column(this);
            TextView name = Ui.text(this, site[1], Ui.T_BODY,
                    usedBefore ? Ui.OK : Ui.TEXT);
            left.addView(name);
            TextView dom = Ui.text(this, site[0], Ui.T_CAPTION, Ui.TEXT_DIM);
            left.addView(dom);
            item.addView(left, new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            if (usedBefore) {
                TextView tag = Ui.text(this, "用过", Ui.T_BADGE_MIN, Ui.OK);
                tag.setPadding(Ui.dp(this, 7), Ui.dp(this, 2),
                        Ui.dp(this, 7), Ui.dp(this, 2));
                tag.setBackground(Ui.roundRect(0x2230A46C, Ui.R_TAG, this));
                item.addView(tag);
            }

            final int pos = n;
            item.setOnClickListener(v -> {
                input.setText(site[0]);
                input.setSelection(input.getText().length());
                if (idx < urls.size()) urls.set(idx, site[0]);
                // 选完就收起列表，跟浏览器一样
                bar.setVisibility(View.GONE);
            });

            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT);
            if (n > 0) lp.topMargin = Ui.dp(this, 1);
            bar.addView(item, lp);

            // 条目之间的细分隔线
            if (n < list.size() - 1) {
                View div = new View(this);
                div.setBackgroundColor(Ui.DIVIDER);
                LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(this, 1));
                dlp.leftMargin = Ui.dp(this, 10);
                dlp.rightMargin = Ui.dp(this, 10);
                bar.addView(div, dlp);
            }
        }

        bar.setVisibility(View.VISIBLE);
    }

    private boolean containsSite(java.util.List<String[]> list, String[] site) {
        for (String[] x : list) {
            if (x.length >= 2 && x[1] != null && x[1].equals(site[1])) return true;
        }
        return false;
    }

    /**
     * 把库里已有记录的站点收集起来，按域名去重，出现次数多的排前面。
     * 返回 [网站名, 主域名] 对。
     */
    /** 已知站点缓存（星P9）：条目指纹不变不全库重扫 */
    private java.util.List<String[]> knownSitesCache;
    private long knownSitesFp = Long.MIN_VALUE;

    private java.util.List<String[]> collectKnownSites() {
        java.util.List<String[]> out = new ArrayList<>();
        com.kemi.vault.data.Vault v = com.kemi.vault.App.get().getVault();
        if (v == null) return out;
        long fp = 0;
        for (com.kemi.vault.data.Entry e : v.entries()) {
            fp = fp * 31 + e.updatedAt;
            fp = fp * 31 + (e.urls == null ? 0 : e.urls.size());
        }
        if (knownSitesCache != null && fp == knownSitesFp) {
            return knownSitesCache;
        }

        java.util.Map<String, String[]> seen = new java.util.LinkedHashMap<>();
        java.util.Map<String, Integer> count = new java.util.HashMap<>();

        for (com.kemi.vault.data.Entry e : v.entries()) {
            if (e.id != null && e.id.equals(editing.id)) continue;   // 自己不算
            for (String u : e.urls) {
                String t = u == null ? "" : u.trim();
                if (t.isEmpty()) continue;
                String d = com.kemi.vault.util.DomainUtil.rootDomain(t);
                if (d.isEmpty()) continue;
                if (!seen.containsKey(d)) {
                    // 优先用记录标题当标签，没有就用域名
                    String name = e.title == null || e.title.isEmpty() ? d : e.title;
                    seen.put(d, new String[]{name, d});
                    count.put(d, 1);
                } else {
                    count.put(d, count.get(d) + 1);
                }
            }
        }

        // 按出现次数从多到少排
        java.util.List<String> keys = new ArrayList<>(seen.keySet());
        java.util.Collections.sort(keys, (a, b) ->
                count.get(b) - count.get(a));

        for (String k : keys) out.add(seen.get(k));
        knownSitesCache = out;
        knownSitesFp = fp;
        return out;
    }

    /** 从界面控件把网址读回内存列表 */
    private void syncUrlInputs(LinearLayout box) {
        // 已经在 TextWatcher 里实时同步了，这里不用再扫一遍
    }

    // ===== 关联账号（2.0.0 弹窗多选）=====

    /** 各方式填写框的提示文案 */
    private static String linkedHint(String key) {
        switch (LinkedAccounts.displayName(key)) {
            case "QQ": return "QQ 号或 QQ 邮箱";
            case "微信": return "微信号";
            case "支付宝": return "支付宝账号（手机号/邮箱）";
            case "微博": return "微博账号/昵称";
            case "抖音": return "抖音号";
            case "淘宝": return "淘宝账号";
            case "京东": return "京东账号";
            case "网易": return "网易账号/邮箱";
            case "Apple": return "Apple ID";
            case "Google": return "Google 账号/邮箱";
            case "手机号": return "有些站用手机登录";
            case "邮箱": return "有些站只用邮箱登录";
            default: return LinkedAccounts.displayName(key) + "账号";
        }
    }

    /** 当前填写框的键 -> 值（原样不 trim，脏检查/算账用） */
    private java.util.Map<String, String> currentLinkedValues() {
        java.util.Map<String, String> out = new java.util.LinkedHashMap<>();
        for (String k : linkedSelected) {
            EditText in = linkedInputs.get(k);
            out.put(k, in == null ? "" : in.getText().toString());
        }
        return out;
    }

    /**
     * 落一份新勾选：主流方式按清单顺序、其他方式保传入序
     * 排在后面；仍选中的保留已填值，新选的空框出现，
     * 取消的框移除（有值时调用方已先弹确认）。
     */
    private void applyLinkedSelection(List<String> keys,
            java.util.Map<String, String> keepValues) {
        List<String> ordered = new ArrayList<>();
        for (String p : LinkedAccounts.providers()) {
            if (keys.contains(p)) ordered.add(p);
        }
        for (String k : keys) {
            if (!ordered.contains(k)) ordered.add(k);
        }
        linkedSelected.clear();
        linkedSelected.addAll(ordered);
        renderLinked(keepValues);
    }

    private void renderLinked() {
        renderLinked(currentLinkedValues());
    }

    /**
     * 按已选方式重画填写框（常用组按键下方）。每行：
     * 方式名 + 填写框 + 删除钮（48dp）；删有值的先确认。
     * 输入框走 Ui.input（setSaveEnabled(false) 一处收口，
     * 明文不进 Bundle）。重画后刷 NEXT 链与按键文案。
     */
    private void renderLinked(java.util.Map<String, String> values) {
        if (linkedBox == null) return;
        linkedBox.removeAllViews();
        linkedInputs.clear();
        for (final String key : linkedSelected) {
            final String name = LinkedAccounts.displayName(key);
            LinearLayout row = Ui.row(this);
            row.setGravity(Gravity.CENTER_VERTICAL);
            int pv = Ui.dp(this, 2);
            row.setPadding(0, pv, 0, pv);

            TextView label = Ui.text(this, name, Ui.T_BODY_S, Ui.TEXT);
            label.setTypeface(label.getTypeface(),
                    android.graphics.Typeface.BOLD);
            label.setPadding(Ui.dp(this, 2), 0, Ui.dp(this, 8), 0);
            label.setMinimumWidth(Ui.dp(this, 64));
            row.addView(label);

            final EditText input = Ui.input(this, linkedHint(key));
            if (LinkedAccounts.EMAIL.equals(key)
                    || "Google".equals(key) || "Apple".equals(key)
                    || "网易".equals(key)) {
                input.setInputType(InputType.TYPE_CLASS_TEXT
                        | InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS);
            } else if (LinkedAccounts.PHONE.equals(key)) {
                input.setInputType(InputType.TYPE_CLASS_PHONE);
            }
            String v = values == null ? null : values.get(key);
            if (v != null) input.setText(v);
            Ui.bindLabel(label, input); // 星A4
            row.addView(input, new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            linkedInputs.put(key, input);

            View rm = Ui.iconButton(this, Ui.IconView.CLOSE,
                    Ui.TEXT_DIM, "移除" + name + "关联账号", null);
            rm.setOnClickListener(x -> removeLinked(key));
            row.addView(rm);
            linkedBox.addView(row);
        }
        if (linkedBtn != null) {
            if (linkedSelected.isEmpty()) {
                linkedBtn.setText("关联账号：未选，点按选择");
                Ui.asButton(linkedBtn, "关联账号，未选，点按选择登录方式");
            } else {
                StringBuilder sb = new StringBuilder("关联账号：");
                for (int i = 0; i < linkedSelected.size(); i++) {
                    if (i > 0) sb.append("、");
                    sb.append(LinkedAccounts.displayName(
                            linkedSelected.get(i)));
                }
                sb.append("，点按增减");
                linkedBtn.setText(sb.toString());
                Ui.asButton(linkedBtn, sb.toString());
            }
        }
        refreshNextChain();
    }

    /** 移除一个已选方式；框里有值先确认，防手滑丢账号 */
    private void removeLinked(final String key) {
        EditText in = linkedInputs.get(key);
        String v = in == null ? "" : in.getText().toString().trim();
        if (v.isEmpty()) {
            java.util.Map<String, String> keep = currentLinkedValues();
            List<String> keys = new ArrayList<>(linkedSelected);
            keys.remove(key);
            applyLinkedSelection(keys, keep);
            return;
        }
        Ui.showSecure(new AlertDialog.Builder(this, Ui.dialogTheme(this))
            .setTitle("移除" + LinkedAccounts.displayName(key) + "关联？")
            .setMessage("已填的账号会一起删掉，保存后就没了。")
            .setNegativeButton("保留", null)
            .setPositiveButton("移除", (d, w) -> {
                java.util.Map<String, String> keep = currentLinkedValues();
                List<String> keys = new ArrayList<>(linkedSelected);
                keys.remove(key);
                applyLinkedSelection(keys, keep);
            }).create());
    }

    /** 粘贴识别等外部填入：确保该方式已选并填值，其余不动 */
    private void setLinkedValue(String key, String value) {
        java.util.Map<String, String> keep = currentLinkedValues();
        keep.put(key, value);
        List<String> keys = new ArrayList<>(linkedSelected);
        if (!keys.contains(key)) keys.add(key);
        applyLinkedSelection(keys, keep);
    }

    /**
     * 关联账号弹窗（老大口径：按键弹窗、可多选）：半屏内
     * 滚动（Ui.dialogScroll 52% 上限）、玻璃弹层主题与
     * 全仓一致；主流 12 种 + 已有其他方式 + 「其他」自填
     * 一行。确认后填写框出现在常用组；取消勾选已填方式
     * 先弹确认防丢（弹窗不关，可改主意重新勾上）。
     */
    private void showLinkedPicker() {
        final java.util.Map<String, String> cur = currentLinkedValues();
        LinearLayout box = Ui.column(this);
        int bp = Ui.dp(this, 18);
        box.setPadding(bp, Ui.dp(this, 8), bp, Ui.dp(this, 8));
        TextView tip = Ui.text(this,
                "勾选这个账号能用哪些方式登录，确认后在常用组出现填写框。"
                        + "这是第三方登录账号，和高级里的「关联的 App」"
                        + "（自动填认 App 的包名）不是一回事。",
                Ui.T_LABEL, Ui.TEXT_DIM);
        tip.setLineSpacing(0, 1.15f);
        tip.setPadding(0, 0, 0, Ui.dp(this, 6));
        box.addView(tip);

        // 候选：主流清单 + 已选的其他方式（回显勾选态）
        List<String> candidates = LinkedAccounts.providers();
        for (String k : linkedSelected) {
            if (!candidates.contains(k)) candidates.add(k);
        }
        final java.util.Map<String, android.widget.CheckBox> checks =
                new java.util.LinkedHashMap<>();
        for (final String key : candidates) {
            final String name = LinkedAccounts.displayName(key);
            LinearLayout row = Ui.row(this);
            row.setMinimumHeight(Ui.dp(this, 48));
            row.setGravity(Gravity.CENTER_VERTICAL);
            final android.widget.CheckBox cb = Ui.check(this);
            cb.setChecked(linkedSelected.contains(key));
            cb.setImportantForAccessibility(
                    View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            row.addView(cb);
            TextView label = Ui.text(this, name, Ui.T_BODY, Ui.TEXT);
            label.setPadding(Ui.dp(this, 6), 0, 0, 0);
            row.addView(label, new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            String v = cur.get(key);
            if (v != null && !v.trim().isEmpty()) {
                TextView filled = Ui.text(this, "已填",
                        Ui.T_LABEL, Ui.TEXT_DIM);
                row.addView(filled);
            }
            Ui.pressable(row);
            Ui.asCheckable(row, name, cb.isChecked());
            // 直点勾选框本身也同步行无障碍勾选态
            cb.setOnCheckedChangeListener((b, checked) ->
                    Ui.asCheckable(row, name, checked));
            row.setOnClickListener(x -> cb.setChecked(!cb.isChecked()));
            checks.put(key, cb);
            box.addView(row);
        }

        // 其他：勾上后填名字（如 B站），确认后同主流方式出框
        LinearLayout otherRow = Ui.row(this);
        otherRow.setMinimumHeight(Ui.dp(this, 48));
        otherRow.setGravity(Gravity.CENTER_VERTICAL);
        final android.widget.CheckBox otherCheck = Ui.check(this);
        otherCheck.setImportantForAccessibility(
                View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        otherRow.addView(otherCheck);
        TextView otherLabel = Ui.text(this, "其他", Ui.T_BODY, Ui.TEXT);
        otherLabel.setPadding(Ui.dp(this, 6), 0, Ui.dp(this, 8), 0);
        otherRow.addView(otherLabel);
        final EditText otherInput = Ui.input(this, "方式名，比如 B站");
        otherInput.setContentDescription("其他登录方式名字");
        otherInput.setEnabled(false);
        otherInput.setAlpha(0.4f);
        Motion.noteAlpha(otherInput, 0.4f);
        otherRow.addView(otherInput, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        Ui.pressable(otherRow);
        Ui.asCheckable(otherRow, "其他登录方式", false);
        // asCheckable 会隐藏子元素，名字输入框要单独放回来读屏
        otherInput.setImportantForAccessibility(
                View.IMPORTANT_FOR_ACCESSIBILITY_YES);
        // 同步全放 checked-change 监听里：行点击只切换勾选
        // （setChecked 会触发监听），正点勾选框本身也走同一
        // 条同步，两种点法名字框启用/透明度/聚焦都一致。
        // 只写在行点击里的话直点勾选框会被 CheckBox 吃掉
        // 点击、名字框仍禁用，确定时被空名拦截（B2）。
        otherCheck.setOnCheckedChangeListener((b, checked) -> {
            otherInput.setEnabled(checked);
            otherInput.setAlpha(checked ? 1f : 0.4f);
            Motion.noteAlpha(otherInput, checked ? 1f : 0.4f);
            Ui.asCheckable(otherRow, "其他登录方式", checked);
            // asCheckable 会再隐藏子元素，名字框读屏态放回来
            otherInput.setImportantForAccessibility(
                    View.IMPORTANT_FOR_ACCESSIBILITY_YES);
            if (checked) otherInput.requestFocus();
        });
        otherRow.setOnClickListener(x ->
                // 点在输入框上不切换（输入框自己吃点击，这里只管行空白）
                otherCheck.setChecked(!otherCheck.isChecked()));
        box.addView(otherRow);

        final android.app.AlertDialog[] dlgRef =
                new android.app.AlertDialog[1];
        android.app.AlertDialog dlg = Ui.showSecure(
                new AlertDialog.Builder(this, Ui.dialogTheme(this))
            .setTitle("关联账号")
            .setView(Ui.dialogScroll(this, box))
            .setNegativeButton("取消", null)
            .setPositiveButton("确定", null)
            .create());
        dlgRef[0] = dlg;
        Ui.keepOpen(dlg, () -> {
            List<String> keys = new ArrayList<>();
            for (Map.Entry<String, android.widget.CheckBox> en
                    : checks.entrySet()) {
                if (en.getValue().isChecked()) keys.add(en.getKey());
            }
            if (otherCheck.isChecked()) {
                String k = LinkedAccounts.keyForOther(
                        otherInput.getText().toString());
                if (k == null) {
                    otherInput.setError("给这个方式起个名字");
                    otherInput.requestFocus();
                    return false;
                }
                if (!keys.contains(k)) keys.add(k);
            }
            java.util.Set<String> newSel =
                    new java.util.LinkedHashSet<>(keys);
            List<String> removed =
                    LinkedAccounts.removedWithValue(cur, newSel);
            if (!removed.isEmpty()) {
                // 取消勾选有值方式：先确认，弹窗留着可改主意
                StringBuilder names = new StringBuilder();
                for (int i = 0; i < removed.size(); i++) {
                    if (i > 0) names.append("、");
                    names.append(removed.get(i));
                }
                Ui.showSecure(new AlertDialog.Builder(
                        this, Ui.dialogTheme(this))
                    .setTitle("取消勾选会删掉已填账号")
                    .setMessage(names + " 已填了账号，取消勾选后"
                            + "填写框和账号一起移除，保存后就没了。")
                    .setNegativeButton("保留", null)
                    .setPositiveButton("删掉并确认", (d, w) -> {
                        applyLinkedSelection(keys, cur);
                        focusFirstNewLinked(keys, cur.keySet());
                        if (dlgRef[0] != null) dlgRef[0].dismiss();
                    }).create());
                return false;
            }
            applyLinkedSelection(keys, cur);
            focusFirstNewLinked(keys, cur.keySet());
            return true;
        });
    }

    /** 确认后聚焦第一个新出现的填写框，顺手就能填 */
    private void focusFirstNewLinked(List<String> keys,
            java.util.Set<String> before) {
        for (String k : keys) {
            if (before.contains(k)) continue; // 只聚焦新出现的框
            EditText in = linkedInputs.get(k);
            if (in != null && in.getText().toString().trim().isEmpty()) {
                in.requestFocus();
                scrollToView(in);
                android.view.inputmethod.InputMethodManager imm =
                        (android.view.inputmethod.InputMethodManager)
                        getSystemService(INPUT_METHOD_SERVICE);
                if (imm != null) imm.showSoftInput(in,
                        android.view.inputmethod.InputMethodManager
                                .SHOW_IMPLICIT);
                return;
            }
        }
    }

    private void renderCustoms() {
        if (customContainer == null) return;
        customContainer.removeAllViews();
        customInputs.clear();
        for (int i = 0; i < customs.size(); i++) {
            final int idx = i;
            String[] kv = customs.get(i);

            LinearLayout row = Ui.row(this);
            EditText keyIn = Ui.input(this, "字段名");
            customInputs.add(keyIn);
            keyIn.setContentDescription("自定义字段名");
            keyIn.setText(kv[0]);
            row.addView(keyIn, new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.38f));

            row.addView(Ui.hspacer(this, 8));

            EditText valIn = Ui.input(this,
                    com.kemi.vault.util.ExpiryUtil.isExpiryKey(kv[0])
                            ? "日期，如 2027-01-31" : "值");
            customInputs.add(valIn);
            valIn.setContentDescription("自定义字段值");
            valIn.setText(kv[1]);
            row.addView(valIn, new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.62f));

            View rm = Ui.iconButton(this, Ui.IconView.CLOSE,
                    Ui.TEXT_DIM, "删除这个自定义字段", null);
            rm.setOnClickListener(v -> {
                syncCustomInputs();
                String[] cur = idx < customs.size() ? customs.get(idx) : null;
                if (cur == null || (cur[0].trim().isEmpty() && cur[1].trim().isEmpty())) {
                    if (idx < customs.size()) customs.remove(idx);
                    renderCustoms();
                } else {
                    Ui.showSecure(new AlertDialog.Builder(this, Ui.dialogTheme(this))
                        .setTitle("删掉这个字段？").setMessage(cur[0] + "：" + cur[1])
                        .setNegativeButton("取消", null)
                        .setPositiveButton("删除", (d, w) -> {
                            if (idx < customs.size()) customs.remove(idx);
                            renderCustoms();
                        }).create());
                }
            });
            row.addView(rm);

            keyIn.addTextChangedListener(new android.text.TextWatcher() {
                @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
                @Override public void onTextChanged(CharSequence s, int a, int b, int c) {
                    if (idx < customs.size()) customs.get(idx)[0] = s.toString();
                }
                @Override public void afterTextChanged(android.text.Editable s) {}
            });
            valIn.addTextChangedListener(new android.text.TextWatcher() {
                @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
                @Override public void onTextChanged(CharSequence s, int a, int b, int c) {
                    if (idx < customs.size()) customs.get(idx)[1] = s.toString();
                }
                @Override public void afterTextChanged(android.text.Editable s) {}
            });

            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            if (i > 0) lp.topMargin = Ui.dp(this, 4);
            customContainer.addView(row, lp);
        }
        refreshNextChain();
    }

    private void syncCustomInputs() {
        // 同理，TextWatcher 已实时同步
    }

    private void fillFromEntry() {
        titleInput.setText(editing.title);
        usernameInput.setText(editing.username);
        // 关联账号回显：已有值的都算已选，填写框+值一起出现
        // （旧条目邮箱/手机/QQ/微信原存法直接映射，无需迁移）
        java.util.Map<String, String> linked =
                LinkedAccounts.read(editing);
        applyLinkedSelection(new ArrayList<>(linked.keySet()), linked);
        passwordInput.setText(editing.password);
        totpInput.setText(editing.totpSecret);
        totpAlgo = editing.totpAlgo == null ? "SHA1" : editing.totpAlgo;
        totpDigits = editing.totpDigits;
        totpPeriod = editing.totpPeriod;
        updateTotpParamsHint();
        notesInput.setText(editing.notes);
        updateStrength(editing.password);
    }

    private void updateTotpPreview() {
        if (totpParamsView == null || totpInput == null) return;
        String raw = totpInput.getText().toString().trim();
        if (raw.isEmpty()) { updateTotpParamsHint(); return; }
        if (raw.toLowerCase(java.util.Locale.ROOT).startsWith("otpauth://hotp")) {
            totpParamsView.setText("这是计数器型（HOTP）链接，可密只支持按时间出码的 TOTP，存不了。");
            totpParamsView.setVisibility(View.VISIBLE);
            return;
        }
        String secret = raw;
        String algo = totpAlgo; int digits = totpDigits; int period = totpPeriod;
        if (raw.toLowerCase(java.util.Locale.ROOT).startsWith("otpauth://")) {
            Totp.OtpAuth p = Totp.parseOtpAuth(raw);
            if (p == null) {
                totpParamsView.setText("这个链接拆不出有效密钥，检查一下");
                totpParamsView.setVisibility(View.VISIBLE);
                return;
            }
            secret = p.secret; algo = p.algo; digits = p.digits; period = p.period;
            // F12 label 预填空标题/账号
            if (titleInput.getText().toString().trim().isEmpty() && !p.label.isEmpty()) {
                String[] parts = p.label.split(":", 2);
                titleInput.setText(parts[0].trim());
                if (parts.length > 1 && usernameInput.getText().toString().trim().isEmpty()) {
                    usernameInput.setText(parts[1].trim());
                }
            }
        }
        if (!Totp.isValidSecret(secret)) {
            totpParamsView.setText("密钥格式不对，检查一下");
            totpParamsView.setVisibility(View.VISIBLE);
            return;
        }
        try {
            String code = Totp.generate(secret, System.currentTimeMillis(), digits, period, algo);
            totpParamsView.setText("当前码预览：" + Totp.format(code)
                    + (Totp.isShortSecret(secret) ? "（密钥偏短，能用但不够结实）" : "")
                    + "，和站点对一下");
            totpParamsView.setVisibility(View.VISIBLE);
        } catch (Exception e) {
            totpParamsView.setText("密钥格式不对，检查一下");
            totpParamsView.setVisibility(View.VISIBLE);
        }
    }

    /** TOTP 参数非默认时显示一行小字，让用户知道这条用的是什么参数 */
    private void updateTotpParamsHint() {
        if (totpParamsView == null) return;
        boolean nonDefault = !"SHA1".equals(totpAlgo) || totpDigits != 6 || totpPeriod != 30;
        if (nonDefault) {
            totpParamsView.setText("参数：" + totpAlgo + " · " + totpDigits
                    + " 位 · " + totpPeriod + " 秒");
            totpParamsView.setVisibility(View.VISIBLE);
        } else {
            totpParamsView.setVisibility(View.GONE);
        }
    }

    private void updateStrength(String pw) {
        if (strengthView == null) return;
        if (pw == null || pw.isEmpty()) {
            strengthView.setText("");
            strengthView.setVisibility(View.GONE);
            return;
        }
        strengthView.setVisibility(View.VISIBLE);
        int score = PasswordGenerator.strength(pw);
        String label;
        int color;
        // 1.9.10 浅卡内深字版（五套复算最低 DANGER 6.24:1）
        if (score < 30) { label = "弱"; color = Ui.DANGER; }
        else if (score < 60) { label = "一般"; color = Ui.WARN; }
        else if (score < 80) { label = "够用"; color = Ui.LINK; }
        else { label = "强"; color = Ui.OK; }
        strengthView.setText("强度：" + label + "  " + score + "/100");
        strengthView.setTextColor(color);
        // 星A5：强度档位变化才播报，不逐字刷屏
        if (!label.equals(lastStrengthLabel)) {
            lastStrengthLabel = label;
            strengthView.announceForAccessibility("密码强度" + label);
        }
    }

    private void showGeneratorDialog() {
        LinearLayout box = Ui.column(this);
        int pad = Ui.dp(this, 14); // 1.9.8 原 20
        box.setPadding(pad, pad, pad, pad);

        // F13 记住上次选项：len,lower,upper,digits,symbols,noAmb,phrase,words
        String saved = Prefs.getGenOptions(this);
        int initLen = 20; boolean[] lower = {true}, upper = {true}, digits = {true},
                symbols = {true}, noAmb = {true}, phrase = {false};
        int[] words = {com.kemi.vault.crypto.PasswordGenerator.DEFAULT_PASSPHRASE_WORDS};
        try {
            String[] p = saved.split(",");
            if (p.length >= 8) {
                initLen = Integer.parseInt(p[0]);
                lower[0] = "1".equals(p[1]); upper[0] = "1".equals(p[2]);
                digits[0] = "1".equals(p[3]); symbols[0] = "1".equals(p[4]);
                noAmb[0] = "1".equals(p[5]); phrase[0] = "1".equals(p[6]);
                words[0] = Integer.parseInt(p[7]);
            }
        } catch (Exception ignored) {}
        // 1.8.2 BLOCKING 补修：字符长度单独记账，短语模式滑条
        // 是词数刻度，不能把词数刻度当长度写回 Prefs/切回字符
        final int[] charLen = {PasswordGenerator.clampGenLength(initLen)};
        words[0] = PasswordGenerator.clampGenWords(words[0]);

        final EditText result = Ui.input(this, "");
        result.setContentDescription("生成的密码，可手动修改");
        // 星I8：手改保护——用户改过结果后滑条/chip 不再静默
        // 覆盖，点「换一个」才重新生成。程序 regen 用标志抑制
        // watcher 误判手改。
        final boolean[] manualEdit = {false};
        final boolean[] programmatic = {false};
        result.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) {
                result.setTag(null); // 星I2 换了生成结果，覆盖确认失效
                if (!programmatic[0]) manualEdit[0] = true;
            }
            @Override public void afterTextChanged(android.text.Editable s) {}
        });
        result.setTextSize(Ui.T_PAGE_TITLE);
        result.setSingleLine(false);
        result.setMaxLines(2);
        result.setTypeface(android.graphics.Typeface.MONOSPACE);
        box.addView(result);
        TextView genStrength = Ui.text(this, "", Ui.T_LABEL, Ui.TEXT_DIM);
        genStrength.setPadding(0, Ui.dp(this, 4), 0, 0);
        box.addView(genStrength);

        TextView lenLabel = Ui.text(this, "", Ui.T_BODY_S, Ui.TEXT_DIM);
        lenLabel.setPadding(0, Ui.dp(this, 8), 0, 0);
        box.addView(lenLabel);
        LinearLayout lenRow = Ui.row(this);
        View minus = Ui.iconButton(this, Ui.IconView.MINUS, Ui.TEXT,
                "减少长度", Ui.roundRectStroke(0x1A000000, Ui.R_PILL,
                        Ui.GLASS_LINE_DARK, 1, this));
        View plus = Ui.iconButton(this, Ui.IconView.PLUS, Ui.TEXT,
                "增加长度", Ui.roundRectStroke(0x1A000000, Ui.R_PILL,
                        Ui.GLASS_LINE_DARK, 1, this));
        android.widget.SeekBar lenBar = new android.widget.SeekBar(this);
        lenBar.setMax(44);
        // 初始滑条按已存选项定位（默认 20 位 -> progress 12），
        // 不是默认 0（恒 8 位且 regen 把 8 写回 Prefs 覆盖已存）
        lenBar.setProgress(phrase[0]
                ? PasswordGenerator.genProgressForWords(words[0])
                : PasswordGenerator.genProgressForLength(charLen[0]));
        lenBar.setContentDescription("密码长度");
        lenRow.addView(minus);
        lenRow.addView(lenBar, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        lenRow.addView(plus);
        box.addView(lenRow);

        final Runnable[] regenRef = new Runnable[1];
        java.util.function.Supplier<Boolean> anyOn = () -> lower[0] || upper[0] || digits[0] || symbols[0];
        regenRef[0] = () -> {
            if (!phrase[0]) {
                charLen[0] = PasswordGenerator
                        .genLengthForProgress(lenBar.getProgress());
            }
            int len = charLen[0];
            lenLabel.setText(phrase[0]
                    ? "词数：" + words[0] + " · 约 "
                            + Math.round(words[0] * com.kemi.vault.crypto
                                    .PasswordGenerator.passphraseBitsPerWord())
                            + " bit（滑条调词数 4-8）"
                    : "长度：" + len);
            // 星A3：滑条读出当前值
            lenBar.setContentDescription(phrase[0] ? "词数，当前 " + words[0] : "密码长度，当前 " + len);
            if (android.os.Build.VERSION.SDK_INT >= 30) {
                lenBar.setStateDescription(phrase[0] ? words[0] + " 个词" : len + " 位");
            }
            if (manualEdit[0]) {
                // 星I8：只更新选项/标签，不覆盖手改结果
                genStrength.setText("已手改，点「换一个」重新生成");
                Prefs.setGenOptions(this, len + "," + (lower[0]?1:0) + "," + (upper[0]?1:0) + ","
                        + (digits[0]?1:0) + "," + (symbols[0]?1:0) + "," + (noAmb[0]?1:0) + ","
                        + (phrase[0]?1:0) + "," + words[0]);
                return;
            }
            String val;
            if (phrase[0]) {
                val = PasswordGenerator.generatePassphrase(words[0], "-");
            } else if (anyOn.get()) {
                val = PasswordGenerator.generate(len, lower[0], upper[0], digits[0], symbols[0], noAmb[0]);
            } else {
                val = "";
            }
            programmatic[0] = true;
            result.setText(val);
            programmatic[0] = false;
            Motion.crossFade(result, Motion.CHIP_MS);
            int score = PasswordGenerator.strength(val);
            genStrength.setText(val.isEmpty() ? "至少选一种字符，不然没法生成"
                    : "强度：" + score + "/100");
            Prefs.setGenOptions(this, len + "," + (lower[0]?1:0) + "," + (upper[0]?1:0) + ","
                    + (digits[0]?1:0) + "," + (symbols[0]?1:0) + "," + (noAmb[0]?1:0) + ","
                    + (phrase[0]?1:0) + "," + words[0]);
        };
        minus.setOnClickListener(v -> {
            if (phrase[0]) {
                words[0] = PasswordGenerator.clampGenWords(words[0] - 1);
                lenBar.setProgress(
                        PasswordGenerator.genProgressForWords(words[0]));
            } else lenBar.setProgress(Math.max(0, lenBar.getProgress() - 1));
            regenRef[0].run();
        });
        plus.setOnClickListener(v -> {
            if (phrase[0]) {
                words[0] = PasswordGenerator.clampGenWords(words[0] + 1);
                lenBar.setProgress(
                        PasswordGenerator.genProgressForWords(words[0]));
            }
            else lenBar.setProgress(Math.min(44, lenBar.getProgress() + 1));
            regenRef[0].run();
        });
        lenBar.setOnSeekBarChangeListener(new android.widget.SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(android.widget.SeekBar sb, int p, boolean u) {
                if (phrase[0]) words[0] = PasswordGenerator.genWordsForProgress(p);
                regenRef[0].run(); // X14 即时生成
            }
            @Override public void onStartTrackingTouch(android.widget.SeekBar sb) {}
            @Override public void onStopTrackingTouch(android.widget.SeekBar sb) {}
        });

        // 模式切换
        LinearLayout modeRow = Ui.row(this);
        modeRow.setPadding(0, Ui.dp(this, 8), 0, 0);
        TextView modeChar = Ui.text(this, "", Ui.T_BODY_S, Color.WHITE);
        TextView modePhrase = Ui.text(this, "", Ui.T_BODY_S, Color.WHITE);
        Runnable paintMode = () -> {
            modeChar.setText((!phrase[0] ? "✓ " : "") + "随机字符");
            modePhrase.setText((phrase[0] ? "✓ " : "") + "短语（好记）");
            modeChar.setBackground(!phrase[0] ? Ui.roundRect(Ui.accent(this), Ui.R_CHIP, this)
                    : Ui.roundRectStroke(0x14000000, Ui.R_CHIP, 0x664A4A58, 1, this));
            modePhrase.setBackground(phrase[0] ? Ui.roundRect(Ui.accent(this), Ui.R_CHIP, this)
                    : Ui.roundRectStroke(0x14000000, Ui.R_CHIP, 0x664A4A58, 1, this));
            modeChar.setTextColor(!phrase[0] ? Color.WHITE : Ui.TEXT_DIM);
            modePhrase.setTextColor(phrase[0] ? Color.WHITE : Ui.TEXT_DIM);
            // 星A3：paint 同步状态描述（asButton 后不再被覆盖）
            Ui.asCheckable(modeChar, "随机字符模式" + (!phrase[0] ? "，已选中" : "，未选中"), !phrase[0]);
            Ui.asCheckable(modePhrase, "短语模式" + (phrase[0] ? "，已选中" : "，未选中"), phrase[0]);
        };
        for (TextView m : new TextView[]{modeChar, modePhrase}) {
            m.setGravity(Gravity.CENTER);
            m.setPadding(0, Ui.dp(this, 10), 0, Ui.dp(this, 10));
            m.setMinHeight(Ui.dp(this, 48));
            Ui.pressable(m);
        }
        // 星I8：模式切换同步滑条位置（词数 4-8 ↔ 长度），
        // 不让滑条停在另一模式的刻度上误导
        modeChar.setOnClickListener(v -> {
            phrase[0] = false;
            // 切回字符按已存长度恢复滑条，不空转停在词数刻度
            lenBar.setProgress(
                    PasswordGenerator.genProgressForLength(charLen[0]));
            paintMode.run(); regenRef[0].run();
        });
        modePhrase.setOnClickListener(v -> {
            phrase[0] = true;
            lenBar.setProgress(
                    PasswordGenerator.genProgressForWords(words[0]));
            paintMode.run(); regenRef[0].run();
        });
        Ui.asButton(modeChar, null);
        Ui.asButton(modePhrase, null);
        modeRow.addView(modeChar, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        LinearLayout.LayoutParams mpLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        mpLp.leftMargin = Ui.dp(this, 8);
        modeRow.addView(modePhrase, mpLp);
        box.addView(modeRow);
        paintMode.run();

        LinearLayout opts = Ui.row(this);
        opts.setPadding(0, Ui.dp(this, 8), 0, 0);
        String[] names = {"小写", "大写", "数字", "符号"};
        boolean[][] state = {lower, upper, digits, symbols};
        for (int i = 0; i < names.length; i++) {
            final boolean[] st = state[i];
            final String nm = names[i];
            final TextView chip = Ui.text(this, "", Ui.T_BODY_S, Color.WHITE);
            chip.setGravity(Gravity.CENTER);
            chip.setPadding(0, Ui.dp(this, 10), 0, Ui.dp(this, 10));
            chip.setMinHeight(Ui.dp(this, 48));
            Runnable paint = () -> {
                chip.setText((st[0] ? "✓ " : "") + nm);
                chip.setBackground(st[0] ? Ui.roundRect(Ui.accent(this), Ui.R_CHIP, this)
                        : Ui.roundRectStroke(0x14000000, Ui.R_CHIP, 0x664A4A58, 1, this));
                chip.setTextColor(st[0] ? Color.WHITE : Ui.TEXT_DIM);
                Ui.asCheckable(chip, nm + (st[0] ? "，已选中" : "，未选中"), st[0]); // 星A3
            };
            Ui.asButton(chip, null);
            paint.run();
            Ui.pressable(chip);
            chip.setOnClickListener(v -> { st[0] = !st[0]; paint.run(); regenRef[0].run(); });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            if (i > 0) lp.leftMargin = Ui.dp(this, 8);
            opts.addView(chip, lp);
        }
        box.addView(opts);

        final TextView ambChip = Ui.text(this, "", Ui.T_BODY_S, Color.WHITE);
        ambChip.setGravity(Gravity.CENTER);
        ambChip.setPadding(0, Ui.dp(this, 10), 0, Ui.dp(this, 10));
        ambChip.setMinHeight(Ui.dp(this, 48));
        Runnable paintAmb = () -> {
            ambChip.setText((noAmb[0] ? "✓ " : "") + "排除易混字符（0O1lI）");
            ambChip.setBackground(noAmb[0] ? Ui.roundRect(Ui.accent(this), Ui.R_CHIP, this)
                    : Ui.roundRectStroke(0x14000000, Ui.R_CHIP, 0x664A4A58, 1, this));
            ambChip.setTextColor(noAmb[0] ? Color.WHITE : Ui.TEXT_DIM);
            Ui.asCheckable(ambChip, "排除易混字符" + (noAmb[0] ? "，已选中" : "，未选中"), noAmb[0]); // 星A3
        };
        Ui.asButton(ambChip, null); // REVIEW-181：asButton 在 paint 前
        paintAmb.run();
        LinearLayout.LayoutParams ambLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        ambLp.topMargin = Ui.dp(this, 8);
        box.addView(ambChip, ambLp);
        Ui.pressable(ambChip);
        ambChip.setOnClickListener(v -> { noAmb[0] = !noAmb[0]; paintAmb.run(); regenRef[0].run(); });

        LinearLayout btnRow = Ui.row(this);
        TextView regen = Ui.surfaceButton(this, "换一个");
        TextView copyGen = Ui.surfaceButton(this, "复制");
        LinearLayout.LayoutParams rLp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        rLp.topMargin = Ui.dp(this, 8);
        btnRow.addView(regen, rLp);
        LinearLayout.LayoutParams cLp2 = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        cLp2.topMargin = Ui.dp(this, 8);
        cLp2.leftMargin = Ui.dp(this, 8);
        btnRow.addView(copyGen, cLp2);
        box.addView(btnRow);
        regen.setOnClickListener(v -> { manualEdit[0] = false; regenRef[0].run(); }); // 星I8 换一个清手改标记
        copyGen.setOnClickListener(v -> {
            String val = result.getText().toString();
            if (!val.isEmpty()) {
                com.kemi.vault.util.ClipboardUtil.copy(this, "密码", val);
                toast("已复制生成的新密码");
            }
        });

        regenRef[0].run();
        android.app.AlertDialog genDlg = Ui.showSecure(new AlertDialog.Builder(this, Ui.dialogTheme(this))
            .setTitle("生成密码")
            .setView(Ui.dialogScroll(this, box))
            .setPositiveButton("用这个", null)
            .setNegativeButton("取消", null)
            .create());
        Ui.keepOpen(genDlg, () -> {
            String val = result.getText().toString();
            if (val.isEmpty() || (!phrase[0] && !anyOn.get())) {
                result.setError("至少选一种字符，不然没法生成");
                return false;
            }
            String existing = passwordInput.getText().toString();
            if (!existing.isEmpty() && !existing.equals(val) && !"overwrite-ok".equals(result.getTag())) {
                result.setTag("overwrite-ok");
                result.setError("会覆盖现在填的密码，确定就再点一次「用这个」");
                return false;
            }
            passwordInput.setText(val);
            updateStrength(val);
            return true;
        });
    }

    private void onSave() {
        String title = titleInput.getText().toString().trim();
        if (title.isEmpty()) {
            titleInput.setError("给它起个名字");
            titleInput.requestFocus();
            scrollToView(titleInput);
            return;
        }
        // 软提示不拦截：邮箱/手机格式明显不对时提醒一句
        EditText emailIn = linkedInputs.get(LinkedAccounts.EMAIL);
        if (emailIn != null) {
            String em = emailIn.getText().toString().trim();
            if (!em.isEmpty() && !em.contains("@")) emailIn.setError("这邮箱看着少了 @，核对一下（不拦保存）");
        }
        EditText phoneIn = linkedInputs.get(LinkedAccounts.PHONE);
        if (phoneIn != null) {
            String ph = phoneIn.getText().toString().trim();
            if (!ph.isEmpty() && ph.replaceAll("[^0-9]", "").length() < 7) {
                phoneIn.setError("这手机号看着太短，核对一下（不拦保存）");
            }
        }
        if (type == Entry.TYPE_LOGIN && passwordInput.getText().toString().isEmpty()
                && !"empty-pw-ok".equals(passwordInput.getTag())) {
            passwordInput.setTag("empty-pw-ok");
            passwordInput.setError("密码是空的，确定这样存就再点一次保存");
            passwordInput.requestFocus();
            scrollToView(passwordInput);
            return;
        }

        // 包名输入框里有没点「添加」的，先按添加规则校验并入列表；
        // 非法就停在这里提示，不丢输入、也不静默丢包名
        if (!addPackageFromInput()) return;

        editing.title = title;
        editing.type = type;
        editing.categoryId = fieldId;
        if (!editing.setPackageNames(packages)) {
            packageInput.setError("包名格式不对，检查一下");
            expandAdvancedAndScroll(packageInput);
            packageInput.requestFocus();
            return;
        }

        // 网址：去掉空行
        editing.urls.clear();
        for (String u : urls) {
            String t = u == null ? "" : u.trim();
            if (!t.isEmpty()) editing.urls.add(t);
        }

        editing.username = usernameInput.getText().toString().trim();
        // 关联账号先记在临时表里，等下面 custom.clear() 重建
        // 完之后经 LinkedAccounts.apply 写进去（邮箱/手机走
        // 专用字段、其余走 custom；没选/空值不存）。
        // 直接 put 会被 clear() 擦掉 —— 这个顺序踩过一次坑。
        final java.util.Map<String, String> linkedVals =
                currentLinkedValues();
        editing.notes = notesInput.getText().toString();

        String newPw = passwordInput.getText().toString();
        if (isNew) {
            editing.password = newPw;
        } else {
            editing.changePassword(newPw);
        }

        // TOTP：整条 otpauth:// 链接粘进来就自动拆；普通密钥直接校验
        String totpRaw = totpInput.getText().toString().trim();
        String totp = totpRaw;
        if (!totpRaw.isEmpty()
                && totpRaw.toLowerCase(java.util.Locale.ROOT).startsWith("otpauth://")) {
            Totp.OtpAuth parsed = Totp.parseOtpAuth(totpRaw);
            if (parsed == null) {
                totpInput.setError(totpRaw.toLowerCase(java.util.Locale.ROOT).startsWith("otpauth://hotp")
                        ? "这是计数器型（HOTP）链接，可密只支持 TOTP"
                        : "这个 otpauth 链接拆不出有效密钥，检查一下");
                expandAdvancedAndScroll(totpInput);
                totpInput.requestFocus();
                return;
            }
            totp = parsed.secret;
            totpAlgo = parsed.algo;
            totpDigits = parsed.digits;
            totpPeriod = parsed.period;
        } else if (!totpRaw.isEmpty() && !totpRaw.equals(editing.totpSecret)) {
            // 手填了新密钥：参数回到默认，别把上一条的 SHA256/8 位误带过来
            totpAlgo = "SHA1";
            totpDigits = 6;
            totpPeriod = 30;
        }
        if (!totp.isEmpty() && !Totp.isValidSecret(totp)) {
            totpInput.setError("动态验证码密钥格式不对，检查一下");
            expandAdvancedAndScroll(totpInput);
            totpInput.requestFocus();
            return;
        }
        editing.totpSecret = totp;
        editing.totpAlgo = totpAlgo;
        editing.totpDigits = totpDigits;
        editing.totpPeriod = totpPeriod;

        // 自定义字段：去掉空键；关联账号的键不从这里进
        // （手工把自定义字段名改成「淘宝」之类，以关联账号
        // 填写框为准，防同一账号两份打架）
        editing.custom.clear();
        for (String[] kv : customs) {
            String k = kv[0] == null ? "" : kv[0].trim();
            String v = kv[1] == null ? "" : kv[1];
            if (!k.isEmpty() && !LinkedAccounts.isLinkedKey(k)) {
                editing.custom.put(k, v);
            }
        }
        // 现在才写关联账号（必须在 clear() 之后）
        LinkedAccounts.apply(editing, linkedVals);

        Vault vault = App.get().getVault();
        if (vault == null) {
            Toast.makeText(this, "库已锁定", Toast.LENGTH_SHORT).show();
            finish();
            return;
        }

        // ---- 查重 ----
        // 之前存两条一模一样的记录也能过，列表里就出现两个「补天 / 星稀」。
        // 这里拦一下，但**问过再决定**：真有人就是要存两条一样的（比如故意留两个
        // 不同的密码做对比），所以不能直接拒，给个选择。
        final Entry dup = findDuplicate(vault);
        if (dup != null) {
            askDuplicate(dup, vault);
            return;
        }

        vault.save(editing);
        setSaving(true);
        // 落盘（统一走 VaultSaver，后台线程写）
        com.kemi.vault.data.VaultSaver.saveAsync(this, vault,
            new com.kemi.vault.data.VaultSaver.Done() {
                @Override public void onSaved() {
                    Toast.makeText(EditActivity.this, "已保存", Toast.LENGTH_SHORT).show();
                    finish();
                }
                @Override public void onError(String msg) {
                    setSaving(false);
                    Toast.makeText(EditActivity.this, msg,
                            Toast.LENGTH_LONG).show();
                }
            });
    }

    /**
     * 找出和当前编辑内容重复的记录。
     *
     * 「重复」的判定：标题相同 + 账号（账号/邮箱/手机号任一）相同。
     * 只比标题不够 —— 同一个人在不同站也可能叫同一个名字；
     * 只比账号也不够 —— 同一个账号在不同站都有记录很正常。
     * 两个都要撞上才算重复。
     *
     * 编辑已有记录时，不跟自己比。
     */
    private Entry findDuplicate(Vault vault) {
        String t = editing.title == null ? "" : editing.title.trim();
        if (t.isEmpty()) return null;

        String u = editing.username == null ? "" : editing.username.trim();
        String m = editing.email == null ? "" : editing.email.trim();
        String p = editing.phone == null ? "" : editing.phone.trim();
        // 三个账号字段全是空，没法判断是不是同一个人，不拦
        if (u.isEmpty() && m.isEmpty() && p.isEmpty()) return null;

        for (Entry e : vault.entries()) {
            if (e.id != null && e.id.equals(editing.id)) continue;

            String et = e.title == null ? "" : e.title.trim();
            if (!et.equalsIgnoreCase(t)) continue;

            boolean sameUser = !u.isEmpty() && u.equals(e.username == null ? "" : e.username.trim());
            boolean sameMail = !m.isEmpty() && m.equalsIgnoreCase(e.email == null ? "" : e.email.trim());
            boolean samePhone = !p.isEmpty() && p.equals(e.phone == null ? "" : e.phone.trim());

            if (sameUser || sameMail || samePhone) return e;
        }
        return null;
    }

    /** 发现重复了，问清楚再决定 */
    private void askDuplicate(final Entry dup, final Vault vault) {
        String who = !dup.username.isEmpty() ? dup.username
                : (!dup.email.isEmpty() ? dup.email : dup.phone);
        String pwSame = dup.password != null && dup.password.equals(
                passwordInput.getText().toString()) ? "，密码也一模一样" : "";

        Ui.showSecure(new AlertDialog.Builder(this, Ui.dialogTheme(this))
            .setTitle("这条好像已经存过了")
            .setMessage("库里已经有一条「" + dup.title + " / " + who + "」" + pwSame + "。\n\n"
                    + "要是重复了，可以取消这条，直接去改原来那条。")
            .setNegativeButton("取消", (d, w) -> { })
            .setNeutralButton("仍然存一条", (d, w) -> {
                vault.save(editing);
                persistAndFinish(vault);
            })
            .setPositiveButton("去改原来那条", (d, w) -> {
                android.content.Intent it = new android.content.Intent(
                        EditActivity.this, EditActivity.class);
                it.putExtra("entryId", dup.id);
                startActivity(it);
                finish();
            })
            .create());
    }

    private void scrollToView(View v) {
        if (scroll == null || v == null) return;
        scroll.post(() -> {
            int[] loc = new int[2];
            v.getLocationOnScreen(loc);
            int[] sloc = new int[2];
            scroll.getLocationOnScreen(sloc);
            scroll.smoothScrollTo(0, Math.max(0, scroll.getScrollY() + loc[1] - sloc[1] - Ui.dp(this, 80)));
        });
    }

    private void setSaving(boolean saving) {
        if (saveBtn == null) return;
        saveBtn.setEnabled(!saving);
        saveBtn.setAlpha(saving ? 0.45f : 1f); Motion.noteAlpha(saveBtn, saving ? 0.45f : 1f);
        saveBtn.setText(saving ? "保存中…" : "保存");
    }

    /** 落盘并退出（从查重分支复用的） */
    private void persistAndFinish(Vault vault) {
        setSaving(true);
        com.kemi.vault.data.VaultSaver.saveAsync(this, vault,
            new com.kemi.vault.data.VaultSaver.Done() {
                @Override public void onSaved() {
                    Toast.makeText(EditActivity.this, "已保存", Toast.LENGTH_SHORT).show();
                    finish();
                }
                @Override public void onError(String msg) {
                    setSaving(false);
                    Toast.makeText(EditActivity.this, msg,
                            Toast.LENGTH_LONG).show();
                }
            });
    }

    private void confirmDelete() {
        // v3 软删进回收站；基线修复：lambda 参数不能与外层变量 d 同名
        android.app.AlertDialog dlg = Ui.showSecure(new AlertDialog.Builder(this, Ui.dialogTheme(this))
            .setTitle("移入回收站")
            .setMessage("把「" + editing.title + "」移入回收站？"
                    + "30 天内可以在「回收站」里恢复。")
            .setPositiveButton("移入回收站", (dd, w) -> {
                Motion.haptic(scroll);
                Vault vault = App.get().getVault();
                if (vault != null) {
                    vault.delete(editing.id);
                    com.kemi.vault.data.VaultSaver.saveAsync(this, vault,
                        new com.kemi.vault.data.VaultSaver.Done() {
                            @Override public void onSaved() {
                                Toast.makeText(EditActivity.this,
                                        "已移入回收站", Toast.LENGTH_SHORT).show();
                                finish();
                            }
                            @Override public void onError(String msg) {
                                Toast.makeText(EditActivity.this, "移入回收站后保存失败：" + msg,
                                        Toast.LENGTH_LONG).show();
                                finish();
                            }
                        });
                } else {
                    finish();
                }
            })
            .setNegativeButton("取消", null)
            .create());
    }
}
