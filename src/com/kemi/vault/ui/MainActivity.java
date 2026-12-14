package com.kemi.vault.ui;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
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
import com.kemi.vault.data.Entry;
import com.kemi.vault.data.Vault;

import java.util.ArrayList;
import java.util.List;

/**
 * 主页面：条目列表 + 搜索 + 新增。
 */
public class MainActivity extends BaseActivity {

    private Vault vault;
    private LinearLayout listContainer;
    private EditText searchInput;
    /** 搜索框的清空按钮，有内容时才出现 */
    private TextView searchClear;
    private TextView emptyView;
    /** 搜索防抖 */
    private android.os.Handler searchHandler;
    private Runnable searchPending;
    /** 已展开的分组 key，列表刷新后保持展开状态（以前一刷新就塌回去） */
    private final java.util.Set<String> expandedGroups = new java.util.HashSet<>();
    private Integer filterType = null; // F1 分类筛选，null=全部
    private LinearLayout chipsBox;
    private android.widget.FrameLayout frameBox;
    private LinearLayout undoBar;
    private Entry lastDeleted;
    private String lastFingerprint = "";
    private java.util.Map<Integer, String> typeNames = new java.util.HashMap<>();

    /** 一组同站账号（带组 key，方便记展开状态） */
    private static final class GroupItem {
        final String key;
        final List<Entry> entries;

        GroupItem(String key, List<Entry> entries) {
            this.key = key;
            this.entries = entries;
        }
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().setFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE,
                android.view.WindowManager.LayoutParams.FLAG_SECURE);
        vault = App.get().getVault();
        if (vault == null) {
            // 库被锁了，回解锁页
            startActivity(new Intent(this, UnlockActivity.class));
            finish();
            return;
        }
        if (savedInstanceState != null) {
            String[] ex = savedInstanceState.getStringArray("expanded");
            if (ex != null) expandedGroups.addAll(java.util.Arrays.asList(ex));
        }
        buildUi();
        if (savedInstanceState != null && searchInput != null) {
            searchInput.setText(savedInstanceState.getString("query", ""));
        }
        refreshList();
    }

    @Override protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putString("query", searchInput == null ? "" : searchInput.getText().toString());
        out.putStringArray("expanded", expandedGroups.toArray(new String[0]));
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
        if (!App.get().hasVault()) {
            startActivity(new Intent(this, UnlockActivity.class));
            finish();
            return;
        }
        vault = App.get().getVault();
        // 背景可能刚在设置里改过，回到首页要重新铺一次 ——
        // buildUi 只在 onCreate 跑一次，从设置页返回时这一页没重建，
        // 不重铺的话背景还是旧的。
        // 注意必须铺在 root 上：root 自己有背景，铺在外层会被它盖住。
        if (root != null) {
            com.kemi.vault.ui.Wallpaper.applyCurrent(root, this);
        }
        refreshList();
        maybePromptPending();
    }

    /**
     * 有待确认的自动填充记录时，回来顺口问一句。
     * 只在第一次进主界面问，不要每次都弹，太烦。
     */
    private void maybePromptPending() {
        if (pendingPrompted) return;
        pendingPrompted = true;

        int n = new com.kemi.vault.autofill.PendingSave(this).count();
        if (n <= 0) return;

        Ui.showSecure(new android.app.AlertDialog.Builder(this, Ui.dialogTheme(this))
            .setTitle("有 " + n + " 条待确认")
            .setMessage("你在别的 APP 登录时，可密抓到了 " + n
                + " 条账号密码。去看看要不要存进库？")
            .setPositiveButton("去看看", (d, w) ->
                startActivity(new Intent(this, PendingActivity.class)))
            .setNegativeButton("以后再说", null)
            .create());
    }

    /** 一次会话只提示一次 */
    private boolean pendingPrompted = false;

    @Override
    protected void onPause() {
        super.onPause();
        App.get().onEnterBackground();
    }

    /** 整页根容器 —— onResume 里要给它重铺背景 */
    private LinearLayout root;

    private void buildUi() {
        root = Ui.column(this);
        root.setBackground(com.kemi.vault.ui.Wallpaper.create(this, com.kemi.vault.ui.Wallpaper.current(this)));

        // ---- 顶栏 ----
        LinearLayout topBar = Ui.row(this);
        int pad = Ui.dp(this, 18);
        topBar.setPadding(pad, Ui.dp(this, 16), pad, Ui.dp(this, 8));

        LinearLayout titleBox = Ui.column(this);
        TextView title = Ui.labelOnBg(this, "可密", 24f);
        TextView count = Ui.text(this, "", 12f, Ui.TEXT_ON_BG_DIM);
        count.setTypeface(count.getTypeface(), android.graphics.Typeface.BOLD);
        count.setId(android.R.id.text1);
        titleBox.addView(title);
        titleBox.addView(count);
        topBar.addView(titleBox);

        topBar.addView(Ui.flexible(this));

        // 导入一条：粘贴二维码扫出的 KEMI1: 文字（二维码传递的接收端）
        TextView importBtn = Ui.text(this, "导入", 14f, Ui.TEXT_ON_BG_DIM);
        importBtn.setTypeface(importBtn.getTypeface(), android.graphics.Typeface.BOLD);
        importBtn.setPadding(Ui.dp(this, 12), Ui.dp(this, 14), Ui.dp(this, 4), Ui.dp(this, 14)); Ui.asButton(importBtn, "导入一条记录");
        Ui.pressable(importBtn);
        importBtn.setOnClickListener(v -> showPasteImportDialog());
        topBar.addView(importBtn);

        // 设置
        TextView settings = Ui.text(this, "设置", 14f, Ui.TEXT_ON_BG_DIM);
        settings.setTypeface(settings.getTypeface(), android.graphics.Typeface.BOLD);
        settings.setPadding(Ui.dp(this, 12), Ui.dp(this, 14), Ui.dp(this, 12), Ui.dp(this, 14)); Ui.asButton(settings, "设置");
        Ui.pressable(settings);
        settings.setOnClickListener(v -> startActivity(
                new Intent(this, SettingsActivity.class)));
        topBar.addView(settings);

        root.addView(topBar);

        // ---- 搜索框 ----
        LinearLayout searchBox = Ui.row(this);
        searchBox.setPadding(pad, Ui.dp(this, 4), pad, Ui.dp(this, 8));
        searchInput = Ui.input(this, "搜索名称、账号、网址");
        searchInput.setSingleLine(true);
        searchInput.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH);
        searchInput.setOnEditorActionListener((v, actionId, ev) -> {
            android.view.inputmethod.InputMethodManager imm = (android.view.inputmethod.InputMethodManager)
                    getSystemService(INPUT_METHOD_SERVICE);
            if (imm != null) imm.hideSoftInputFromWindow(v.getWindowToken(), 0);
            return true;
        });
        searchInput.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) {
                if (searchClear != null) {
                    searchClear.setVisibility(s != null && s.length() > 0
                            ? View.VISIBLE : View.GONE);
                }
                // 防抖：停手 200ms 才刷新，别每敲一个字就整表重建
                if (searchHandler == null) {
                    searchHandler = new android.os.Handler(getMainLooper());
                }
                if (searchPending != null) searchHandler.removeCallbacks(searchPending);
                searchPending = () -> refreshList();
                searchHandler.postDelayed(searchPending, 200);
            }
            @Override public void afterTextChanged(Editable s) {}
        });
        searchBox.addView(searchInput, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        // 清空按钮：以前搜完想看全量只能一个字一个字删
        searchClear = Ui.text(this, "×", 20f, Ui.TEXT_ON_BG_DIM);
        searchClear.setGravity(Gravity.CENTER);
        searchClear.setPadding(Ui.dp(this, 12), Ui.dp(this, 6), Ui.dp(this, 4), Ui.dp(this, 6)); searchClear.setMinHeight(Ui.dp(this,48)); searchClear.setMinWidth(Ui.dp(this,48)); Ui.asButton(searchClear, "清除搜索");
        searchClear.setVisibility(View.GONE);
        Ui.pressable(searchClear);
        searchClear.setOnClickListener(v -> searchInput.setText(""));
        searchBox.addView(searchClear);
        root.addView(searchBox);

        // F1：分类 chips + 排序切换
        android.widget.HorizontalScrollView chipScroll = new android.widget.HorizontalScrollView(this);
        chipScroll.setHorizontalScrollBarEnabled(false);
        chipsBox = Ui.row(this);
        chipsBox.setPadding(pad, 0, pad, Ui.dp(this, 8));
        chipScroll.addView(chipsBox);
        root.addView(chipScroll);
        rebuildChips();

        // ---- 列表 ----
        ScrollView scroll = new ScrollView(this);
        scroll.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        listContainer = Ui.column(this);
        listContainer.setPadding(pad, 0, pad, Ui.dp(this, 90));
        scroll.addView(listContainer);
        root.addView(scroll);

        emptyView = Ui.text(this, "", 14f, Ui.TEXT_ON_BG_DIM);
        emptyView.setGravity(Gravity.CENTER);
        emptyView.setPadding(pad, Ui.dp(this, 60), pad, 0);
        emptyView.setVisibility(View.GONE);
        root.addView(emptyView);

        // ---- 底部新增按钮 ----
        LinearLayout bottomBar = Ui.row(this);
        bottomBar.setPadding(pad, Ui.dp(this, 10), pad, Ui.dp(this, 18));
        TextView addBtn = Ui.primaryButton(this, "＋  新增一条");
        Ui.pressable(addBtn);
        addBtn.setOnClickListener(v -> {
            Intent i = new Intent(this, EditActivity.class);
            startActivity(i);
        });
        bottomBar.addView(addBtn, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // 用 FrameLayout 叠起来：列表占满，底栏压在上面
        android.widget.FrameLayout frame = new android.widget.FrameLayout(this);
        frameBox = frame;
        frame.addView(root, new android.widget.FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        android.widget.FrameLayout.LayoutParams barLp = new android.widget.FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        barLp.gravity = Gravity.BOTTOM;
        frame.addView(bottomBar, barLp);

        undoBar = Ui.row(this);
        undoBar.setBackground(Ui.roundRect(0xE61E2430, 12, this));
        undoBar.setPadding(Ui.dp(this,16), Ui.dp(this,8), Ui.dp(this,8), Ui.dp(this,8));
        undoBar.setVisibility(View.GONE);
        android.widget.FrameLayout.LayoutParams undoLp = new android.widget.FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        undoLp.gravity = Gravity.BOTTOM;
        undoLp.setMargins(pad, 0, pad, Ui.dp(this, 92));
        frame.addView(undoBar, undoLp);

        setContentView(frame);

        // ---- 避开系统栏 ----
        // 这个页面是两层叠的：root 铺满、底栏压在下面。
        // 所以不能整体加内边距，得分开处理：
        //   root 只管顶部（躲开状态栏）
        //   bottomBar 只管底部（躲开导航栏）
        // 否则底栏会被顶上去一截，列表下方又空一块。
        Ui.applySystemBarInsets(root);
        Ui.applySystemBarInsets(bottomBar);
        Ui.useLightSystemBarIcons(this);
    }

    /**
     * 二维码传递的接收端：粘贴导入。
     *
     * 可密没有内置扫码（手写解码器不现实），接收流程是：
     * 在新设备上用任意扫码工具扫发送端的码 → 得到 KEMI1: 开头的文字 →
     * 复制下来粘到这里。发送端也可以直接把内容复制成文字发过来。
     */
    private void showPasteImportDialog() {
        EditText input = Ui.input(this, "粘贴 KEMI1: 开头的内容");
        input.setSingleLine(false);
        input.setMinLines(3);
        LinearLayout box = Ui.column(this);
        int pad = Ui.dp(this, 20);
        box.setPadding(pad, pad, pad, pad);
        box.addView(input);

        android.app.AlertDialog dlg = Ui.showSecure(new AlertDialog.Builder(this, Ui.dialogTheme(this))
            .setTitle("导入一条记录")
            .setView(Ui.dialogScroll(this, box))
            .setPositiveButton("导入", null)
            .setNegativeButton("取消", null)
            .create());
        Ui.keepOpen(dlg, () -> {
                String text = input.getText().toString().trim();
                Entry e = com.kemi.vault.transfer.QrPayload.decode(text);
                if (e == null) {
                    input.setError("没认出来，确认粘的是 KEMI1: 开头的内容");
                    input.requestFocus();
                    return false;
                }
                if (vault == null) {
                    Toast.makeText(this, "库已锁定，先解锁再导入", Toast.LENGTH_SHORT).show();
                    return false;
                }
                // X13：粘贴导入查重（标题+账号相同先问）
                for (Entry x : vault.entries()) {
                    if (x.title.equals(e.title) && x.username.equals(e.username) && !e.username.isEmpty()) {
                        input.setError("库里已经有一条「" + e.title + " / " + e.username + "」了，确认要再导一条就再点一次导入");
                        if (!"dup-ok".equals(input.getTag())) { input.setTag("dup-ok"); return false; }
                        break;
                    }
                }
                e.id = java.util.UUID.randomUUID().toString();
                vault.save(e);
                com.kemi.vault.data.VaultSaver.saveAsync(this, vault,
                    new com.kemi.vault.data.VaultSaver.Done() {
                        @Override public void onSaved() {
                            Toast.makeText(MainActivity.this, "已导入", Toast.LENGTH_SHORT).show();
                            refreshList();
                        }
                        @Override public void onError(String msg) {
                            Toast.makeText(MainActivity.this, "导入后保存失败：" + msg,
                                    Toast.LENGTH_LONG).show();
                        }
                    });
                return true;
        });
    }

    private void rebuildChips() {
        if (chipsBox == null) return;
        chipsBox.removeAllViews();
        java.util.Map<Integer, String> map = com.kemi.vault.data.FieldStore.typeNameMap(this);
        addChip("全部", null);
        for (com.kemi.vault.data.FieldStore.Field fld : com.kemi.vault.data.FieldStore.all(this)) {
            addChip(fld.name, com.kemi.vault.data.FieldStore.typeOfId(this, fld.id));
        }
        String[] sortNames = {"排序：标题", "排序：最近修改", "排序：最近创建"};
        TextView sort = Ui.pill(this, sortNames[Prefs.getSortMode(this) % 3], Ui.TEXT_ON_BG, 0x33FFFFFF);
        sort.setOnClickListener(v -> {
            Prefs.setSortMode(this, (Prefs.getSortMode(this) + 1) % 3);
            lastFingerprint = "";
            rebuildChips(); refreshList();
        });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.leftMargin = Ui.dp(this, 12);
        chipsBox.addView(sort, lp);
    }

    private void addChip(String name, Integer type) {
        boolean sel = (filterType == null && type == null)
                || (filterType != null && filterType.equals(type));
        TextView chip = Ui.pill(this, (sel ? "✓ " : "") + name,
                sel ? Ui.TEXT : Ui.TEXT_ON_BG, sel ? 0xD9FFFFFF : 0x33FFFFFF);
        chip.setContentDescription(name + (sel ? "，已选中" : ""));
        chip.setOnClickListener(v -> { filterType = type; lastFingerprint = ""; rebuildChips(); refreshList(); });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.rightMargin = Ui.dp(this, 8);
        chipsBox.addView(chip, lp);
    }

    private void refreshList() {
        if (listContainer == null || vault == null) return;
        String q = searchInput == null ? "" : searchInput.getText().toString().trim().toLowerCase(java.util.Locale.ROOT);
        // P4：指纹没变就跳过全量重建（冷进双刷、返回主页无变化）
        long maxUp = 0;
        for (Entry e : vault.entries()) maxUp = Math.max(maxUp, e.updatedAt);
        String fp = vault.entries().size() + "|" + maxUp + "|" + q + "|" + filterType + "|" + Prefs.getSortMode(this);
        if (fp.equals(lastFingerprint) && listContainer.getChildCount() > 0) return;
        lastFingerprint = fp;
        typeNames = com.kemi.vault.data.FieldStore.typeNameMap(this); // P5
        listContainer.removeAllViews();

        List<Entry> all = vault.entriesSorted(Prefs.getSortMode(this));

        // 先按搜索过滤
        List<Entry> filtered = new ArrayList<>();
        for (Entry e : all) {
            if (filterType != null && e.type != filterType) continue;
            if (!q.isEmpty() && !e.matchesQuery(q)) continue;
            filtered.add(e);
        }
        // X22 首次引导卡（可关闭，只出现一次）
        if (!Prefs.isGuideShown(this) && q.isEmpty()) {
            LinearLayout guide = Ui.card(this);
            guide.addView(Ui.text(this, "第一次用？三步就顺手了", 15f, Ui.TEXT));
            guide.addView(Ui.text(this, "1. 设置里开指纹解锁  2. 系统设置里开可密自动填充  3. 点下面「新增一条」存第一条", 13f, Ui.TEXT_DIM));
            TextView ok = Ui.pill(this, "知道了", Ui.ACCENT, 0x1A000000);
            ok.setOnClickListener(v -> { Prefs.setGuideShown(this); lastFingerprint = ""; refreshList(); });
            guide.addView(ok);
            listContainer.addView(guide);
            listContainer.addView(Ui.spacer(this, 8));
        }

        // 再按「同一网站」归组。
        // 以前是一个账号一条，同一个网站存三个账号就在列表里躺三条，
        // 找起来还得自己认标题。现在同站的合成一张卡，卡上标「3 个账号」，
        // 点进去看全部 —— 和浏览器密码本一个逻辑。
        List<Object> items = groupEntries(filtered);

        for (Object item : items) {
            if (item instanceof GroupItem) {
                listContainer.addView(buildGroupRow((GroupItem) item));
            } else {
                listContainer.addView(buildRow((Entry) item, q));
            }
            View gap = new View(this);
            gap.setLayoutParams(new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(this, 8)));
            listContainer.addView(gap);
        }

        // 数量：不搜索时报总数（不报卡片数，否则用户会以为记录丢了）；
        // 搜索时报「命中 / 总数」，免得用户以为没命中的记录丢了
        TextView countView = findViewById(android.R.id.text1);
        if (countView != null) {
            countView.setText(q.isEmpty()
                ? all.size() + " 条密码"
                : filtered.size() + " / " + all.size() + " 条密码");
        }

        if (items.isEmpty()) {
            emptyView.setVisibility(View.VISIBLE);
            emptyView.setText(all.isEmpty()
                ? "还没有密码。点下面的按钮加第一条。"
                : "没有匹配「" + q + "」的条目，点这里清除搜索");
            emptyView.setOnClickListener(v -> { if (searchInput != null) searchInput.setText(""); });
            Ui.asButton(emptyView, "清除搜索");
        } else {
            emptyView.setVisibility(View.GONE);
        }
    }

    /**
     * 把条目按网站归组，保持原有顺序。
     *
     * 规则：
     *   - 只归组「登录」类，且必须有能认出的域名
     *   - 同一域名下 2 条以上才合成一组，单条原样显示
     *   - 标题也参与：网址认不出但标题一样的，明显是同一个站
     *
     * 返回的列表里，GroupItem 表示一组，Entry 表示单独一条。
     */
    private List<Object> groupEntries(List<Entry> entries) {
        List<Object> out = new ArrayList<>();
        // 组 key -> 组内条目，用 LinkedHashMap 保序
        java.util.LinkedHashMap<String, List<Entry>> groups = new java.util.LinkedHashMap<>();
        // 每个条目对应的组 key，没归组的是 null
        java.util.IdentityHashMap<Entry, String> keyOf = new java.util.IdentityHashMap<>();

        for (Entry e : entries) {
            String key = groupKey(e);
            if (key == null) continue;
            List<Entry> g = groups.get(key);
            if (g == null) {
                g = new ArrayList<>();
                groups.put(key, g);
            }
            g.add(e);
            keyOf.put(e, key);
        }

        // 只保留 2 条以上的组
        java.util.Set<String> multi = new java.util.HashSet<>();
        for (java.util.Map.Entry<String, List<Entry>> en : groups.entrySet()) {
            if (en.getValue().size() >= 2) multi.add(en.getKey());
        }

        java.util.Set<String> emitted = new java.util.HashSet<>();
        for (Entry e : entries) {
            String key = keyOf.get(e);
            if (key == null || !multi.contains(key)) {
                out.add(e);
                continue;
            }
            // 一组只在第一次遇到时输出一次
            if (emitted.add(key)) {
                out.add(new GroupItem(key, groups.get(key)));
            }
        }
        return out;
    }

    /** 算出归组用的 key，算不出来返回 null（不归组） */
    private String groupKey(Entry e) {
        // 银行卡、笔记、身份这类不归组 —— 一张卡、一篇笔记就是一条，
        // 没有"同一网站多个账号"的概念。
        //
        // 但自定义字段（宝宝建的 API / 工作 / 私人…）本质还是登录账号，
        // 要归组。以前这里写死只认 TYPE_LOGIN，自定义字段的记录
        // 在列表里永远散落着，聚不起来。
        if (e.type == Entry.TYPE_CARD || e.type == Entry.TYPE_NOTE
                || e.type == Entry.TYPE_IDENTITY) {
            return null;
        }

        // 优先用域名
        for (String u : e.urls) {
            if (u == null) continue;
            String d = com.kemi.vault.util.DomainUtil.rootDomain(u);
            if (!d.isEmpty()) return "d:" + d;
        }
        // 没网址就退回标题（标题一样的明显是同一个站）
        String t = e.title == null ? "" : e.title.trim();
        if (!t.isEmpty()) return "t:" + t.toLowerCase(java.util.Locale.ROOT);
        return null;
    }

    /**
     * 同站多账号的卡片。
     *
     * 卡面显示站名 + 「N 个账号」，右边一个展开箭头。
     * 点一下就地展开，把每个账号列出来，各带一个复制按钮。
     */
    private View buildGroupRow(final GroupItem item) {
        final List<Entry> group = item.entries;
        final Entry first = group.get(0);

        LinearLayout wrap = Ui.column(this);
        wrap.setBackground(Ui.cardStardust(this));

        // ---- 头部（可点，展开/收起）----
        LinearLayout head = Ui.row(this);
        int p = Ui.dp(this, 14);
        head.setPadding(p, p, p, Ui.dp(this, 10));
        Ui.pressable(head);

        String gFieldId = com.kemi.vault.data.FieldStore.idOfType(this, first.type);
        String gFieldName = typeNames.containsKey(first.type) ? typeNames.get(first.type) : "未分类";
        String gMark = fieldMark(gFieldName);
        TextView badge = Ui.text(this, gMark, fieldMarkSize(gMark), badgeTextColor(fieldColor(gFieldId, gFieldName)));
        badge.setContentDescription(gFieldName);
        badge.setGravity(Gravity.CENTER);
        badge.setBackground(Ui.roundRect(fieldColor(gFieldId, gFieldName), 10, this));
        int bs = Ui.dp(this, 42);
        head.addView(badge, new LinearLayout.LayoutParams(bs, bs));
        head.addView(Ui.hspacer(this, 12));

        LinearLayout mid = Ui.column(this);
        TextView t = Ui.text(this, first.title.isEmpty() ? "(未命名)" : first.title, 16f, Ui.TEXT);
        t.setSingleLine(true);
        t.setEllipsize(android.text.TextUtils.TruncateAt.END);
        mid.addView(t);

        // 副标题：显示所有账号名，一眼看出是哪几个
        StringBuilder sb = new StringBuilder();
        int shownWho = 0;
        for (Entry e : group) {
            if (shownWho >= 2) break; // U18：只显示前 2 个 + 等 N 个
            String who = !e.username.isEmpty() ? e.username
                    : (!e.email.isEmpty() ? e.email
                    : (!e.phone.isEmpty() ? e.phone : ""));
            if (who.isEmpty()) continue;
            if (sb.length() > 0) sb.append(" · ");
            sb.append(who);
            shownWho++;
        }
        if (group.size() > shownWho && sb.length() > 0) sb.append(" 等 ").append(group.size()).append(" 个");
        if (sb.length() == 0) sb.append(group.size()).append(" 个账号");
        TextView sub = Ui.text(this, sb.toString(), 13f, Ui.TEXT_DIM);
        sub.setSingleLine(true);
        sub.setEllipsize(android.text.TextUtils.TruncateAt.END);
        sub.setPadding(0, Ui.dp(this, 3), 0, 0);
        mid.addView(sub);
        head.addView(mid, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        // 右边：账号数 + 箭头
        TextView num = Ui.text(this, group.size() + " 个", 12f, Ui.ACCENT);
        num.setPadding(Ui.dp(this, 8), 0, Ui.dp(this, 6), 0);
        head.addView(num);
        final TextView arrow = Ui.text(this, "▾", 13f, Ui.TEXT_DIM);
        head.addView(arrow);

        wrap.addView(head);

        // ---- 展开区 ----
        final LinearLayout body = Ui.column(this);
        int hp = Ui.dp(this, 14);
        body.setPadding(hp, 0, hp, Ui.dp(this, 10));
        body.setVisibility(View.GONE);

        for (final Entry e : group) {
            LinearLayout line = Ui.row(this);
            line.setPadding(0, Ui.dp(this, 9), 0, Ui.dp(this, 9));
            Ui.pressable(line);

            LinearLayout info = Ui.column(this);
            String who = !e.username.isEmpty() ? e.username
                    : (!e.email.isEmpty() ? e.email
                    : (!e.phone.isEmpty() ? e.phone : "(无账号)"));
            TextView w = Ui.text(this, who, 14f, Ui.TEXT);
            w.setSingleLine(true);
            w.setEllipsize(android.text.TextUtils.TruncateAt.END);
            info.addView(w);
            line.addView(info, new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            LinearLayout rowBtns = Ui.row(this);
            rowBtns.setGravity(Gravity.CENTER_VERTICAL);

            TextView cp = Ui.text(this, "复制", 13f, Ui.ACCENT);
            cp.setPadding(Ui.dp(this, 14), Ui.dp(this, 10), Ui.dp(this, 14), Ui.dp(this, 10));
            cp.setBackground(Ui.roundRectStroke(0x1FFFFFFF, 8, 0x40FFFFFF, 1, this));
            Ui.pressable(cp); cp.setMinHeight(Ui.dp(this,48)); cp.setMinWidth(Ui.dp(this,48)); cp.setGravity(Gravity.CENTER); Ui.asButton(cp, "复制密码");
            cp.setOnClickListener(v -> copyPassword(e));
            rowBtns.addView(cp);

            TextView d = Ui.text(this, "删除", 13f, Ui.DANGER);
            d.setPadding(Ui.dp(this, 14), Ui.dp(this, 10), Ui.dp(this, 14), Ui.dp(this, 10));
            d.setBackground(Ui.roundRectStroke(0x00000000, 8, 0xFF4A3038, 1, this));
            Ui.pressable(d); d.setMinHeight(Ui.dp(this,48)); d.setMinWidth(Ui.dp(this,48)); d.setGravity(Gravity.CENTER); Ui.asButton(d, "删除这条");
            d.setOnClickListener(v -> confirmDelete(e, group));
            LinearLayout.LayoutParams dlp2 = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            dlp2.leftMargin = Ui.dp(this, 12);
            rowBtns.addView(d, dlp2);

            line.addView(rowBtns);

            // 点这一行进详情
            line.setOnClickListener(v -> openEntry(e));

            body.addView(line);

            // 细分割线
            View div = new View(this);
            div.setBackgroundColor(Ui.DIVIDER);
            body.addView(div, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(this, 1)));
        }

        wrap.addView(body);

        // 展开状态按组 key 记在 Activity 里，列表刷新（搜索、删条目）后不塌
        final boolean[] open = {expandedGroups.contains(item.key)};
        body.setVisibility(open[0] ? View.VISIBLE : View.GONE);
        arrow.setText(open[0] ? "▴" : "▾");
        Ui.asButton(head, first.title + "，" + group.size() + " 个账号，" + (open[0] ? "已展开" : "已收起"));
        head.setOnClickListener(v -> {
            open[0] = !open[0];
            head.setContentDescription(first.title + "，" + group.size() + " 个账号，" + (open[0] ? "已展开" : "已收起"));
            if (open[0]) expandedGroups.add(item.key);
            else expandedGroups.remove(item.key);
            body.setVisibility(open[0] ? View.VISIBLE : View.GONE);
            arrow.setText(open[0] ? "▴" : "▾");
        });

        return wrap;
    }

    /**
     * 搜索匹配范围：标题、账号、邮箱、手机、网址、备注、自定义字段。
     *
     * 备注一直是覆盖的 —— 在备注里写「申请 API 用」，搜 API 就能搜到。
     * 这次补上了手机号和自定义字段，之前漏了。
     */
    private boolean matches(Entry e, String q) {
        if (e.title != null && e.title.toLowerCase(java.util.Locale.ROOT).contains(q)) return true;
        if (e.username != null && e.username.toLowerCase(java.util.Locale.ROOT).contains(q)) return true;
        if (e.email != null && e.email.toLowerCase(java.util.Locale.ROOT).contains(q)) return true;
        if (e.phone != null && e.phone.toLowerCase(java.util.Locale.ROOT).contains(q)) return true;
        if (e.notes != null && e.notes.toLowerCase(java.util.Locale.ROOT).contains(q)) return true;
        for (String u : e.urls) {
            if (u != null && u.toLowerCase(java.util.Locale.ROOT).contains(q)) return true;
        }
        // 自定义字段（键和值都搜）
        if (e.custom != null) {
            for (java.util.Map.Entry<String, String> en : e.custom.entrySet()) {
                if (en.getKey() != null && en.getKey().toLowerCase(java.util.Locale.ROOT).contains(q)) return true;
                if (en.getValue() != null && en.getValue().toLowerCase(java.util.Locale.ROOT).contains(q)) return true;
            }
        }
        return false;
    }

    private View buildRow(Entry e) {
        return buildRow(e, null);
    }

    private View buildRow(Entry e, String query) {
        LinearLayout row = Ui.row(this);
        row.setBackground(Ui.cardStardust(this));
        int p = Ui.dp(this, 14);
        row.setPadding(p, p, p, p);

        // 左侧色标：显示字段名的第一个字，颜色按字段区分
        String fieldId = com.kemi.vault.data.FieldStore.idOfType(this, e.type);
        String fieldName = typeNames.containsKey(e.type) ? typeNames.get(e.type) : "未分类";
        int color = fieldColor(fieldId, fieldName);
        String mark = fieldMark(fieldName);

        TextView badge = Ui.text(this, mark, fieldMarkSize(mark), badgeTextColor(color));
        badge.setContentDescription(fieldName);
        badge.setGravity(Gravity.CENTER);
        badge.setBackground(Ui.roundRect(color, 10, this));
        int bs = Ui.dp(this, 42);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(bs, bs);
        row.addView(badge, blp);

        row.addView(Ui.hspacer(this, 12));

        LinearLayout mid = Ui.column(this);
        TextView t = Ui.text(this, e.title.isEmpty() ? "(未命名)" : e.title, 16f, Ui.TEXT);
        t.setSingleLine(true);
        t.setEllipsize(android.text.TextUtils.TruncateAt.END);
        mid.addView(t);

        String sub = e.subtitleFor(query);
        if (!sub.isEmpty() && (query == null || query.isEmpty())) sub = fieldName + " · " + sub;
        if (!sub.isEmpty()) {
            TextView s = Ui.text(this, sub, 13f, Ui.TEXT_DIM);
            s.setSingleLine(true);
            s.setEllipsize(android.text.TextUtils.TruncateAt.END);
            s.setPadding(0, Ui.dp(this, 3), 0, 0);
            mid.addView(s);
        }
        row.addView(mid, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        // 右侧：复制 + 删除
        TextView copyBtn = Ui.text(this, "复制", 13f, Ui.ACCENT);
        copyBtn.setPadding(Ui.dp(this, 14), Ui.dp(this, 10), Ui.dp(this, 14), Ui.dp(this, 10));
        copyBtn.setBackground(Ui.roundRectStroke(0x1FFFFFFF, 8, 0x40FFFFFF, 1, this));
        Ui.pressable(copyBtn); copyBtn.setMinHeight(Ui.dp(this,48)); copyBtn.setMinWidth(Ui.dp(this,48)); copyBtn.setGravity(Gravity.CENTER); Ui.asButton(copyBtn, "复制密码");
        copyBtn.setOnClickListener(v -> copyPassword(e));

        LinearLayout btns = Ui.row(this);
        btns.setGravity(Gravity.CENTER_VERTICAL);
        btns.addView(copyBtn);

        TextView delBtn = Ui.text(this, "删除", 13f, Ui.DANGER);
        delBtn.setPadding(Ui.dp(this, 14), Ui.dp(this, 10), Ui.dp(this, 14), Ui.dp(this, 10));
        delBtn.setBackground(Ui.roundRectStroke(0x00000000, 8, 0xFF4A3038, 1, this));
        Ui.pressable(delBtn); delBtn.setMinHeight(Ui.dp(this,48)); delBtn.setMinWidth(Ui.dp(this,48)); delBtn.setGravity(Gravity.CENTER); Ui.asButton(delBtn, "删除这条");
        delBtn.setOnClickListener(v -> confirmDelete(e, null));
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        dlp.leftMargin = Ui.dp(this, 12);
        btns.addView(delBtn, dlp);

        row.addView(btns);

        Ui.pressable(row);
        row.setOnClickListener(v -> {
            Intent i = new Intent(this, DetailActivity.class);
            i.putExtra("entryId", e.id);
            startActivity(i);
        });
        // X04：长按复制账号
        row.setOnLongClickListener(v -> {
            String who = !e.username.isEmpty() ? e.username : e.email;
            if (who.isEmpty()) return false;
            com.kemi.vault.util.ClipboardUtil.copy(this, "账号", who);
            Toast.makeText(this, "已复制「" + e.title + "」的账号", Toast.LENGTH_SHORT).show();
            return true;
        });

        return row;
    }

    /**
     * 删除一条记录，删之前先问。
     *
     * 记录里存着密码，删了没处找回来，所以必须确认一次 —— 但不是那种
     * 「确定要删除吗」的敷衍弹窗，而是把要删的东西名字说出来，
     * 用户一眼能看出点错了没有。
     *
     * group 不为空表示这条在某个分组里，删完如果分组剩不到 2 条，
     * 那个分组自然解散（下次刷新会当成单条显示）。
     */
    private void confirmDelete(final Entry e, final List<Entry> group) {
        String who = !e.username.isEmpty() ? e.username
                : (!e.email.isEmpty() ? e.email
                : (!e.phone.isEmpty() ? e.phone : ""));

        String msg = "「" + (e.title.isEmpty() ? "(未命名)" : e.title) + "」";
        if (!who.isEmpty()) msg += " / " + who;
        msg += "\n\n删掉之后这条密码就没了，找不回来。";

        android.app.AlertDialog delDlg = Ui.showSecure(new AlertDialog.Builder(this, Ui.dialogTheme(this))
            .setTitle("删除这条？")
            .setMessage(msg)
            .setNegativeButton("取消", null)
            .setPositiveButton("删除", (d, w) -> {
                if (vault != null && vault.delete(e.id)) {
                    lastDeleted = e;
                    lastFingerprint = "";
                    com.kemi.vault.data.VaultSaver.saveAsync(this, vault,
                        new com.kemi.vault.data.VaultSaver.Done() {
                            @Override public void onSaved() {
                                showUndoBar(e);
                                refreshList();
                            }
                            @Override public void onError(String msg) {
                                Toast.makeText(MainActivity.this, "删除后保存失败：" + msg,
                                        Toast.LENGTH_LONG).show();
                                refreshList();
                            }
                        });
                } else {
                    Toast.makeText(this, "删除失败，没删掉，再试一次", Toast.LENGTH_SHORT).show();
                }
            })
            .create());
        android.widget.Button pos = delDlg.getButton(android.app.AlertDialog.BUTTON_POSITIVE);
        if (pos != null) pos.setTextColor(Ui.DANGER);
    }

    /** X03：删除后 5 秒撤销条 */
    private void showUndoBar(final Entry e) {
        if (undoBar == null) return;
        undoBar.removeAllViews();
        TextView msg = Ui.text(this, "已删除「" + e.title + "」", 14f, Color.WHITE);
        undoBar.addView(msg, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView undo = Ui.pill(this, "撤销", Color.WHITE, 0x33FFFFFF);
        undo.setOnClickListener(v -> {
            if (vault != null && lastDeleted != null) {
                vault.restoreEntry(lastDeleted);
                lastDeleted = null;
                lastFingerprint = "";
                com.kemi.vault.data.VaultSaver.saveAsync(this, vault, null);
                refreshList();
            }
            undoBar.setVisibility(View.GONE);
        });
        undoBar.addView(undo);
        undoBar.setVisibility(View.VISIBLE);
        undoBar.postDelayed(() -> undoBar.setVisibility(View.GONE), 5000);
    }

    /** 打开某条记录的详情页 */
    private void openEntry(Entry e) {
        Intent i = new Intent(this, DetailActivity.class);
        i.putExtra("entryId", e.id);
        startActivity(i);
    }

    /**
     * 字段对应的色标。
     *
     * 内置四个固定色（登录紫/银行卡黄/笔记绿/身份蓝），
     * 自定义字段按名字散列到一组预设色里，保证同一个字段每次颜色一样。
     */
    /**
     * 字段徽章上显示的字。
     *
     * 原来一律取首字，结果「APP」「API」都是 A，光看图标分不出来。
     * 取前两位也不行 —— APP 和 API 前两个字母都是 AP。
     *
     * 所以按内容分开处理：
     *   - 短英文/数字（≤4 个字符，比如 APP / API / VPN / 2FA）整个显示
     *   - 中文取前两字（「登录」「银行卡」），中文两个字就够认了
     *   - 更长的取前两字
     * 字号由调用方按字数缩，4 个字也能塞进 38dp 的方块。
     */
    private String fieldMark(String name) {
        if (name == null || name.isEmpty()) return "?";

        boolean ascii = true;
        for (int i = 0; i < name.length(); i++) {
            char ch = name.charAt(i);
            if (ch > 0x7F) { ascii = false; break; }
        }
        if (ascii && name.length() <= 4) return name;
        if (name.length() == 1) return name;
        return name.substring(0, 2);
    }

    /** 徽章字号随字数缩，别顶到方块边上 */
    private float fieldMarkSize(String mark) {
        switch (mark.length()) {
            case 1:  return 15f;
            case 2:  return 12f;
            case 3:  return 11f;
            default: return 10f; // U06 下限 10sp
        }
    }

    /** U06：亮底深字、深底白字，按亮度自动选 */
    private int badgeTextColor(int bg) {
        double lum = (0.299 * Color.red(bg) + 0.587 * Color.green(bg) + 0.114 * Color.blue(bg)) / 255.0;
        return lum > 0.55 ? Ui.TEXT : Color.WHITE;
    }

    private int fieldColor(String fieldId, String name) {
        switch (fieldId) {
            case com.kemi.vault.data.FieldStore.ID_LOGIN:    return Ui.ACCENT;
            case com.kemi.vault.data.FieldStore.ID_CARD:     return 0xFFF5A524;
            case com.kemi.vault.data.FieldStore.ID_NOTE:     return 0xFF30A46C;
            case com.kemi.vault.data.FieldStore.ID_IDENTITY: return 0xFF3E9EFF;
            default: break;
        }
        int[] palette = {
            0xFFE5484D, 0xFF9E6BFF, 0xFF13A8A8, 0xFFE86DB0,
            0xFF7C6BF5, 0xFFF5A524, 0xFF30A46C, 0xFF3E9EFF
        };
        int h = name == null ? 0 : name.hashCode();
        int idx = Math.abs(h) % palette.length;
        return palette[idx];
    }

    private void copyPassword(Entry e) {
        if (e.password == null || e.password.isEmpty()) {
            Toast.makeText(this, "这条没有密码", Toast.LENGTH_SHORT).show();
            return;
        }
        // 统一走 ClipboardUtil：到期时比对内容，还是这份才清，
        // 不会误清用户后来复制的东西（以前这里注释这么写、代码却无条件清）
        com.kemi.vault.util.ClipboardUtil.copy(this, "密码", e.password);
        String who = !e.username.isEmpty() ? e.username : e.email;
        String clearNote = Prefs.isClipboardClearEnabled(this)
                ? "，" + Prefs.getClipboardClearSeconds(this) + " 秒后自动清空" : "";
        Toast.makeText(this, "已复制「" + e.title + (who.isEmpty() ? "" : "/" + who) + "」的密码" + clearNote,
                Toast.LENGTH_SHORT).show();
    }

    @Override
    public void onBackPressed() {
        moveTaskToBack(true);
    }
}
