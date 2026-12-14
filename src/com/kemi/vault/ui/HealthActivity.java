package com.kemi.vault.ui;

import android.content.Intent;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.kemi.vault.App;
import com.kemi.vault.data.Entry;
import com.kemi.vault.data.HealthCheck;
import com.kemi.vault.data.Vault;

import java.util.List;

/**
 * 全库密码体检报告页（F3，星语第二批）。
 *
 * 只读：进页时在解锁态内存条目上算一次，不写库、不触发保存、
 * 结果不落盘不进日志。报告不展示明文密码，掩码固定 8 点不
 * 泄露真实长度；重复组只列标题。锁库即失效：onResume 复查
 * 验证时机，已锁送回解锁页（同设置页口径）。
 *
 * 动效（星语 §5.5 第 10 项，随体检落地）：健康分环 600ms
 * ease-out 一次性扫过、分组卡 stagger 淡入；减动效全关直接
 * 定格终值，读屏读终值。体检完成轻触觉一次（星M8 四处之一）。
 */
public class HealthActivity extends BaseActivity {

    private boolean hapticDone = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().setFlags(
                android.view.WindowManager.LayoutParams.FLAG_SECURE,
                android.view.WindowManager.LayoutParams.FLAG_SECURE);
        buildUi();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (App.get().requireReauthIfNeeded() || !App.get().hasVault()) {
            startActivity(new Intent(this, UnlockActivity.class));
            finish();
        }
    }

    private void buildUi() {
        Vault vault = App.get().getVault();
        if (vault == null || !vault.isUnlocked()) {
            startActivity(new Intent(this, UnlockActivity.class));
            finish();
            return;
        }
        final HealthCheck.Report report = HealthCheck.check(
                vault.entries(), System.currentTimeMillis());

        LinearLayout root = Ui.column(this);
        Wallpaper.applyCurrent(root, this);
        int pad = Ui.dp(this, 18);

        TextView back = Ui.text(this, "‹ 返回", 15f, Ui.TEXT_ON_BG_DIM);
        back.setTypeface(back.getTypeface(),
                android.graphics.Typeface.BOLD);
        back.setPadding(0, Ui.dp(this, 14), Ui.dp(this, 16), Ui.dp(this, 14));
        Ui.asButton(back, "返回");
        Ui.pressable(back);
        back.setOnClickListener(v -> finish());
        View topWrap = Ui.topBar(this, back, "密码体检", null);
        topWrap.setPadding(pad, Ui.dp(this, 16), pad, Ui.dp(this, 8));

        ScrollView scroll = new ScrollView(this);
        LinearLayout body = Ui.column(this);
        body.setPadding(pad, Ui.dp(this, 4), pad, Ui.dp(this, 32));
        scroll.addView(body, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));

        TextView sub = Ui.text(this,
                "只读体检，不改任何密码；弱/重复/久未更换（365 天）",
                12f, Ui.TEXT_ON_BG_DIM);
        sub.setPadding(Ui.dp(this, 4), 0, 0, Ui.dp(this, 10));
        body.addView(sub);

        // 健康分大卡：环 + 分数 + 条目数
        LinearLayout scoreCard = Ui.card(this);
        scoreCard.setGravity(Gravity.CENTER_HORIZONTAL);
        final HealthRing ring = new HealthRing(this, report.score);
        int ringSize = Ui.dp(this, 132);
        scoreCard.addView(ring, new LinearLayout.LayoutParams(
                ringSize, ringSize));
        TextView scoreText = Ui.text(this,
                report.total == 0 ? "还没有可体检的密码"
                        : report.allHealthy()
                        ? "全部健康 · 共 " + report.total + " 条"
                        : "共体检 " + report.total + " 条",
                15f, Ui.TEXT);
        scoreText.setTypeface(scoreText.getTypeface(),
                android.graphics.Typeface.BOLD);
        scoreText.setGravity(Gravity.CENTER);
        scoreText.setContentDescription("健康分 " + report.score
                + " 分，共 " + report.total + " 条");
        scoreCard.addView(scoreText);
        if (report.fairCount > 0 || !report.variants.isEmpty()
                || report.unknownAgeCount > 0) {
            StringBuilder extra = new StringBuilder();
            if (report.fairCount > 0) {
                extra.append("偏弱 ").append(report.fairCount).append(" 条");
            }
            if (!report.variants.isEmpty()) {
                if (extra.length() > 0) extra.append(" · ");
                extra.append("疑似变体 ").append(report.variants.size())
                        .append(" 组");
            }
            if (report.unknownAgeCount > 0) {
                if (extra.length() > 0) extra.append(" · ");
                extra.append("时间未知 ").append(report.unknownAgeCount)
                        .append(" 条");
            }
            TextView extraTv = Ui.text(this, extra.toString(),
                    12f, Ui.TEXT_DIM);
            extraTv.setGravity(Gravity.CENTER);
            extraTv.setPadding(0, Ui.dp(this, 4), 0, 0);
            scoreCard.addView(extraTv);
        }
        body.addView(scoreCard);
        body.addView(Ui.spacer(this, 12));

        // 三个统计小卡
        LinearLayout stats = Ui.row(this);
        stats.addView(statCard("弱密码", report.weak.size()),
                new LinearLayout.LayoutParams(0,
                        ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        stats.addView(Ui.hspacer(this, 8));
        stats.addView(statCard("重复", report.duplicates.size()),
                new LinearLayout.LayoutParams(0,
                        ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        stats.addView(Ui.hspacer(this, 8));
        stats.addView(statCard("久未更换", report.stale.size()),
                new LinearLayout.LayoutParams(0,
                        ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        body.addView(stats);

        // 分组清单：弱 → 重复 → 疑似变体 → 久未更换
        LinearLayout groups = Ui.column(this);
        if (!report.weak.isEmpty()) {
            groups.addView(groupTitle("弱密码（" + report.weak.size() + "）"));
            LinearLayout card = Ui.card(this);
            for (int i = 0; i < report.weak.size(); i++) {
                HealthCheck.WeakItem w = report.weak.get(i);
                if (i > 0) card.addView(Ui.divider(this));
                card.addView(entryRow(w.entry,
                        joinReasons(w.reasons) + " · 强度 " + w.score));
            }
            groups.addView(card);
        }
        if (!report.duplicates.isEmpty()) {
            groups.addView(groupTitle(
                    "重复密码（" + report.duplicates.size() + " 组）"));
            for (HealthCheck.DupGroup g : report.duplicates) {
                LinearLayout card = Ui.card(this);
                card.addView(Ui.text(this,
                        g.entries.size() + " 条用了同一个密码",
                        13f, Ui.TEXT_DIM));
                for (Entry e : g.entries) {
                    card.addView(entryRow(e, "与组内其他条目相同"));
                }
                groups.addView(card);
                groups.addView(Ui.spacer(this, 8));
            }
        }
        if (!report.variants.isEmpty()) {
            groups.addView(groupTitle(
                    "疑似变体（" + report.variants.size() + " 组）"));
            for (HealthCheck.DupGroup g : report.variants) {
                LinearLayout card = Ui.card(this);
                card.addView(Ui.text(this,
                        "像同一个密码的变体，建议逐条确认",
                        13f, Ui.TEXT_DIM));
                for (Entry e : g.entries) {
                    card.addView(entryRow(e, "疑似变体"));
                }
                groups.addView(card);
                groups.addView(Ui.spacer(this, 8));
            }
        }
        if (!report.stale.isEmpty()) {
            groups.addView(groupTitle(
                    "久未更换（" + report.stale.size() + "）"));
            LinearLayout card = Ui.card(this);
            for (int i = 0; i < report.stale.size(); i++) {
                HealthCheck.StaleItem s = report.stale.get(i);
                if (i > 0) card.addView(Ui.divider(this));
                card.addView(entryRow(s.entry,
                        "已至少 " + s.days + " 天未更换（估算）"
                                + (s.severe ? " · 重点" : "")));
            }
            groups.addView(card);
        }
        if (report.allHealthy() && report.total > 0) {
            TextView ok = Ui.text(this,
                    "没有发现弱、重复或久未更换的密码。", 14f, Ui.TEXT_ON_BG);
            ok.setGravity(Gravity.CENTER);
            ok.setPadding(0, Ui.dp(this, 18), 0, Ui.dp(this, 6));
            groups.addView(ok);
        }
        body.addView(groups);

        TextView foot = Ui.text(this,
                "健康分：100 起，弱每条 −8（上限 −40）、重复每组 −6"
                        + "（上限 −24）、久未更换每条 −3（上限 −18），下限 0；"
                        + "偏弱与疑似变体不扣分。久未更换按上次改密时刻估算，"
                        + "年龄只会低估。体检只读，结果不保存。",
                11f, Ui.TEXT_ON_BG_DIM);
        foot.setLineSpacing(0, 1.35f);
        foot.setPadding(Ui.dp(this, 4), Ui.dp(this, 16), Ui.dp(this, 4), 0);
        body.addView(foot);

        LinearLayout outer = Ui.pinnedTop(this, topWrap, scroll);
        Wallpaper.applyCurrent(outer, this);
        setContentView(outer);
        Ui.applySystemBarInsets(outer);
        Ui.useLightSystemBarIcons(this);

        // 动效第 10 项：分环扫过 + 分组卡 stagger（减动效全关）
        ring.animateToScore();
        if (Motion.mode(this) != Motion.OFF) {
            for (int i = 0; i < groups.getChildCount(); i++) {
                View child = groups.getChildAt(i);
                if (child.getClass() == View.class) continue;
                child.setAlpha(0f);
                child.animate().alpha(1f)
                        .setStartDelay((long) i * Motion.HEALTH_CARD_STAGGER_MS)
                        .setDuration(200)
                        .setInterpolator(
                                new android.view.animation.DecelerateInterpolator(1.6f))
                        .start();
            }
        }
        if (!hapticDone) {
            hapticDone = true;
            Motion.haptic(body); // 星M8：体检完成轻触觉一次
        }
        body.announceForAccessibility(
                "体检完成，健康分 " + report.score + " 分，" + report.summary());
    }

    private LinearLayout statCard(String label, int n) {
        LinearLayout card = Ui.card(this);
        card.setGravity(Gravity.CENTER_HORIZONTAL);
        TextView num = Ui.text(this, String.valueOf(n), 22f,
                n > 0 ? Ui.DANGER : Ui.OK);
        num.setTypeface(num.getTypeface(), android.graphics.Typeface.BOLD);
        num.setGravity(Gravity.CENTER);
        card.addView(num);
        TextView lab = Ui.text(this, label, 12f, Ui.TEXT_DIM);
        lab.setGravity(Gravity.CENTER);
        card.addView(lab);
        card.setContentDescription(label + " " + n);
        return card;
    }

    private TextView groupTitle(String s) {
        TextView t = Ui.labelOnBg(this, s, 13f);
        t.setBackground(Ui.roundRectStroke(Ui.CHIP_GLASS, 999,
                Ui.GLASS_LINE_DARK, 1, this));
        t.setPadding(Ui.dp(this, 12), Ui.dp(this, 6),
                Ui.dp(this, 12), Ui.dp(this, 6));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = Ui.dp(this, 16);
        lp.bottomMargin = Ui.dp(this, 8);
        t.setLayoutParams(lp);
        return t;
    }

    /** 清单行：标题 + 原因 + 固定 8 点掩码 + 去修改（跳详情，不在报告页改） */
    private View entryRow(final Entry e, String reason) {
        LinearLayout row = Ui.row(this);
        row.setPadding(0, Ui.dp(this, 8), 0, Ui.dp(this, 8));
        row.setMinimumHeight(Ui.dp(this, 48));
        LinearLayout texts = Ui.column(this);
        String title = e.title == null || e.title.isEmpty()
                ? "(未命名)" : e.title;
        TextView t = Ui.text(this, title, 15f, Ui.TEXT);
        t.setSingleLine(true);
        t.setEllipsize(android.text.TextUtils.TruncateAt.END);
        texts.addView(t);
        TextView r = Ui.text(this, reason + "  ·  ●●●●●●●●",
                12f, Ui.TEXT_DIM);
        texts.addView(r);
        row.addView(texts, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView go = Ui.pill(this, "去修改 ›", Ui.accent(this), 0x1A000000);
        row.addView(go);
        Ui.pressable(row);
        Ui.asButton(row, title + "，" + reason + "，去修改");
        row.setOnClickListener(v -> {
            Intent i = new Intent(this, DetailActivity.class);
            i.putExtra("entryId", e.id);
            startActivity(i);
        });
        return row;
    }

    private static String joinReasons(List<String> reasons) {
        StringBuilder sb = new StringBuilder();
        for (String r : reasons) {
            if (sb.length() > 0) sb.append("、");
            sb.append(r);
        }
        return sb.toString();
    }

    /** 健康分环：600ms ease-out 一次性扫过，减动效直接定格终值 */
    private static final class HealthRing extends View {
        private final int targetScore;
        private float shownScore;

        HealthRing(android.content.Context c, int score) {
            super(c);
            targetScore = score;
            shownScore = Motion.mode(c) == Motion.OFF ? score : 0;
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        }

        void animateToScore() {
            if (Motion.mode(getContext()) == Motion.OFF) {
                shownScore = targetScore;
                invalidate();
                return;
            }
            android.animation.ValueAnimator anim =
                    android.animation.ValueAnimator.ofFloat(0f, targetScore);
            anim.setDuration(Motion.HEALTH_RING_MS);
            anim.setInterpolator(
                    new android.view.animation.DecelerateInterpolator(1.6f));
            anim.addUpdateListener(a -> {
                shownScore = (Float) a.getAnimatedValue();
                invalidate();
            });
            anim.start();
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            float stroke = Ui.dp(getContext(), 10);
            RectF arc = new RectF(stroke, stroke,
                    getWidth() - stroke, getHeight() - stroke);
            Paint bg = new Paint(Paint.ANTI_ALIAS_FLAG);
            bg.setStyle(Paint.Style.STROKE);
            bg.setStrokeWidth(stroke);
            bg.setColor(0x1F000000);
            canvas.drawArc(arc, -90, 360, false, bg);
            Paint fg = new Paint(Paint.ANTI_ALIAS_FLAG);
            fg.setStyle(Paint.Style.STROKE);
            fg.setStrokeWidth(stroke);
            fg.setStrokeCap(Paint.Cap.ROUND);
            fg.setColor(targetScore >= 80 ? Ui.OK
                    : targetScore >= 50 ? Ui.WARN : Ui.DANGER);
            canvas.drawArc(arc, -90, shownScore / 100f * 360f, false, fg);
            Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);
            text.setColor(Ui.TEXT);
            text.setTextAlign(Paint.Align.CENTER);
            text.setFakeBoldText(true);
            text.setTextSize(Ui.dp(getContext(), 34));
            float y = getHeight() / 2f
                    - (text.descent() + text.ascent()) / 2f;
            canvas.drawText(String.valueOf(Math.round(shownScore)),
                    getWidth() / 2f, y, text);
        }
    }
}
