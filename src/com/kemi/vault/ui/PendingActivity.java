package com.kemi.vault.ui;

import android.app.Activity;
import android.app.AlertDialog;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import com.kemi.vault.App;
import com.kemi.vault.autofill.PendingSave;
import com.kemi.vault.data.Entry;
import com.kemi.vault.data.Vault;
import com.kemi.vault.data.VaultStore;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * 自动填充抓到的「待确认」记录。
 *
 * 系统在别的 APP 里发现你提交了登录表单，会把账号密码报给可密。
 * 可密不能当场弹框（那会儿盖在别人应用上面），也不能不问就存
 * （可能是打错的密码），所以先搁这儿，等你打开可密时问一句。
 *
 * 存进来之后可以改标题再存，不然一堆包名根本认不出是哪家。
 */
public class PendingActivity extends BaseActivity {

    private ScrollView scroll;
    private LinearLayout outer;
    private LinearLayout root;
    private PendingSave store;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        // 这一页直接列明文账号密码，不许截图/进最近任务缩略图
        getWindow().setFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE,
                android.view.WindowManager.LayoutParams.FLAG_SECURE);
        store = new PendingSave(this);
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
        buildUi();
    }

    private void buildUi() {
        if (scroll != null) {
            // 已经建过，刷新列表即可
            refresh();
            return;
        }

        scroll = new ScrollView(this);
        root = Ui.column(this);
        int pad = Ui.dp(this, 18);
        root.setPadding(pad, Ui.dp(this, 4), pad, Ui.dp(this, 40));
        scroll.addView(root, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // 顶栏：固定在滚动区外面，标题居中
        TextView back = Ui.text(this, "‹ 返回", 15f, Ui.TEXT_ON_BG_DIM);
        back.setTypeface(back.getTypeface(), android.graphics.Typeface.BOLD);
        back.setPadding(0, Ui.dp(this, 14), Ui.dp(this, 16), Ui.dp(this, 14)); back.setMinHeight(Ui.dp(this, 48)); back.setMinWidth(Ui.dp(this, 48)); Ui.asButton(back, "返回");
        Ui.pressable(back);
        back.setOnClickListener(v -> finish());
        View top = Ui.topBar(this, back, "待确认", null);
        top.setPadding(pad, Ui.dp(this, 16), pad, Ui.dp(this, 8));

        LinearLayout introCard = Ui.card(this);
        TextView intro = Ui.text(this,
            "下面这些是你在别的 APP 登录后自动抓到的。\n"
            + "看一眼：对就存进可密，不对就丢掉。", 13f, Ui.TEXT_DIM);
        intro.setLineSpacing(0, 1.35f);
        introCard.addView(intro);
        root.addView(introCard);

        root.addView(Ui.spacer(this, 16));

        // 列表容器
        LinearLayout listBox = Ui.column(this);
        root.addView(listBox);

        outer = Ui.pinnedTop(this, top, scroll);
        outer.setBackground(com.kemi.vault.ui.Wallpaper.create(this,
                com.kemi.vault.ui.Wallpaper.current(this)));
        setContentView(outer);
        Ui.applySystemBarInsets(outer);
        Ui.useLightSystemBarIcons(this);
        listContainer = listBox;
        refresh();
    }

    private LinearLayout listContainer;

    /** 加载代次（星P4）：后发先至的旧结果不覆盖新列表 */
    private int loadGen = 0;

    private void refresh() {
        if (listContainer == null) return;
        // 星P4：解密暂存移后台线程，主线程只显 loading；
        // 代次防陈旧（连刷/存完刷新时旧结果晚到不覆盖）
        final int gen = ++loadGen;
        listContainer.removeAllViews();
        // 星V5 尾巴（REVIEW-184 非阻塞）：加载字原 TEXT_DIM
        // 深字裸压壁纸约 1.9–2.3:1，改次级白+同款深衬底
        // （白 90% 对衬底全屏最差 7.02–8.07:1，过 4.5:1）
        TextView loading = Ui.text(this, "正在读取待确认记录…", 13f,
                Ui.TEXT_ON_BG_DIM);
        loading.setGravity(Gravity.CENTER);
        loading.setPadding(Ui.dp(this, 8), Ui.dp(this, 18),
                Ui.dp(this, 8), Ui.dp(this, 18));
        Ui.onBgBackdrop(loading, Ui.R_PILL);
        LinearLayout.LayoutParams loadingLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        loadingLp.gravity = Gravity.CENTER_HORIZONTAL;
        listContainer.addView(loading, loadingLp);
        new Thread(() -> {
            List<PendingSave.Item> items = store.all();
            int evicted = store.evictedCount();
            runOnUiThread(() -> {
                if (gen != loadGen || isFinishing()) return;
                renderItems(items, evicted);
            });
        }).start();
    }

    private void renderItems(List<PendingSave.Item> items, int evicted) {
        listContainer.removeAllViews();
        if (evicted > 0) {
            // 星N20：满 20 条淘汰过最旧的，明说不静默
            LinearLayout warn = Ui.card(this);
            TextView wt = Ui.text(this,
                    "待确认最多留 20 条，之前有 " + evicted
                    + " 条最旧的已被挤掉。及时处理下面的记录。",
                    13f, Ui.WARN);
            wt.setLineSpacing(0, 1.35f);
            warn.addView(wt);
            listContainer.addView(warn);
            listContainer.addView(Ui.spacer(this, 10));
        }

        if (items.isEmpty()) {
            LinearLayout card = Ui.card(this);
            card.setGravity(Gravity.CENTER);
            int p = Ui.dp(this, 26);
            card.setPadding(p, p, p, p);
            TextView t = Ui.text(this, "还没有待确认的记录", 14f, Ui.TEXT_DIM);
            t.setGravity(Gravity.CENTER);
            card.addView(t);
            TextView s = Ui.text(this,
                "在别的 APP 里登录一次，可密抓到之后就会出现在这儿。\n"
                + "（记得先把自动填充打开）", 12f, Ui.TEXT_DIM);
            s.setGravity(Gravity.CENTER);
            s.setPadding(0, Ui.dp(this, 10), 0, 0);
            s.setLineSpacing(0, 1.4f);
            card.addView(s);
            listContainer.addView(card);
            return;
        }

        for (PendingSave.Item it : items) {
            listContainer.addView(buildCard(it));
            listContainer.addView(Ui.spacer(this, 10));
        }
    }

    private LinearLayout buildCard(PendingSave.Item it) {
        LinearLayout card = Ui.card(this);

        // 标题
        TextView title = Ui.text(this,
            it.title == null || it.title.isEmpty() ? "（未知来源）" : it.title,
            16f, Ui.TEXT);
        card.addView(title);

        // 时间
        String when = new SimpleDateFormat("MM-dd HH:mm", Locale.getDefault())
                .format(new Date(it.capturedAt));
        TextView time = Ui.text(this, when, 12f, Ui.TEXT_DIM);
        time.setPadding(0, Ui.dp(this, 3), 0, Ui.dp(this, 8));
        card.addView(time);

        // 来源：原生 App 显示包名（存入后自动关联），浏览器显示网址
        if (it.packageName != null && !it.packageName.trim().isEmpty()) {
            card.addView(fieldRow("来源", it.packageName.trim()));
            TextView pkgHint = Ui.text(this,
                "存进可密后会关联这个 App，下次打开它登录能自动填。",
                12f, Ui.TEXT_DIM);
            pkgHint.setPadding(Ui.dp(this, 68), Ui.dp(this, 2), 0, Ui.dp(this, 6));
            pkgHint.setLineSpacing(0, 1.3f);
            card.addView(pkgHint);
        } else if (it.url != null && !it.url.trim().isEmpty()) {
            card.addView(fieldRow("来源", it.url.trim()));
        }

        // 字段
        if (!it.username.isEmpty()) card.addView(fieldRow("账号", it.username));
        if (!it.email.isEmpty() && !it.email.equals(it.username)) {
            card.addView(fieldRow("邮箱", it.email));
        }
        if (!it.phone.isEmpty()) card.addView(fieldRow("手机", it.phone));
        if (!it.password.isEmpty()) card.addView(passwordRow(it.password));

        card.addView(Ui.spacer(this, 12));

        // 两个按钮
        LinearLayout btns = Ui.row(this);

        TextView save = Ui.primaryButton(this, "存进可密");
        Ui.pressable(save);
        save.setOnClickListener(v -> askTitleThenSave(it));
        LinearLayout.LayoutParams lp1 = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        btns.addView(save, lp1);

        btns.addView(Ui.hspacer(this, 10));

        TextView drop = Ui.surfaceButton(this, "丢掉");
        drop.setTextColor(Ui.DANGER);
        Ui.pressable(drop);
        drop.setOnClickListener(v -> {
            android.app.AlertDialog d = Ui.showSecure(new AlertDialog.Builder(this, Ui.dialogTheme(this))
                .setTitle("丢掉这条？")
                .setMessage("抓到的账号密码会删掉，找不回来。")
                .setNegativeButton("取消", null)
                .setPositiveButton("丢掉", (dd, w) -> {
                    store.remove(it);
                    refresh();
                    Toast.makeText(this, "已丢掉", Toast.LENGTH_SHORT).show();
                }).create());
            android.widget.Button pos = d.getButton(AlertDialog.BUTTON_POSITIVE);
            if (pos != null) pos.setTextColor(Ui.DANGER);
        });
        LinearLayout.LayoutParams lp2 = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        btns.addView(drop, lp2);

        card.addView(btns);
        return card;
    }

    /** S12/X19：密码默认掩码，点显示才露 */
    private LinearLayout passwordRow(String value) {
        LinearLayout row = Ui.row(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, Ui.dp(this, 4), 0, Ui.dp(this, 4));
        TextView l = Ui.text(this, "密码", 13f, Ui.TEXT_DIM);
        l.setMinWidth(Ui.dp(this, 68));
        row.addView(l);
        TextView v = Ui.text(this, "••••••", 14f, Ui.TEXT);
        v.setSingleLine(true);
        v.setEllipsize(android.text.TextUtils.TruncateAt.END);
        row.addView(v, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView toggle = Ui.pill(this, "显示", Ui.accent(this), 0x1A000000);
        boolean[] shown = {false};
        toggle.setOnClickListener(x -> {
            shown[0] = !shown[0];
            v.setText(shown[0] ? value : "••••••");
            toggle.setText(shown[0] ? "隐藏" : "显示");
            toggle.setContentDescription(shown[0] ? "隐藏密码" : "显示密码");
        });
        row.addView(toggle);
        return row;
    }

    private LinearLayout fieldRow(String label, String value) {
        LinearLayout row = Ui.row(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, Ui.dp(this, 4), 0, Ui.dp(this, 4));

        TextView l = Ui.text(this, label, 13f, Ui.TEXT_DIM);
        l.setMinWidth(Ui.dp(this, 68));
        row.addView(l);

        TextView v = Ui.text(this, value, 14f, Ui.TEXT);
        v.setSingleLine(true);
        v.setEllipsize(android.text.TextUtils.TruncateAt.END);
        row.addView(v, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        return row;
    }

    /** 存之前让用户改个名字，不然一堆包名认不出是哪家 */
    private void askTitleThenSave(PendingSave.Item it) {
        android.widget.EditText input = Ui.input(this, "给这条起个名字");
        input.setContentDescription("给这条起个名字");
        String guess = it.title == null ? "" : it.title;
        input.setText(guess);
        if (input.getText().length() > 0) {
            input.setSelection(input.getText().length());
        }

        LinearLayout box = Ui.column(this);
        int pad = Ui.dp(this, 20);
        box.setPadding(pad, pad, pad, pad);
        box.addView(input);
        input.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_DONE);
        Ui.showSecure(new AlertDialog.Builder(this, Ui.dialogTheme(this))
            .setTitle("存成什么名字")
            .setView(Ui.dialogScroll(this, box))
            .setPositiveButton("存", (d, w) -> {
                String t = input.getText().toString().trim();
                if (t.isEmpty()) t = guess;
                if (t.isEmpty()) t = "未命名";
                doSave(it, t);
            })
            .setNegativeButton("取消", null)
            .create());
    }

    private void doSave(PendingSave.Item it, String title) {
        Vault v = App.get().getVault();
        if (v == null) {
            Toast.makeText(this, "库已锁定，先解锁再存", Toast.LENGTH_SHORT).show();
            return;
        }

        try {
            // 已经有一模一样的条目就不重复添加，改成问要不要更新
            Entry same = findByUsername(v, it);
            if (same != null) {
                askUpdate(v, same, it, title);
                return;
            }

            // v3 核心组装：带包名落条目，包名不再被补成 https 网址
            Entry e = it.toEntry(title);
            v.save(e);
            com.kemi.vault.data.VaultSaver.saveAsync(this, v,
                new com.kemi.vault.data.VaultSaver.Done() {
                    @Override public void onSaved() {
                        store.remove(it);
                        refresh();
                        Toast.makeText(PendingActivity.this, "已存进可密",
                                Toast.LENGTH_SHORT).show();
                    }
                    @Override public void onError(String msg) {
                        Toast.makeText(PendingActivity.this, "存失败：" + msg,
                                Toast.LENGTH_LONG).show();
                    }
                });

        } catch (Exception ex) {
            Toast.makeText(this, "存失败，再试一次；还不行先导出备份", Toast.LENGTH_LONG).show();
        }
    }

    /** 库里已经有这个账号，问是更新密码还是另存一条 */
    private void askUpdate(Vault v, Entry existing, PendingSave.Item it, String title) {
        Ui.showSecure(new AlertDialog.Builder(this, Ui.dialogTheme(this))
            .setTitle("已经有这条了")
            .setMessage("可密里已经有一条「" + existing.title + "」，账号是 "
                + (it.username.isEmpty() ? it.email : it.username) + "。\n\n"
                + "要用这次抓到的新密码更新它吗？"
                + (it.packageName != null && !it.packageName.trim().isEmpty()
                    ? "\n更新后会把这个 App（" + it.packageName.trim()
                        + "）关联到这条上。" : ""))
            .setPositiveButton("更新密码", (d, w) -> {
                if (!it.password.isEmpty()
                        && !it.password.equals(existing.password)) {
                    existing.changePassword(it.password);
                }
                if (!it.email.isEmpty()) existing.email = it.email;
                if (!it.phone.isEmpty()) existing.phone = it.phone;
                // v3：来源包名并入已有条目，以后打开该 App 能自动填
                final boolean pkgAdded = it.applyPackageTo(existing);
                existing.updatedAt = System.currentTimeMillis();
                v.save(existing);
                com.kemi.vault.data.VaultSaver.saveAsync(this, v,
                    new com.kemi.vault.data.VaultSaver.Done() {
                        @Override public void onSaved() {
                            store.remove(it);
                            refresh();
                            Toast.makeText(PendingActivity.this,
                                    pkgAdded ? "已更新，并关联了这个 App" : "已更新",
                                    Toast.LENGTH_SHORT).show();
                        }
                        @Override public void onError(String msg) {
                            Toast.makeText(PendingActivity.this, "更新失败：" + msg,
                                    Toast.LENGTH_LONG).show();
                        }
                    });
            })
            .setNeutralButton("另存一条", (d, w) -> forceSaveNew(v, it, title))
            .setNegativeButton("取消", null)
            .create());
    }

    private void forceSaveNew(Vault v, PendingSave.Item it, String title) {
        Entry e = it.toEntry(title + "（2）");
        v.save(e);
        com.kemi.vault.data.VaultSaver.saveAsync(this, v,
            new com.kemi.vault.data.VaultSaver.Done() {
                @Override public void onSaved() {
                    store.remove(it);
                    refresh();
                    Toast.makeText(PendingActivity.this, "已另存一条",
                            Toast.LENGTH_SHORT).show();
                }
                @Override public void onError(String msg) {
                    Toast.makeText(PendingActivity.this, "存失败：" + msg,
                            Toast.LENGTH_LONG).show();
                }
            });
    }

    /** F11：账号相同还不够，站点/标题也要对上，才算同一条 */
    private Entry findByUsername(Vault v, PendingSave.Item it) {
        String u = nz(it.username).toLowerCase(java.util.Locale.ROOT);
        String m = nz(it.email).toLowerCase(java.util.Locale.ROOT);
        if (u.isEmpty() && m.isEmpty()) return null;
        for (Entry e : v.entries()) {
            String eu = nz(e.username).toLowerCase(java.util.Locale.ROOT);
            String em = nz(e.email).toLowerCase(java.util.Locale.ROOT);
            boolean acct = (!u.isEmpty() && u.equals(eu)) || (!m.isEmpty() && m.equals(em));
            if (!acct) continue;
            // v3 核心查重：域名注册域等值 / 包名精确全等 / 标题全等
            boolean site = com.kemi.vault.autofill.AutofillMatcher.isSameSite(
                    e, it.url, it.packageName, it.title);
            if (site) return e;
        }
        return null;
    }

    private static String nz(String s) {
        return s == null ? "" : s;
    }

    @Override
    public void onBackPressed() {
        finish();
    }
}
