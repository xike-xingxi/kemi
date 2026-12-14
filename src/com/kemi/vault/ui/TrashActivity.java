package com.kemi.vault.ui;

import android.app.AlertDialog;
import android.content.Intent;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import com.kemi.vault.App;
import com.kemi.vault.data.Entry;
import com.kemi.vault.data.Vault;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * 回收站（v3）：删除先到这里，保留 30 天，超期自动彻底删除。
 * 单条可以恢复，也可以马上彻底删除（二次确认，删了找不回，
 * 导入旧备份也不会复活——墓碑保留 365 天）。
 */
public class TrashActivity extends BaseActivity {

    private LinearLayout listContainer;
    /** 恢复/彻底删除后列表淡入（切换动效，不延迟逻辑） */
    private boolean animateRefresh = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        // 回收站里也是明文账号，不许截图/进最近任务缩略图
        getWindow().setFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE,
                android.view.WindowManager.LayoutParams.FLAG_SECURE);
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
        if (App.get().requireReauthIfNeeded()) {
            startActivity(new Intent(this, UnlockActivity.class));
            finish();
            return;
        }
        if (!App.get().hasVault()) { finish(); return; }
        refresh();
    }

    @Override
    protected void onPause() {
        super.onPause();
        App.get().onEnterBackground();
    }

    private void buildUi() {
        ScrollView scroll = new ScrollView(this);
        LinearLayout root = Ui.column(this);
        int pad = Ui.dp(this, 18);
        root.setPadding(pad, Ui.dp(this, 4), pad, Ui.dp(this, 40));
        scroll.addView(root, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));

        TextView back = Ui.text(this, "‹ 返回", 15f, Ui.TEXT_ON_BG_DIM);
        back.setTypeface(back.getTypeface(), android.graphics.Typeface.BOLD);
        back.setPadding(0, Ui.dp(this, 14), Ui.dp(this, 16), Ui.dp(this, 14));
        back.setMinHeight(Ui.dp(this, 48)); back.setMinWidth(Ui.dp(this, 48));
        Ui.asButton(back, "返回");
        Ui.pressable(back);
        back.setOnClickListener(v -> finish());
        View top = Ui.topBar(this, back, "回收站", null);
        top.setPadding(pad, Ui.dp(this, 16), pad, Ui.dp(this, 8));

        // 说明进浅玻璃卡，深字达标，不再裸压亮光晕
        LinearLayout introCard = Ui.card(this);
        TextView intro = Ui.text(this,
            "删除的条目先放这里，保留 30 天，超期自动彻底删除。\n"
            + "彻底删除后找不回来，导入旧备份也不会复活（删除记录保留 365 天）。",
            13f, Ui.TEXT_DIM);
        intro.setLineSpacing(0, 1.35f);
        introCard.addView(intro);
        root.addView(introCard);
        root.addView(Ui.spacer(this, 16));

        listContainer = Ui.column(this);
        root.addView(listContainer);

        LinearLayout outer = Ui.pinnedTop(this, top, scroll);
        outer.setBackground(Wallpaper.create(this, Wallpaper.current(this)));
        setContentView(outer);
        Ui.applySystemBarInsets(outer);
        Ui.useLightSystemBarIcons(this);
        refresh();
    }

    private void refresh() {
        if (listContainer == null) return;
        listContainer.removeAllViews();
        if (animateRefresh) {
            animateRefresh = false;
            Motion.fadeIn(listContainer, Motion.CHIP_MS);
        }
        Vault vault = App.get().getVault();
        if (vault == null) return;
        List<Entry> trash = vault.trashEntries();

        if (trash.isEmpty()) {
            LinearLayout card = Ui.card(this);
            card.setGravity(Gravity.CENTER);
            int p = Ui.dp(this, 26);
            card.setPadding(p, p, p, p);
            TextView t = Ui.text(this, "回收站是空的", 15f, Ui.TEXT);
            t.setGravity(Gravity.CENTER);
            card.addView(t);
            TextView s = Ui.text(this,
                "删除的条目会在这里保留 30 天，\n这段时间里随时可以恢复。",
                12f, Ui.TEXT_DIM);
            s.setGravity(Gravity.CENTER);
            s.setPadding(0, Ui.dp(this, 10), 0, 0);
            s.setLineSpacing(0, 1.4f);
            card.addView(s);
            listContainer.addView(card);
            return;
        }

        for (Entry e : trash) {
            listContainer.addView(buildCard(vault, e));
            listContainer.addView(Ui.spacer(this, 10));
        }
    }

    private LinearLayout buildCard(Vault vault, final Entry e) {
        LinearLayout card = Ui.card(this);

        LinearLayout titleRow = Ui.row(this);
        TextView title = Ui.text(this,
            e.title == null || e.title.isEmpty() ? "(未命名)" : e.title,
            16f, Ui.TEXT);
        title.setSingleLine(true);
        title.setEllipsize(android.text.TextUtils.TruncateAt.END);
        titleRow.addView(title, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        if (e.pinned) titleRow.addView(Ui.pinBadge(this));
        card.addView(titleRow);

        String who = !e.username.isEmpty() ? e.username
                : (!e.email.isEmpty() ? e.email
                : (!e.phone.isEmpty() ? e.phone : ""));
        String sub = vault.categoryDisplayName(e)
                + (who.isEmpty() ? "" : " · " + who);
        TextView subTv = Ui.text(this, sub, 13f, Ui.TEXT_DIM);
        subTv.setSingleLine(true);
        subTv.setEllipsize(android.text.TextUtils.TruncateAt.END);
        subTv.setPadding(0, Ui.dp(this, 3), 0, 0);
        card.addView(subTv);

        String when = new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault())
                .format(new Date(e.deletedAt));
        long remainMs = e.deletedAt + Vault.TRASH_RETENTION_MS
                - System.currentTimeMillis();
        String remain;
        if (remainMs <= 0) {
            remain = "已到期，下次打开或保存时自动彻底删除";
        } else {
            long days = (remainMs + 86400000L - 1) / 86400000L;
            remain = "还剩 " + days + " 天自动彻底删除";
        }
        TextView meta = Ui.text(this, "删除于 " + when + " · " + remain,
                12f, Ui.TEXT_DIM);
        meta.setPadding(0, Ui.dp(this, 6), 0, 0);
        card.addView(meta);

        card.addView(Ui.spacer(this, 12));

        LinearLayout btns = Ui.row(this);
        TextView restore = Ui.primaryButton(this, "恢复");
        Ui.pressable(restore);
        restore.setContentDescription("恢复「" + e.title + "」到列表");
        restore.setOnClickListener(v -> {
            Vault cur = App.get().getVault();
            if (cur != null && cur.restoreFromTrash(e.id)) {
                persist(cur, "已恢复「" + e.title + "」");
            } else {
                Toast.makeText(this, "恢复失败，再试一次", Toast.LENGTH_SHORT).show();
                refresh();
            }
        });
        btns.addView(restore, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        btns.addView(Ui.hspacer(this, 10));

        TextView purge = Ui.dangerButton(this, "彻底删除");
        Ui.pressable(purge);
        purge.setContentDescription("彻底删除「" + e.title + "」");
        purge.setOnClickListener(v -> confirmPurge(e));
        btns.addView(purge, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        card.addView(btns);
        return card;
    }

    private void confirmPurge(final Entry e) {
        String who = !e.username.isEmpty() ? e.username
                : (!e.email.isEmpty() ? e.email
                : (!e.phone.isEmpty() ? e.phone : ""));
        String msg = "「" + (e.title == null || e.title.isEmpty()
                ? "(未命名)" : e.title) + "」"
                + (who.isEmpty() ? "" : " / " + who)
                + "\n\n彻底删除后找不回来。以后导入旧备份，"
                + "这条也不会复活（删除记录保留 365 天）。";
        AlertDialog d = Ui.showSecure(new AlertDialog.Builder(this, Ui.dialogTheme(this))
            .setTitle("彻底删除这条？")
            .setMessage(msg)
            .setNegativeButton("取消", null)
            .setPositiveButton("彻底删除", (dd, w) -> {
                Vault cur = App.get().getVault();
                if (cur != null && cur.permanentlyDelete(e.id)) {
                    persist(cur, "已彻底删除「" + e.title + "」");
                } else {
                    Toast.makeText(this, "删除失败，再试一次",
                            Toast.LENGTH_SHORT).show();
                    refresh();
                }
            })
            .create());
        android.widget.Button pos = d.getButton(AlertDialog.BUTTON_POSITIVE);
        if (pos != null) pos.setTextColor(Ui.DANGER);
    }

    private void persist(Vault vault, final String okMsg) {
        animateRefresh = true;
        Motion.haptic(listContainer);
        com.kemi.vault.data.VaultSaver.saveAsync(this, vault,
            new com.kemi.vault.data.VaultSaver.Done() {
                @Override public void onSaved() {
                    Toast.makeText(TrashActivity.this, okMsg,
                            Toast.LENGTH_SHORT).show();
                    refresh();
                }
                @Override public void onError(String msg) {
                    Toast.makeText(TrashActivity.this, "保存失败：" + msg,
                            Toast.LENGTH_LONG).show();
                    refresh();
                }
            });
        refresh();
    }

    @Override
    public void onBackPressed() {
        finish();
    }
}
