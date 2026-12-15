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
    private View searchClear;
    private LinearLayout emptyView;
    private TextView emptyTitle;
    private TextView emptyGuide;
    private TextView emptyButton;
    /** 搜索防抖 */
    private android.os.Handler searchHandler;
    private Runnable searchPending;
    /** 已展开的分组 key，列表刷新后保持展开状态（以前一刷新就塌回去） */
    private final java.util.Set<String> expandedGroups = new java.util.HashSet<>();
    private String filterCategoryId = null; // F1/v3 分类筛选（库内分类 id），null=全部
    /** 顶栏 ⋯ 钮（1.8.7 C1：回收站/导入收进弹层，红点标数量） */
    private Ui.OverflowButton overflowBtn;
    /** 分类行右端固定排序钮（1.8.7 C2-1，移出横滚区） */
    private Ui.SortButton sortBtn;
    /** 凹槽双页底栏（1.8.7 C4，与设置页共用组件） */
    private NotchNavBar navBar;
    private LinearLayout.LayoutParams emptyLpRef;
    private android.widget.FrameLayout.LayoutParams undoLpRef;
    private LinearLayout chipsBox;
    private android.widget.HorizontalScrollView chipScroll;
    private android.widget.FrameLayout frameBox;
    private LinearLayout undoBar;
    private Entry lastDeleted;
    /** 撤销条自动隐藏计时，连删时先撤旧计时免得新条被提前藏 */
    private Runnable undoHide;
    private String lastFingerprint = "";
    private ScrollView listScroll;
    /** 搜索播报防抖（REVIEW-181）：结果稳定 500ms 后再播 */
    private Runnable announcePending;
    /** buildUi 时的壁纸套系，换套系返回时整页重建（星V6） */
    private int builtWallpaper = -1;
    /** 搜索/切分类后回顶（星I10 语义：新结果集不保旧偏移） */
    private boolean resetScrollOnNextRefresh = false;

    /**
     * 进程内界面状态 holder（星I3/N10）：旋转/重建恢复搜索词、
     * 筛选、滚动、展开组、撤销条（只存 id+标题，不存 Entry
     * 明文，星P8）。不进 Bundle——Bundle 会落盘/进系统备份
     * 通道，搜索词不该明文残留。进程被杀则 holder 一起没，
     * 库也已锁，恢复本来就走不到。
     */
    private static final class UiState {
        String query = "";
        String filterCategoryId;
        java.util.Set<String> expanded = new java.util.HashSet<>();
        int scrollY;
        String lastDeletedId;
        String lastDeletedTitle;
    }
    private static UiState uiState;

    /** 锁库清 holder（REVIEW-182）：搜索词/撤销标题不跨锁定残留 */
    public static void clearUiStateOnLock() {
        uiState = null;
    }
    /** 列表入场 stagger 只播首次进入/解锁后，搜索重建不播 */
    private boolean listStaggerPending = true;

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
        UiState restore = savedInstanceState != null ? uiState : null;
        if (restore != null) {
            expandedGroups.addAll(restore.expanded);
            filterCategoryId = restore.filterCategoryId;
        }
        buildUi();
        if (restore != null && searchInput != null) {
            searchInput.setText(restore.query);
            searchInput.setSelection(restore.query.length());
        }
        refreshList();
        if (restore != null) {
            if (listScroll != null && restore.scrollY > 0) {
                final int y = restore.scrollY;
                listScroll.post(() -> listScroll.scrollTo(0, y));
            }
            // 撤销条恢复：按 id 查回收站，还在就重显（星I3）
            if (restore.lastDeletedId != null) {
                for (Entry t : vault.trashEntries()) {
                    if (restore.lastDeletedId.equals(t.id)) {
                        lastDeleted = t;
                        showUndoBar(t);
                        break;
                    }
                }
            }
        }
    }

    @Override protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        // 星N10：搜索词/展开组不进 Bundle，存进程内 holder
        UiState st = new UiState();
        st.query = searchInput == null ? ""
                : searchInput.getText().toString();
        st.filterCategoryId = filterCategoryId;
        st.expanded = new java.util.HashSet<>(expandedGroups);
        st.scrollY = listScroll == null ? 0 : listScroll.getScrollY();
        if (lastDeleted != null) {
            st.lastDeletedId = lastDeleted.id;
            st.lastDeletedTitle = lastDeleted.title;
        }
        uiState = st;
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
        // 星V6：壁纸套系变了整页重建，强调色（主按钮渐变/
        // 复制钮/置顶标/chip）随新套系刷新；只重铺背景会
        // 留旧套系强调色到列表内容变化为止。搜索词/筛选/
        // 滚动/展开组/撤销条在重建前后保住。
        if (builtWallpaper >= 0
                && builtWallpaper != Wallpaper.current(this)) {
            rebuildForWallpaper();
        } else {
            if (root != null) {
                Wallpaper.applyCurrent(root, this);
            }
            rebuildChips();
            refreshList();
        }
        // 从设置页回来：底栏面团从右滑回左（共享进度出发，
        // 连点反向不跳帧）；内容淡入 160ms。判据看共享
        // 进度不看实例镜像（复核 B1）；无条件 syncTo(0)，
        // 已到位时内部只清理落位，从详情等页回来不误播
        if (navBar != null) {
            if (navBar.needsSyncTo(0)) {
                Motion.fadeIn(root, NavGeometry.REDUCED_FADE_MS);
            }
            navBar.syncTo(0);
        }
        maybePromptPending();
        maybeRemindBackup();
    }

    /**
     * 备份主动提醒（1.8.8 BUG-4）：距上次加密导出超 30 天
     * （或从没导出过且库里有条目）进主界面轻提示一次，
     * 7 天内不重复（判定/节流见 LockPolicy.backupReminderDue）。
     * 只提示不弹窗、不改样式体系，去设置页导出。
     */
    private void maybeRemindBackup() {
        if (vault == null) return;
        long now = System.currentTimeMillis();
        long lastExp = com.kemi.vault.Prefs.getLastExportAt(this);
        if (!com.kemi.vault.util.LockPolicy.backupReminderDue(
                lastExp, vault.entries().size(),
                com.kemi.vault.Prefs.getLastBackupRemindAt(this), now)) {
            return;
        }
        com.kemi.vault.Prefs.setLastBackupRemindAt(this, now);
        String msg = lastExp <= 0
                ? "还没导出过加密备份，建议去设置里备份一次"
                : "上次导出备份是 " + ((now - lastExp) / 86400000L)
                        + " 天前，建议去设置里再备份一次";
        Toast.makeText(this, msg, Toast.LENGTH_LONG).show();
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

    /** 换壁纸返回：保状态整页重建（星V6） */
    private void rebuildForWallpaper() {
        String query = searchInput == null ? ""
                : searchInput.getText().toString();
        int keepY = listScroll == null ? 0 : listScroll.getScrollY();
        Entry keepDeleted = lastDeleted;
        buildUi();
        if (searchInput != null && !query.isEmpty()) {
            // setText 触发搜索防抖，稍后还会 refresh 一次，
            // 指纹相同会跳过；先清指纹让下面这次必刷
            searchInput.setText(query);
            searchInput.setSelection(query.length());
        }
        lastFingerprint = "";
        refreshList();
        if (listScroll != null && keepY > 0) {
            final int y = keepY;
            listScroll.post(() -> listScroll.scrollTo(0, y));
        }
        if (keepDeleted != null) showUndoBar(keepDeleted);
    }

    private void buildUi() {
        builtWallpaper = Wallpaper.current(this);
        root = Ui.column(this);
        root.setBackground(com.kemi.vault.ui.Wallpaper.create(this, com.kemi.vault.ui.Wallpaper.current(this)));

        // ---- 顶栏 + 搜索收成一块深玻璃大面板（1.8.7 C1-1）----
        int pad = Ui.dp(this, 18);
        LinearLayout topColumn = Ui.column(this);

        LinearLayout topBar = Ui.row(this);
        topBar.setPadding(pad, Ui.dp(this, 14), pad, Ui.dp(this, 6));
        TextView title = Ui.labelOnBg(this, "可密", Ui.T_APP_TITLE);
        title.setSingleLine(true);
        topBar.addView(title);
        TextView count = Ui.text(this, "", Ui.T_CAPTION, 0xE6FFFFFF); // 1.9.2 计数 80%→90% 白（去 scrim 配套）
        count.setTypeface(count.getTypeface(), android.graphics.Typeface.BOLD);
        count.setSingleLine(true);
        count.setEllipsize(android.text.TextUtils.TruncateAt.END);
        count.setPadding(Ui.dp(this, 8), 0, 0, Ui.dp(this, 2));
        // C1-2：count id 必须保住，refreshList 靠它取视图
        count.setId(android.R.id.text1);
        // 大字体：计数占满剩余宽并省略，⋯ 钮不被挤出面板
        topBar.addView(count, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        // ⋯ 弹层只放回收站/导入（C1-4，设置已是底栏一级入口）
        overflowBtn = new Ui.OverflowButton(this);
        Ui.pressable(overflowBtn);
        overflowBtn.setOnClickListener(v -> showOverflowMenu());
        topBar.addView(overflowBtn);
        updateTrashBtn();
        topColumn.addView(topBar);

        // ---- 搜索：深玻璃胶囊（C1-3 高 40；1.9.2 白纱
        // 底 9%→5%、白 16% 描边、hint 纯白，去 scrim 配套）----
        LinearLayout searchBox = Ui.row(this);
        searchBox.setPadding(pad, Ui.dp(this, 2), pad, Ui.dp(this, 14));
        searchInput = Ui.input(this, "搜索名称、账号、网址");
        searchInput.setContentDescription("搜索名称、账号、网址");
        searchInput.setSingleLine(true);
        searchInput.setTextColor(0xFFFFFFFF);
        // 1.9.2 hint 纯白（白纱 5% 叠顶栏 62/52 复算过线）
        searchInput.setHintTextColor(0xFFFFFFFF);
        // 视觉胶囊高 40、触控高 48（InsetDrawable 上下各留 4）
        searchInput.setBackground(new android.graphics.drawable.InsetDrawable(
                Ui.roundRectStroke(0x0DFFFFFF, Ui.R_PILL, 0x29FFFFFF, 1, this),
                0, Ui.dp(this, 4), 0, Ui.dp(this, 4)));
        searchInput.setMinHeight(Ui.dp(this, 48));
        searchInput.setPadding(Ui.dp(this, 16), 0, Ui.dp(this, 8), 0);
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
                // 星I10：搜索是新结果集，刷新回顶不保旧偏移
                resetScrollOnNextRefresh = true;
                searchPending = () -> refreshList();
                searchHandler.postDelayed(searchPending, 200);
            }
            @Override public void afterTextChanged(Editable s) {}
        });
        searchBox.addView(searchInput, new LinearLayout.LayoutParams(
                0, Ui.dp(this, 48), 1f));
        // 清空按钮：与胶囊同行（C1-3），触控 48dp
        searchClear = Ui.iconButton(this, Ui.IconView.CLOSE,
                Ui.TEXT_ON_BG_DIM, "清除搜索",
                Ui.roundRectStroke(Ui.CHIP_GLASS, Ui.R_PILL,
                        Ui.GLASS_LINE_DARK, 1, this));
        searchClear.setVisibility(View.GONE);
        searchClear.setOnClickListener(v -> searchInput.setText(""));
        searchBox.addView(searchClear);
        topColumn.addView(searchBox);

        android.widget.FrameLayout topPanel = Ui.glassPanel(this, topColumn, false, true);
        LinearLayout.LayoutParams topLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        topLp.setMargins(Ui.dp(this, 12), Ui.dp(this, 8), Ui.dp(this, 12), Ui.dp(this, 4));
        root.addView(topPanel, topLp);

        // ---- 分类 chips + 排序钮固定右端（1.8.7 C2-1）----
        LinearLayout chipRow = Ui.row(this);
        chipRow.setPadding(pad, Ui.dp(this, 4), pad, Ui.dp(this, 4));
        chipScroll = new android.widget.HorizontalScrollView(this);
        chipScroll.setHorizontalScrollBarEnabled(false);
        chipsBox = Ui.row(this);
        chipsBox.setPadding(0, 0, Ui.dp(this, 4), 0);
        chipScroll.addView(chipsBox);
        chipRow.addView(chipScroll, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        sortBtn = new Ui.SortButton(this);
        Ui.pressable(sortBtn);
        sortBtn.setOnClickListener(v -> {
            Prefs.setSortMode(this, (Prefs.getSortMode(this) + 1) % 3);
            lastFingerprint = "";
            rebuildChips(); refreshList();
            Motion.crossFade(listContainer, Motion.CHIP_MS);
        });
        LinearLayout.LayoutParams sortLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        sortLp.leftMargin = Ui.dp(this, 12); // C2-3
        chipRow.addView(sortBtn, sortLp);
        root.addView(chipRow);
        rebuildChips();

        // ---- 列表（C5-1 底留白 122dp，随 inset 派生）----
        ScrollView scroll = new ScrollView(this);
        listScroll = scroll;
        scroll.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        listContainer = Ui.column(this);
        listContainer.setPadding(pad, 0, pad,
                Ui.dp(this, NavGeometry.contentBottomPadDp(0)));
        scroll.addView(listContainer);
        root.addView(scroll);

        // 星M6 空状态卡片化：标题+引导+明确按钮（纯 UI）
        TextView[] emptyParts = new TextView[3];
        emptyView = Ui.emptyStateCard(this, emptyParts);
        emptyTitle = emptyParts[0];
        emptyGuide = emptyParts[1];
        emptyButton = emptyParts[2];
        LinearLayout.LayoutParams emptyLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        // C5-2：空卡底边距与列表同口径 122dp，整卡抬到
        // 凹槽底栏（含＋钮凸出）上方，不被浮层压住
        emptyLp.setMargins(pad, Ui.dp(this, 24), pad,
                Ui.dp(this, NavGeometry.contentBottomPadDp(0)));
        emptyLpRef = emptyLp;
        emptyView.setLayoutParams(emptyLp);
        emptyView.setVisibility(View.GONE);
        root.addView(emptyView);

        // 用 FrameLayout 叠起来：列表占满，底栏压在上面
        android.widget.FrameLayout frame = new android.widget.FrameLayout(this);
        frameBox = frame;
        frame.addView(root, new android.widget.FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // ---- 凹槽双页底栏（1.8.7 C4，旧大按钮底栏删除）----
        navBar = new NotchNavBar(this);
        navBar.setListener(new NotchNavBar.Listener() {
            @Override public void onSelect(int side) {
                if (side == 1) {
                    startActivity(new Intent(MainActivity.this,
                            SettingsActivity.class));
                    overridePendingTransition(0, 0);
                }
                // side==0 已在密码本页，不动作
            }
            @Override public void onPlus() {
                startActivity(new Intent(MainActivity.this,
                        EditActivity.class));
            }
        });
        // C5 三处留白随系统栏 inset 同步（底座上移多少、
        // 列表/空卡/撤销条等量上移，只改一处必压住）
        navBar.setInsetListener(insetDp -> {
            int padBottom = Ui.dp(this,
                    NavGeometry.contentBottomPadDp(insetDp));
            if (listContainer != null) {
                listContainer.setPadding(pad, 0, pad, padBottom);
            }
            if (emptyLpRef != null && emptyView != null) {
                emptyLpRef.bottomMargin = padBottom;
                emptyView.setLayoutParams(emptyLpRef);
            }
            if (undoLpRef != null && undoBar != null) {
                undoLpRef.bottomMargin = padBottom + Ui.dp(this, 4);
                undoBar.setLayoutParams(undoLpRef);
            }
        });
        frame.addView(navBar, NotchNavBar.layoutParams(this));

        undoBar = Ui.row(this);
        undoBar.setBackground(new GlassDrawable(this, Ui.UNDO_GLASS_TOP,
                Ui.UNDO_GLASS_BOTTOM, Ui.GLASS_LINE_DARK, Ui.R_UNDO));
        undoBar.setElevation(Ui.dp(this, 6)); // 星M9 浮层层级
        undoBar.setPadding(Ui.dp(this,16), Ui.dp(this,8), Ui.dp(this,8), Ui.dp(this,8));
        undoBar.setVisibility(View.GONE);
        android.widget.FrameLayout.LayoutParams undoLp = new android.widget.FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        undoLp.gravity = Gravity.BOTTOM;
        // C5-3：126dp，比列表高 4dp，压不到＋钮
        undoLp.setMargins(pad, 0, pad,
                Ui.dp(this, NavGeometry.contentBottomPadDp(0) + 4));
        undoLpRef = undoLp;
        frame.addView(undoBar, undoLp);

        setContentView(frame);
        navBar.syncTo(0);

        // ---- 避开系统栏 ----
        // root 只管顶部（躲开状态栏）；底栏自己吃 inset
        // 调底边距（C4-9），不给自绘 View 加 padding。
        Ui.applySystemBarInsets(root);
        Ui.applySystemBarIcons(this);
    }

    /**
     * 二维码传递的接收端：粘贴导入。
     *
     * 可密没有内置扫码（手写解码器不现实），接收流程是：
     * 在新设备上用任意扫码工具扫发送端的码 → 得到 KEMI1: 开头的文字 →
     * 复制下来粘到这里。发送端也可以直接把内容复制成文字发过来。
     */
    private void showPasteImportDialog() {
        showPasteImportDialog(null);
    }

    private void showPasteImportDialog(String prefill) {
        EditText input = Ui.input(this, "粘贴 KEMI1: 开头的内容");
        input.setContentDescription("粘贴导入内容");
        input.setSingleLine(false);
        input.setMinLines(3);
        if (prefill != null) input.setText(prefill);
        LinearLayout box = Ui.column(this);
        int pad = Ui.dp(this, 20);
        box.setPadding(pad, pad, pad, pad);
        box.addView(input);

        android.app.AlertDialog dlg = Ui.showSecure(new AlertDialog.Builder(this, Ui.dialogTheme(this))
            .setTitle("导入一条记录")
            .setView(Ui.dialogScroll(this, box))
            .setPositiveButton("预览", null)
            .setNegativeButton("取消", null)
            .create());
        Ui.keepOpen(dlg, () -> {
                String text = input.getText().toString().trim();
                // v3 接收：decodeFull 带分类定义/墓碑/置顶/包名
                com.kemi.vault.transfer.QrPayload.Decoded d =
                        com.kemi.vault.transfer.QrPayload.decodeFull(text);
                if (d == null || (d.entry == null && d.tombstone == null)) {
                    input.setError("没认出来，确认粘的是 KEMI1: 开头的内容");
                    input.requestFocus();
                    return false;
                }
                if (vault == null) {
                    Toast.makeText(this, "库已锁定，先解锁再导入", Toast.LENGTH_SHORT).show();
                    return false;
                }
                // 星N21：先预览确认再导入，不粘完就直接进库
                showPastePreview(d, text);
                return true;
        });
    }

    /** 粘贴导入预览（星N21）：标题/账号/分类/墓碑摘要，确认才导 */
    private void showPastePreview(
            com.kemi.vault.transfer.QrPayload.Decoded d, String rawText) {
        StringBuilder msg = new StringBuilder();
        Entry e = d.entry;
        if (e != null) {
            msg.append("标题：").append(e.title == null || e.title.isEmpty()
                    ? "(未命名)" : e.title);
            String who = !e.username.isEmpty() ? e.username
                    : !e.email.isEmpty() ? e.email : e.phone;
            if (who != null && !who.isEmpty()) {
                msg.append("\n账号：").append(who);
            }
            if (d.category != null && d.category.name != null
                    && !d.category.name.isEmpty()) {
                msg.append("\n分类：").append(d.category.name);
            }
            if (e.isDeleted()) {
                msg.append("\n这是一条已删除记录的同步信息，导入后按删除判定处理。");
            }
            // 查重提示（原 X13 两段确认并入预览）
            if (!e.isDeleted() && vault.findById(e.id) == null) {
                for (Entry x : vault.entries()) {
                    if (x.title.equals(e.title)
                            && x.username.equals(e.username)
                            && !e.username.isEmpty()) {
                        msg.append("\n\n注意：库里已经有一条「")
                                .append(e.title).append(" / ")
                                .append(e.username).append("」，确认后会再导一条。");
                        break;
                    }
                }
            }
        } else if (d.tombstone != null) {
            msg.append("这是一条删除记录的同步信息，导入后对应条目会被移入回收站/保持删除，不会复活。");
        }
        Ui.showSecure(new AlertDialog.Builder(this, Ui.dialogTheme(this))
            .setTitle("确认导入？")
            .setMessage(msg.toString())
            .setNegativeButton("重来", (dd, w) ->
                    // REVIEW-181 星I1：取消保留粘贴原文，不用重粘
                    showPasteImportDialog(rawText))
            .setPositiveButton("确认导入", (dd, w) -> doPasteImport(d))
            .create());
    }

    private void doPasteImport(com.kemi.vault.transfer.QrPayload.Decoded d) {
            Ui.ensureCategoriesInVault(this, vault);
            // 星语 N5：导入前拍快照，落盘失败退回内存
            final Vault.StateSnapshot beforeImport =
                    vault.snapshotState();
            Entry e = d.entry;
            if (d.category != null) {
                com.kemi.vault.data.Category mapped =
                        vault.importCategory(d.category);
                if (mapped != null && e != null
                        && (e.categoryId == null || e.categoryId.isEmpty()
                            || d.category.id.equals(e.categoryId))) {
                    e.categoryId = mapped.id;
                    e.type = mapped.number;
                }
            }
            final Vault.MergeResult mr;
            if (e != null) {
                java.util.List<Entry> one = new java.util.ArrayList<>();
                one.add(e);
                mr = vault.merge(one);
            } else {
                // 只有墓碑的载荷：走 mergeData 让删除判定生效
                com.kemi.vault.data.VaultData data =
                        new com.kemi.vault.data.VaultData();
                data.tombstones.add(d.tombstone);
                mr = vault.mergeData(data);
            }
            // 分类可能新增/另存，先写回 SP 再落盘，免得保存时 SP 旧定义盖回去
            com.kemi.vault.data.FieldStore.syncFromVault(this, vault);
            final Vault.StateSnapshot afterImport =
                    vault.snapshotState();
            lastFingerprint = "";
            com.kemi.vault.data.VaultSaver.saveAsync(this, vault,
                new com.kemi.vault.data.VaultSaver.Done() {
                    @Override public void onSaved() {
                        String msg = "导入结果：" + mr.describe();
                        if (!mr.skippedTitles.isEmpty()) {
                            msg += "（跳过的是本机更新或已删除的，不会复活）";
                        }
                        Toast.makeText(MainActivity.this, msg,
                                Toast.LENGTH_LONG).show();
                        rebuildChips();
                        refreshList();
                    }
                    @Override public void onError(String msg) {
                        Vault cur = App.get().getVault();
                        boolean rolledBack = cur != null && cur
                                .restoreStateIfUnchanged(
                                        beforeImport, afterImport);
                        if (rolledBack) {
                            com.kemi.vault.data.FieldStore
                                    .syncFromVault(MainActivity.this, cur);
                            lastFingerprint = "";
                            rebuildChips();
                            refreshList();
                            Toast.makeText(MainActivity.this,
                                    "导入没存上，已退回导入前。检查存储空间后重新导入",
                                    Toast.LENGTH_LONG).show();
                        } else {
                            Toast.makeText(MainActivity.this,
                                    "导入没存上，导入内容还留在内存里，请尽快再保存一次",
                                    Toast.LENGTH_LONG).show();
                        }
                    }
                });
    }

    /** 顶栏 ⋯ 红点带回收站数量（1.8.7 C1-5） */
    private void updateTrashBtn() {
        updateTrashBtn(vault == null ? 0 : vault.trashEntries().size());
    }

    private void updateTrashBtn(int n) {
        if (overflowBtn == null) return;
        overflowBtn.setDotCount(n);
        Ui.asButton(overflowBtn, n > 0
                ? "更多操作，回收站 " + n + " 条" : "更多操作");
    }

    /** ⋯ 弹层（C1-4/C1-6）：只放回收站、导入，走玻璃弹层 */
    private void showOverflowMenu() {
        int n = vault == null ? 0 : vault.trashEntries().size();
        String[] items = {
            n > 0 ? "回收站（" + n + " 条）" : "回收站",
            "导入一条记录",
        };
        Ui.showSecure(new AlertDialog.Builder(this, Ui.dialogTheme(this))
            .setTitle("更多操作")
            .setItems(items, (d, which) -> {
                if (which == 0) {
                    startActivity(new Intent(this, TrashActivity.class));
                } else {
                    showPasteImportDialog();
                }
            })
            .create());
    }

    private void rebuildChips() {
        if (chipsBox == null) return;
        // 星I10：重建 chips 不丢横滚位置（分类多时选中项不跳回开头）
        final int chipX = chipScroll == null ? 0 : chipScroll.getScrollX();
        // 星I10：chip/排序钮重建后恢复输入焦点+TalkBack
        // 焦点（按 contentDescription 精确找回；排序钮描述
        // 含当前模式，切模式后按「排序：」前缀找回）
        View focused = getCurrentFocus();
        final String keepChipDesc = focused != null
                && isDescendantOf(focused, chipsBox)
                && focused.getContentDescription() != null
                ? focused.getContentDescription().toString() : null;
        View a11yFocused = findAccessibilityFocused(chipsBox);
        final String keepChipA11yDesc = a11yFocused != null
                && a11yFocused.getContentDescription() != null
                ? a11yFocused.getContentDescription().toString() : null;
        chipsBox.removeAllViews();
        // v3：分类 chip 用库内分类（随备份走的那份），笔记分类不进筛选（沿用旧口径）
        Ui.ensureCategoriesInVault(this, vault);
        addChip("全部", null);
        if (vault != null && vault.isUnlocked()) {
            for (com.kemi.vault.data.Category cat : vault.categories()) {
                if (com.kemi.vault.data.Category.ID_NOTE.equals(cat.id)) continue;
                addChip(cat.name, cat.id);
            }
        }
        // 排序钮已移出横滚区固定右端（C2-1），这里只更新
        // 它的读屏描述（当前模式），视图本身不重建不丢焦点
        String[] sortNames = {"排序：标题", "排序：最近修改", "排序：最近创建"};
        if (sortBtn != null) {
            Ui.asButton(sortBtn, sortNames[Prefs.getSortMode(this) % 3]
                    + "，点按切换；置顶的条目始终排前面");
        }
        updateTrashBtn();
        if (chipScroll != null && chipX > 0) {
            chipScroll.post(() -> chipScroll.scrollTo(chipX, 0));
        }
        if (keepChipDesc != null || keepChipA11yDesc != null) {
            chipsBox.post(() -> {
                if (keepChipDesc != null) {
                    restoreFocusByDesc(chipsBox, keepChipDesc);
                }
                if (keepChipA11yDesc != null) {
                    restoreAccessibilityFocusByDesc(
                            chipsBox, keepChipA11yDesc);
                }
            });
        }
        // 星M1 chip 选中态交叉淡入（160ms，减动效由 Motion 门关）
        Motion.crossFade(chipsBox, Motion.CHIP_MS);
    }

    private void addChip(String name, String categoryId) {
        boolean sel = (filterCategoryId == null && categoryId == null)
                || (filterCategoryId != null && filterCategoryId.equals(categoryId));
        // C2-2：视觉高 32dp、触控 48dp（InsetDrawable 上下
        // 各留 8dp）；选中白 88% 底+白 55% 描边+加粗，去 ✓
        // 前缀（选中双信号=白底+粗体，读屏靠 checkable 态）
        TextView chip = Ui.text(this, name, Ui.T_BODY_S,
                sel ? Ui.TEXT : Ui.TEXT_ON_BG);
        if (sel) {
            chip.setTypeface(chip.getTypeface(),
                    android.graphics.Typeface.BOLD);
        }
        chip.setGravity(Gravity.CENTER);
        chip.setSingleLine(true);
        chip.setPadding(Ui.dp(this, 14), 0, Ui.dp(this, 14), 0);
        chip.setMinHeight(Ui.dp(this, 48));
        chip.setMinWidth(Ui.dp(this, 48));
        android.graphics.drawable.InsetDrawable chipBg =
                new android.graphics.drawable.InsetDrawable(
                        Ui.roundRectStroke(
                                sel ? 0xE0FFFFFF : Ui.CHIP_GLASS,
                                Ui.R_PILL,
                                sel ? 0x8CFFFFFF : 0x47FFFFFF, 1, this),
                        0, Ui.dp(this, 8), 0, Ui.dp(this, 8));
        chip.setBackground(chipBg);
        Ui.pressable(chip);
        Ui.asCheckable(chip, name + (sel ? "，已选中" : ""), sel); // 星A2
        chip.setOnClickListener(v -> { filterCategoryId = categoryId; lastFingerprint = ""; resetScrollOnNextRefresh = true; rebuildChips(); refreshList(); Motion.crossFade(listContainer, Motion.CHIP_MS); });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.rightMargin = Ui.dp(this, 8);
        chipsBox.addView(chip, lp);
    }

    /**
     * 星M1：撤销恢复后让恢复行淡入。按条目 id 精确匹配行
     * tag（buildRow/分组行构建时打），不再子串匹配标题——
     * 空标题/标题互为子串时会淡错行（REVIEW-183-A）。
     * 恢复条目在收起的分组里时行不可见，淡入无可见效果，
     * 静默即可（不展开分组、不打扰）。
     */
    private boolean fadeRowByEntryId(View root, String entryId) {
        if (root == null || entryId == null) return false;
        if (entryId.equals(root.getTag())) {
            Motion.fadeIn(root, Motion.CHIP_MS);
            return true;
        }
        if (root instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) root;
            for (int i = 0; i < g.getChildCount(); i++) {
                if (fadeRowByEntryId(g.getChildAt(i), entryId)) return true;
            }
        }
        return false;
    }

    private static boolean isDescendantOf(View v, ViewGroup parent) {
        View cur = v;
        while (cur != null) {
            if (cur == parent) return true;
            android.view.ViewParent p = cur.getParent();
            cur = p instanceof View ? (View) p : null;
        }
        return false;
    }

    /** 找子树里当前 TalkBack 焦点所在 View（星I10） */
    private static View findAccessibilityFocused(View root) {
        if (root == null) return null;
        if (root.isAccessibilityFocused()) return root;
        if (root instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) root;
            for (int i = 0; i < g.getChildCount(); i++) {
                View hit = findAccessibilityFocused(g.getChildAt(i));
                if (hit != null) return hit;
            }
        }
        return null;
    }

    /**
     * 星I10：按 contentDescription 精确找回并恢复 TalkBack
     * 焦点（ACTION_ACCESSIBILITY_FOCUS）。排序钮描述随模式
     * 变，精确不中时按「排序：」前缀兜底。真机 TalkBack
     * 行为待验（无真机环境，静态口径）。
     */
    private boolean restoreAccessibilityFocusByDesc(View root, String desc) {
        View hit = findFocusTarget(root, desc);
        return hit != null && hit.performAccessibilityAction(
                android.view.accessibility.AccessibilityNodeInfo
                        .ACTION_ACCESSIBILITY_FOCUS, null);
    }

    private static View findByDesc(View root, String desc, boolean prefix) {
        if (root == null) return null;
        CharSequence d = root.getContentDescription();
        if (d != null && (prefix ? d.toString().startsWith(desc)
                : desc.contentEquals(d))) {
            return root;
        }
        if (root instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) root;
            for (int i = 0; i < g.getChildCount(); i++) {
                View hit = findByDesc(g.getChildAt(i), desc, prefix);
                if (hit != null) return hit;
            }
        }
        return null;
    }

    /** 星I10：按 contentDescription 在重建后的列表里找回焦点行 */
    private boolean restoreFocusByDesc(View root, String desc) {
        View hit = findFocusTarget(root, desc);
        return hit != null && hit.isFocusable() && hit.requestFocus();
    }

    /**
     * 焦点找回目标：先精确描述；chip 点选后描述多/少
     * 「，已选中」后缀、排序钮描述含当前模式，两种变化
     * 做兜底匹配，免得焦点恢复在最常用路径上落空。
     */
    private static View findFocusTarget(View root, String desc) {
        View hit = findByDesc(root, desc, false);
        if (hit != null) return hit;
        if (desc.endsWith("，已选中")) {
            hit = findByDesc(root,
                    desc.substring(0, desc.length() - 4), false);
            if (hit != null) return hit;
        } else {
            hit = findByDesc(root, desc + "，已选中", false);
            if (hit != null) return hit;
        }
        if (desc.startsWith("排序：")) {
            return findByDesc(root, "排序：", true);
        }
        return null;
    }

    /**
     * 星P1 列表重建评估（结论：暂不虚拟化）：ScrollView 全量
     * 建 View，条目量级（个人密码库通常几十到一两百条）下
     * 重建成本可接受，且已有 200ms 搜索防抖 + 指纹跳过重建
     * 兜底。立项虚拟化（RecyclerView）条件：条目 >300 条，
     * 或真机实测重建掉帧/搜索卡顿——届时一并评估保存深拷贝
     * （星P2）与分组归组成本。README 同步此口径。
     */
    private void refreshList() {
        if (listContainer == null || vault == null) return;
        String q = searchInput == null ? "" : searchInput.getText().toString().trim().toLowerCase(java.util.Locale.ROOT);
        // P4：指纹没变就跳过全量重建（冷进双刷、返回主页无变化）。
        // v3 指纹纳入：回收站数量、置顶数、分类定义（改名不刷条目
        // updatedAt，只看 size+maxUpdatedAt 会漏刷分类名/chip）。
        // 星P6：一次 allEntries 快照算齐计数/置顶/指纹，
        // 不再连调 entries/trashEntries/entriesSorted/searchEntries
        // （各自拷贝+排序）。本地排序过滤与核心 searchEntries
        // 同口径（entryComparator 置顶优先 + 预拆词 AND）。
        List<Entry> snapshot = vault.allEntries();
        long maxUp = 0;
        long sumUp = 0;
        long entryHash = 0;
        int pinnedCount = 0;
        int liveCount = 0;
        int trashCount = 0;
        for (Entry e : snapshot) {
            maxUp = Math.max(maxUp, e.updatedAt);
            // 建议 5：库里有未来时间戳条目时 maxUp 不动，普通编辑
            // 靠 updatedAt 之和 + 标题/分类哈希感知，指纹不漏刷
            sumUp += e.updatedAt;
            entryHash = entryHash * 31 + (e.title == null ? 0 : e.title.hashCode());
            entryHash = entryHash * 31
                    + (e.categoryId == null ? 0 : e.categoryId.hashCode());
            entryHash = entryHash * 31 + e.type;
            if (e.isDeleted()) trashCount++;
            else {
                liveCount++;
                if (e.pinned) pinnedCount++;
            }
        }
        updateTrashBtn(trashCount);
        StringBuilder catFp = new StringBuilder();
        Ui.ensureCategoriesInVault(this, vault);
        for (com.kemi.vault.data.Category cat : vault.categories()) {
            catFp.append(cat.id).append('=').append(cat.name)
                    .append('#').append(cat.number).append(';');
        }
        String fp = liveCount + "|" + trashCount
                + "|" + pinnedCount + "|" + maxUp + "|" + sumUp
                + "|" + entryHash + "|" + q + "|"
                + filterCategoryId + "|" + Prefs.getSortMode(this)
                + "|" + catFp + "|" + Prefs.isGuideShown(this);
        if (fp.equals(lastFingerprint) && listContainer.getChildCount() > 0) {
            resetScrollOnNextRefresh = false;
            return;
        }
        lastFingerprint = fp;
        // 星I10：全量重建前记滚动位置与焦点行描述，重建后
        // 恢复（返回主页/删改后不跳顶、读屏焦点不丢）。
        // 语义分开：搜索/切分类是新结果集，回顶且不恢复
        // 列表内焦点（深滚偏移留在新结果里看着像空列表）；
        // 排序切换保位置（同集合换序，注：位置对应条目
        // 会变，属取舍留痕）。
        final boolean resetScroll = resetScrollOnNextRefresh;
        resetScrollOnNextRefresh = false;
        final int keepScrollY = resetScroll || listScroll == null
                ? 0 : listScroll.getScrollY();
        View focused = getCurrentFocus();
        final CharSequence keepFocusDesc = resetScroll || focused == null
                || !isDescendantOf(focused, listContainer)
                ? null : focused.getContentDescription();
        View a11yFocused = resetScroll ? null
                : findAccessibilityFocused(listContainer);
        final CharSequence keepA11yDesc = a11yFocused == null
                ? null : a11yFocused.getContentDescription();
        listContainer.removeAllViews();

        List<Entry> all = new ArrayList<>();
        for (Entry e : snapshot) {
            if (!e.isDeleted()) all.add(e);
        }
        java.util.Collections.sort(all,
                Vault.entryComparator(Prefs.getSortMode(this)));
        java.util.List<String> words = Entry.splitQuery(q);
        List<Entry> filtered = new ArrayList<>();
        for (Entry e : all) {
            if (filterCategoryId != null && !filterCategoryId.isEmpty()
                    && !filterCategoryId.equals(e.categoryId)) continue;
            if (!words.isEmpty() && !e.matchesWords(words)) continue;
            filtered.add(e);
        }
        // X22 首次引导卡（可关闭，只出现一次）；
        // C3-1：有数据时不再出现（空库时仍出现）
        if (!Prefs.isGuideShown(this) && q.isEmpty() && all.isEmpty()) {
            LinearLayout guide = Ui.card(this);
            TextView guideTitle = Ui.text(this, "第一次用？三步就顺手了", Ui.T_BUTTON, Ui.TEXT);
            guideTitle.setTypeface(guideTitle.getTypeface(),
                    android.graphics.Typeface.BOLD);
            guide.addView(guideTitle);
            guide.addView(Ui.text(this, "1. 设置里开指纹解锁  2. 系统设置里开可密自动填充  3. 点底栏中间「＋」存第一条", Ui.T_BODY_S, Ui.TEXT_DIM));
            TextView ok = Ui.pill(this, "知道了", Ui.accent(this), 0x1A000000);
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

        if (listScroll != null && (keepScrollY > 0 || resetScroll)) {
            listScroll.post(() -> listScroll.scrollTo(0, keepScrollY));
        }
        if (keepFocusDesc != null && keepFocusDesc.length() > 0) {
            listContainer.post(() -> restoreFocusByDesc(
                    listContainer, keepFocusDesc.toString()));
        }
        if (keepA11yDesc != null && keepA11yDesc.length() > 0) {
            listContainer.post(() -> restoreAccessibilityFocusByDesc(
                    listContainer, keepA11yDesc.toString()));
        }
        if (listStaggerPending) {
            listStaggerPending = false;
            // 等 attach/布局完再播，onCreate 里直接播会在首帧前播完
            if (q.isEmpty()) listContainer.post(() -> Motion.stagger(listContainer));
        }

        // 星A5 + REVIEW-181：搜索/筛选结果播报防抖——连续
        // 输入/切筛选时取消上一条，稳定 500ms 后只播最后结果
        if (announcePending != null) {
            listContainer.removeCallbacks(announcePending);
            announcePending = null;
        }
        if (!q.isEmpty() || filterCategoryId != null) {
            final int n = filtered.size();
            announcePending = () -> listContainer.announceForAccessibility(
                    n == 0 ? "没有匹配的条目" : "找到 " + n + " 条");
            listContainer.postDelayed(announcePending, 500);
        }
        if (items.isEmpty()) {
            boolean wasGone = emptyView.getVisibility() != View.VISIBLE;
            emptyView.setVisibility(View.VISIBLE);
            if (wasGone) Motion.enter(emptyView, Motion.CHIP_MS, 8f);
            if (all.isEmpty()) {
                emptyTitle.setText("还没有密码");
                emptyGuide.setText("把第一条账号存进来，之后找密码、复制、自动填充都方便。");
                emptyButton.setText("新增第一条");
                Ui.asButton(emptyButton, "新增第一条");
                emptyButton.setOnClickListener(v -> startActivity(
                        new Intent(this, EditActivity.class)));
            } else if (!q.isEmpty()) {
                emptyTitle.setText("没有匹配的条目");
                emptyGuide.setText("没有找到「" + q + "」，换个关键词，或者清除搜索看全部。");
                emptyButton.setText("清除搜索");
                Ui.asButton(emptyButton, "清除搜索和分类筛选");
                emptyButton.setOnClickListener(v -> {
                    if (searchInput != null) searchInput.setText("");
                    filterCategoryId = null;
                    lastFingerprint = "";
                    resetScrollOnNextRefresh = true;
                    rebuildChips();
                    refreshList();
                });
            } else {
                emptyTitle.setText("这个分类下还没有条目");
                emptyGuide.setText("条目在别的分类里，或者还没存进来。看全部就能找到。");
                emptyButton.setText("看全部");
                Ui.asButton(emptyButton, "清除分类筛选，看全部");
                emptyButton.setOnClickListener(v -> {
                    filterCategoryId = null;
                    lastFingerprint = "";
                    resetScrollOnNextRefresh = true;
                    rebuildChips();
                    refreshList();
                });
            }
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
        wrap.setBackground(Ui.cardRow(this)); // C3-2 R_ROW
        Ui.elevate(wrap, Ui.R_ROW, 2f);

        // ---- 头部（可点，展开/收起）----
        LinearLayout head = Ui.row(this);
        int p = Ui.dp(this, 14);
        head.setPadding(p, p, p, Ui.dp(this, 10));
        Ui.pressable(head);

        String gFieldId = first.categoryId != null && !first.categoryId.isEmpty()
                ? first.categoryId
                : com.kemi.vault.data.FieldStore.idOfType(this, first.type);
        String gFieldName = vault.categoryDisplayName(first);
        String gMark = fieldMark(gFieldName);
        TextView badge = Ui.text(this, gMark, fieldMarkSize(gMark), badgeTextColor(fieldColor(gFieldId, gFieldName)));
        badge.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO); // 星A2 装饰徽章
        badge.setGravity(Gravity.CENTER);
        badge.setTypeface(badge.getTypeface(), android.graphics.Typeface.BOLD);
        badge.setBackground(Ui.roundRect(fieldColor(gFieldId, gFieldName), Ui.R_BADGE, this));
        // 星A7：42dp 改最小尺寸，大字体徽章能长开
        badge.setMinWidth(Ui.dp(this, 42));
        badge.setMinHeight(Ui.dp(this, 42));
        head.addView(badge, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        head.addView(Ui.hspacer(this, 12));

        LinearLayout mid = Ui.column(this);
        LinearLayout gTitleRow = Ui.row(this);
        TextView t = Ui.text(this, first.title.isEmpty() ? "(未命名)" : first.title, Ui.T_ROW_TITLE, Ui.TEXT);
        t.setTypeface(t.getTypeface(), android.graphics.Typeface.BOLD);
        t.setSingleLine(true);
        t.setEllipsize(android.text.TextUtils.TruncateAt.END);
        gTitleRow.addView(t, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        boolean anyPinned = false;
        for (Entry ge : group) if (ge.pinned) { anyPinned = true; break; }
        if (anyPinned) gTitleRow.addView(Ui.pinBadge(this, true));
        mid.addView(gTitleRow);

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
        TextView sub = Ui.text(this, sb.toString(), Ui.T_BODY_S, Ui.TEXT_DIM);
        sub.setSingleLine(true);
        sub.setEllipsize(android.text.TextUtils.TruncateAt.END);
        sub.setPadding(0, Ui.dp(this, 3), 0, 0);
        mid.addView(sub);
        head.addView(mid, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        // 右边：账号数 + 箭头
        TextView num = Ui.text(this, group.size() + " 个", Ui.T_LABEL, Ui.accent(this));
        num.setPadding(Ui.dp(this, 8), 0, Ui.dp(this, 6), 0);
        head.addView(num);
        final Ui.IconView arrow = new Ui.IconView(this,
                Ui.IconView.CARET_DOWN, Ui.TEXT_DIM, 18f);
        head.addView(arrow);

        wrap.addView(head);

        // ---- 展开区 ----
        final LinearLayout body = Ui.column(this);
        int hp = Ui.dp(this, 14);
        body.setPadding(hp, 0, hp, Ui.dp(this, 10));
        body.setVisibility(View.GONE);

        for (final Entry e : group) {
            LinearLayout line = Ui.row(this);
            line.setTag(e.id); // 撤销恢复淡入按 id 精确找行
            line.setPadding(0, Ui.dp(this, 9), 0, Ui.dp(this, 9));
            Ui.pressable(line);

            LinearLayout info = Ui.column(this);
            String who = !e.username.isEmpty() ? e.username
                    : (!e.email.isEmpty() ? e.email
                    : (!e.phone.isEmpty() ? e.phone : "(无账号)"));
            LinearLayout whoRow = Ui.row(this);
            TextView w = Ui.text(this, who, Ui.T_BODY, Ui.TEXT);
            w.setSingleLine(true);
            w.setEllipsize(android.text.TextUtils.TruncateAt.END);
            whoRow.addView(w, new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            if (e.pinned) whoRow.addView(Ui.pinBadge(this));
            info.addView(whoRow);
            line.addView(info, new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            LinearLayout rowBtns = Ui.row(this);
            rowBtns.setGravity(Gravity.CENTER_VERTICAL);

            TextView cp = Ui.text(this, "复制", Ui.T_BODY_S, Ui.accent(this));
            cp.setPadding(Ui.dp(this, 14), Ui.dp(this, 10), Ui.dp(this, 14), Ui.dp(this, 10));
            cp.setBackground(Ui.roundRectStroke(0x1FFFFFFF, Ui.R_BADGE, 0x40FFFFFF, 1, this));
            Ui.pressable(cp); cp.setMinHeight(Ui.dp(this,48)); cp.setMinWidth(Ui.dp(this,48)); cp.setGravity(Gravity.CENTER); Ui.asButton(cp, "复制「" + e.title + "」" + who + " 的密码"); // 星A1
            cp.setOnClickListener(v -> copyPassword(e, cp));
            rowBtns.addView(cp);

            line.addView(rowBtns);

            // 点这一行进详情；长按三选（C3-3，行内撤删除后
            // 删除走长按/详情 ⋯，确认门不变）
            line.setOnClickListener(v -> openEntry(e));
            line.setOnLongClickListener(v -> {
                showEntryLongPressMenu(e, group);
                return true;
            });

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
        arrow.setKind(open[0] ? Ui.IconView.CARET_UP : Ui.IconView.CARET_DOWN);
        Ui.asButton(head, first.title + "，" + group.size() + " 个账号，" + (open[0] ? "已展开" : "已收起"));
        head.setOnClickListener(v -> {
            open[0] = !open[0];
            head.setContentDescription(first.title + "，" + group.size() + " 个账号，" + (open[0] ? "已展开" : "已收起"));
            if (open[0]) expandedGroups.add(item.key);
            else expandedGroups.remove(item.key);
            body.setVisibility(open[0] ? View.VISIBLE : View.GONE);
            arrow.setKind(open[0] ? Ui.IconView.CARET_UP : Ui.IconView.CARET_DOWN);
            if (open[0]) Motion.crossFade(body, Motion.CHIP_MS);
        });

        return wrap;
    }

    private View buildRow(Entry e) {
        return buildRow(e, null);
    }

    private View buildRow(Entry e, String query) {
        LinearLayout row = Ui.row(this);
        row.setTag(e.id); // 撤销恢复淡入按 id 精确找行
        row.setBackground(Ui.cardRow(this)); // C3-2 R_ROW=18
        Ui.elevate(row, Ui.R_ROW, 2f);
        // C3-2 行高 ~64dp：上下 8 + 复制钮触控 48
        row.setPadding(Ui.dp(this, 14), Ui.dp(this, 8),
                Ui.dp(this, 14), Ui.dp(this, 8));

        // 左侧色标：显示字段名的第一个字，颜色按字段区分
        String fieldId = e.categoryId != null && !e.categoryId.isEmpty()
                ? e.categoryId
                : com.kemi.vault.data.FieldStore.idOfType(this, e.type);
        String fieldName = vault.categoryDisplayName(e);
        int color = fieldColor(fieldId, fieldName);
        String mark = fieldMark(fieldName);

        TextView badge = Ui.text(this, mark, fieldMarkSize(mark), badgeTextColor(color));
        badge.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO); // 星A2 装饰徽章
        badge.setGravity(Gravity.CENTER);
        badge.setTypeface(badge.getTypeface(), android.graphics.Typeface.BOLD);
        badge.setBackground(Ui.roundRect(color, Ui.R_BADGE, this));
        badge.setMinWidth(Ui.dp(this, 42)); // 星A7 最小尺寸非固定
        badge.setMinHeight(Ui.dp(this, 42));
        row.addView(badge, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));

        row.addView(Ui.hspacer(this, 12));

        LinearLayout mid = Ui.column(this);
        LinearLayout titleRow = Ui.row(this);
        TextView t = Ui.text(this, e.title.isEmpty() ? "(未命名)" : e.title, Ui.T_ROW_TITLE, Ui.TEXT);
        t.setTypeface(t.getTypeface(), android.graphics.Typeface.BOLD);
        t.setSingleLine(true);
        t.setEllipsize(android.text.TextUtils.TruncateAt.END);
        titleRow.addView(t, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        if (e.pinned) titleRow.addView(Ui.pinBadge(this));
        mid.addView(titleRow);

        String sub = e.subtitleFor(query);
        if (!sub.isEmpty() && (query == null || query.isEmpty())) sub = fieldName + " · " + sub;
        if (!sub.isEmpty()) {
            TextView s = Ui.text(this, sub, Ui.T_BODY_S, Ui.TEXT_DIM);
            s.setSingleLine(true);
            s.setEllipsize(android.text.TextUtils.TruncateAt.END);
            s.setPadding(0, Ui.dp(this, 3), 0, 0);
            mid.addView(s);
        }
        row.addView(mid, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        // 右侧只留复制（C3-2 行内撤删除）；视觉高 36、
        // 触控 48（InsetDrawable 上下各留 6）
        TextView copyBtn = Ui.text(this, "复制", Ui.T_BODY_S, Ui.accent(this));
        copyBtn.setPadding(Ui.dp(this, 14), 0, Ui.dp(this, 14), 0);
        copyBtn.setBackground(new android.graphics.drawable.InsetDrawable(
                Ui.roundRectStroke(0x1FFFFFFF, Ui.R_BADGE, 0x40FFFFFF, 1, this),
                0, Ui.dp(this, 6), 0, Ui.dp(this, 6)));
        Ui.pressable(copyBtn); copyBtn.setMinHeight(Ui.dp(this,48)); copyBtn.setMinWidth(Ui.dp(this,48)); copyBtn.setGravity(Gravity.CENTER); Ui.asButton(copyBtn, "复制「" + (e.title.isEmpty() ? "未命名" : e.title) + "」的密码"); // 星A1
        copyBtn.setOnClickListener(v -> copyPassword(e, copyBtn));

        LinearLayout btns = Ui.row(this);
        btns.setGravity(Gravity.CENTER_VERTICAL);
        btns.addView(copyBtn);

        row.addView(btns);

        Ui.pressable(row);
        row.setContentDescription((e.title.isEmpty() ? "(未命名)" : e.title)
                + (e.pinned ? "，已置顶" : "") + "，点按查看详情");
        row.setOnClickListener(v -> {
            Intent i = new Intent(this, DetailActivity.class);
            i.putExtra("entryId", e.id);
            startActivity(i);
        });
        // C3-3：长按三选（复制密码/复制账号/移入回收站）
        row.setOnLongClickListener(v -> {
            showEntryLongPressMenu(e, null);
            return true;
        });

        return row;
    }

    /**
     * 条目长按三选（1.8.7 C3-3）：复制密码 / 复制账号 /
     * 移入回收站。移入回收站复用 confirmDelete 确认门；
     * 弹层走 showSecure + setItems 玻璃风（C1-6 同套）。
     */
    private void showEntryLongPressMenu(final Entry e,
                                        final List<Entry> group) {
        String[] items = {"复制密码", "复制账号", "移入回收站"};
        Ui.showSecure(new AlertDialog.Builder(this, Ui.dialogTheme(this))
            .setTitle(e.title.isEmpty() ? "(未命名)" : e.title)
            .setItems(items, (d, which) -> {
                if (which == 0) {
                    copyPassword(e, null);
                } else if (which == 1) {
                    copyAccount(e);
                } else {
                    confirmDelete(e, group);
                }
            })
            .create());
    }

    /** 复制账号（长按三选；原 X04 长按直复制逻辑） */
    private void copyAccount(Entry e) {
        String who = !e.username.isEmpty() ? e.username : e.email;
        if (who.isEmpty()) {
            Toast.makeText(this, "这条没有账号", Toast.LENGTH_SHORT).show();
            return;
        }
        com.kemi.vault.util.ClipboardUtil.copy(this, "账号", who);
        Toast.makeText(this, "已复制「" + e.title + "」的账号",
                Toast.LENGTH_SHORT).show();
    }

    /**
     * 删除一条记录，删之前先问。
     *
     * v3 删除是软删进回收站（30 天可恢复），仍确认一次 —— 不是那种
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
        msg += "\n\n会移入回收站，30 天内可以在「回收站」里恢复。";

        Ui.showSecure(new AlertDialog.Builder(this, Ui.dialogTheme(this))
            .setTitle("移入回收站？")
            .setMessage(msg)
            .setNegativeButton("取消", null)
            .setPositiveButton("移入回收站", (d, w) -> {
                Motion.haptic(undoBar);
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
                                // 星语 B4 残留：落盘失败时条目已在
                                // 内存回收站，撤销条照样要出，
                                // 不能只弹一句就把人晾着
                                Toast.makeText(MainActivity.this, "移入回收站后保存失败：" + msg,
                                        Toast.LENGTH_LONG).show();
                                showUndoBar(e);
                                refreshList();
                            }
                        });
                } else {
                    Toast.makeText(this, "没移成，再试一次", Toast.LENGTH_SHORT).show();
                }
            })
            .create());
    }

    /** X03：移入回收站后 5 秒撤销条（恢复走 restoreFromTrash） */
    private void showUndoBar(final Entry e) {
        if (undoBar == null) return;
        undoBar.removeAllViews();
        TextView msg = Ui.text(this, "已移入回收站「" + e.title + "」", Ui.T_BODY, Color.WHITE);
        undoBar.addView(msg, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView undo = Ui.pill(this, "撤销", Color.WHITE, 0x33FFFFFF); // 白 20% 压撤销条深玻璃，白字 5.10:1
        undo.setContentDescription("撤销，恢复这条");
        undo.setOnClickListener(v -> {
            if (vault != null && lastDeleted != null) {
                final String restoredId = lastDeleted.id;
                vault.restoreFromTrash(lastDeleted.id);
                lastDeleted = null;
                lastFingerprint = "";
                com.kemi.vault.data.VaultSaver.saveAsync(this, vault,
                    new com.kemi.vault.data.VaultSaver.Done() {
                        @Override public void onSaved() { refreshList(); }
                        @Override public void onError(String m) {
                            Toast.makeText(MainActivity.this,
                                    "恢复后保存失败：" + m, Toast.LENGTH_LONG).show();
                            refreshList();
                        }
                    });
                refreshList();
                // 星M1 撤销恢复行淡入：按 id 精确匹配（找不到
                // 行就静默，减动效由 Motion 门关）
                if (restoredId != null && listContainer != null) {
                    listContainer.post(() -> fadeRowByEntryId(
                            listContainer, restoredId));
                }
            }
            if (undoHide != null) undoBar.removeCallbacks(undoHide);
            Motion.fadeOutGone(undoBar, Motion.UNDO_OUT_MS);
        });
        undoBar.addView(undo);
        undoBar.setVisibility(View.VISIBLE);
        undoBar.announceForAccessibility("已移入回收站，可撤销");
        Motion.enter(undoBar, Motion.UNDO_IN_MS, 16);
        if (undoHide != null) undoBar.removeCallbacks(undoHide);
        final Entry shown = e;
        undoHide = () -> {
            Motion.fadeOutGone(undoBar, Motion.UNDO_OUT_MS);
            // 撤销窗结束就放掉明文引用，别长期持有
            if (lastDeleted == shown) lastDeleted = null;
        };
        undoBar.postDelayed(undoHide, 5000);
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
            case 1:  return Ui.T_BUTTON;
            case 2:  return Ui.T_LABEL;
            case 3:  return Ui.T_CAPTION;
            default: return Ui.T_BADGE_MIN; // U06 下限 10sp
        }
    }

    /** U06/V3：徽章字色按 WCAG 对比度在深字/白字里选高者 */
    private int badgeTextColor(int bg) {
        return contrastRatio(Ui.TEXT, bg) >= contrastRatio(Color.WHITE, bg)
                ? Ui.TEXT : Color.WHITE;
    }

    private static double contrastRatio(int a, int b) {
        double la = relLuminance(a), lb = relLuminance(b);
        return (Math.max(la, lb) + 0.05) / (Math.min(la, lb) + 0.05);
    }

    private static double relLuminance(int c) {
        return 0.2126 * linChannel(Color.red(c))
                + 0.7152 * linChannel(Color.green(c))
                + 0.0722 * linChannel(Color.blue(c));
    }

    private static double linChannel(int v) {
        double x = v / 255.0;
        return x <= 0.03928 ? x / 12.92 : Math.pow((x + 0.055) / 1.055, 2.4);
    }

    private int fieldColor(String fieldId, String name) {
        switch (fieldId) {
            case com.kemi.vault.data.FieldStore.ID_LOGIN:    return Ui.ACCENT; // 分类语义色固定，不随套系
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

    private void copyPassword(Entry e, TextView btn) {
        if (e.password == null || e.password.isEmpty()) {
            Toast.makeText(this, "这条没有密码", Toast.LENGTH_SHORT).show();
            return;
        }
        // 统一走 ClipboardUtil：到期时比对内容，还是这份才清，
        // 不会误清用户后来复制的东西（以前这里注释这么写、代码却无条件清）
        com.kemi.vault.util.ClipboardUtil.copy(this, "密码", e.password);
        if (btn != null) Motion.copied(btn);
        String who = !e.username.isEmpty() ? e.username : e.email;
        String clearNote = Prefs.isClipboardClearEnabled(this)
                ? "，" + Prefs.getClipboardClearSeconds(this) + " 秒后自动清空" : "";
        Toast.makeText(this, "已复制「" + e.title + (who.isEmpty() ? "" : "/" + who) + "」的密码" + clearNote,
                Toast.LENGTH_SHORT).show();
    }

    @Override
    public void onBackPressed() {
        // 星I4：有搜索/筛选时返回先清掉，再按一次才退后台
        boolean searching = searchInput != null
                && searchInput.getText().toString().trim().length() > 0;
        if (searching || filterCategoryId != null) {
            if (searchInput != null) searchInput.setText("");
            filterCategoryId = null;
            lastFingerprint = "";
            rebuildChips();
            refreshList();
            return;
        }
        moveTaskToBack(true);
    }
}
