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
 * 只读：在解锁态内存条目上算，不写库、不触发保存、结果不
 * 落盘不进日志。报告不展示明文密码，掩码固定 8 点不泄露
 * 真实长度；重复组只列标题。锁库即失效：onResume 复查
 * 验证时机，已锁送回解锁页（同设置页口径）。从详情改完
 * 密码返回时 onResume 重算刷新（1.8.4，REVIEW-183-A 残留）；
 * onCreate 后紧跟的首个 onResume 不重复算。
 *
 * 动效（星语 §5.5 第 10 项）：FULL 档健康分环 600ms
 * ease-out 一次性扫过、分组卡 stagger 淡入；FADE_ONLY
 * 环直接终值只淡入（星M10，不扫）、OFF 全关定格终值，
 * 读屏读终值。环 ValueAnimator 随 onPause 取消。体检
 * 完成轻触觉一次（星M8 四处之一，刷新不重复触）。
 */
public class HealthActivity extends BaseActivity {

    private boolean hapticDone = false;
    /** onCreate 已建过首屏，紧跟的首个 onResume 不重算 */
    private boolean firstResume = true;
    private HealthRing ring;
    private String lastSummary;
    private ScrollView healthScroll;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().setFlags(
                android.view.WindowManager.LayoutParams.FLAG_SECURE,
                android.view.WindowManager.LayoutParams.FLAG_SECURE);
        buildUi(true);
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (App.get().requireReauthIfNeeded() || !App.get().hasVault()) {
            startActivity(new Intent(this, UnlockActivity.class));
            finish();
            return;
        }
        // 从详情改完密码返回：重算刷新清单/分数。首个
        // onResume 紧跟 onCreate，跳过免得算两遍。
        if (firstResume) {
            firstResume = false;
            return;
        }
        int keepY = healthScroll == null ? 0 : healthScroll.getScrollY();
        buildUi(false);
        if (healthScroll != null && keepY > 0) {
            final int y = keepY;
            healthScroll.post(() -> healthScroll.scrollTo(0, y));
        }
    }

    @Override
    protected void onPause() {
        // 星M10：环 ValueAnimator 纳入 onPause 管理，
        // 切后台不继续跑（BaseActivity 只清 ViewPropertyAnimator）
        if (ring != null) ring.cancelAnim();
        super.onPause();
    }

    /** animate=true 只给首屏：环扫过+stagger+触觉+播报 */
    private void buildUi(boolean animate) {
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

        LinearLayout back = Ui.backButton(this);
        back.setOnClickListener(v -> finish());
        View topWrap = Ui.topBar(this, back, "密码体检", null);
        topWrap.setPadding(pad, Ui.dp(this, 6), pad, Ui.dp(this, 2));

        ScrollView scroll = new ScrollView(this);
        healthScroll = scroll;
        LinearLayout body = Ui.column(this);
        body.setPadding(pad, Ui.dp(this, 4), pad, Ui.dp(this, 32));
        scroll.addView(body, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));

        TextView sub = Ui.text(this,
                "只读体检，不改任何密码；弱/重复/久未更换（365 天）",
                Ui.T_LABEL, Ui.TEXT_ON_BG_DIM);
        sub.setPadding(Ui.dp(this, 4), 0, 0, Ui.dp(this, 10));
        Ui.onBgBackdrop(sub, Ui.R_BTN); // 星V2/V5
        body.addView(sub);

        // 健康分大卡：环 + 分数 + 条目数
        LinearLayout scoreCard = Ui.card(this);
        scoreCard.setGravity(Gravity.CENTER_HORIZONTAL);
        ring = new HealthRing(this, report.score, report.total == 0);
        int ringSize = Ui.dp(this, 132);
        scoreCard.addView(ring, new LinearLayout.LayoutParams(
                ringSize, ringSize));
        TextView scoreText = Ui.text(this,
                report.total == 0 ? "还没有可体检的密码"
                        : report.allHealthy()
                        ? "全部健康 · 共 " + report.total + " 条"
                        : "共体检 " + report.total + " 条",
                Ui.T_BUTTON, Ui.TEXT);
        scoreText.setTypeface(scoreText.getTypeface(),
                android.graphics.Typeface.BOLD);
        scoreText.setGravity(Gravity.CENTER);
        scoreText.setContentDescription(report.total == 0
                ? "还没有可体检的密码，不计健康分"
                : "健康分 " + report.score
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
                    Ui.T_LABEL, Ui.TEXT_DIM);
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
                        Ui.T_BODY_S, Ui.TEXT_DIM));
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
                        Ui.T_BODY_S, Ui.TEXT_DIM));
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
                        "已约 " + s.days + " 天未更换（估算）"
                                + (s.severe ? " · 重点" : "")));
            }
            groups.addView(card);
        }
        if (report.allHealthy() && report.total > 0) {
            TextView ok = Ui.text(this,
                    "没有发现弱、重复或久未更换的密码。", Ui.T_BODY, Ui.TEXT_ON_BG);
            ok.setGravity(Gravity.CENTER);
            ok.setPadding(0, Ui.dp(this, 18), 0, Ui.dp(this, 6));
            Ui.onBgBackdrop(ok, Ui.R_BTN); // 星V2/V5
            groups.addView(ok);
        }
        body.addView(groups);

        TextView foot = Ui.text(this,
                "健康分：100 起，弱每条 −8（上限 −40）、重复每组 −6"
                        + "（上限 −24）、久未更换每条 −3（上限 −18），下限 0；"
                        + "偏弱与疑似变体不扣分；没有可体检密码时不计分。"
                        + "久未更换按上次改密时刻估算，首次设密、导入"
                        + "时刻等会让年龄高估或低估，只作参考。"
                        + "体检只读，结果不保存。",
                Ui.T_CAPTION, Ui.TEXT_ON_BG_DIM);
        foot.setLineSpacing(0, 1.35f);
        foot.setPadding(Ui.dp(this, 4), Ui.dp(this, 16), Ui.dp(this, 4), 0);
        Ui.onBgBackdrop(foot, Ui.R_BTN); // 星V2/V5
        body.addView(foot);

        LinearLayout outer = Ui.pinnedTop(this, topWrap, scroll);
        Wallpaper.applyCurrent(outer, this);
        setContentView(outer);
        Ui.applySystemBarInsets(outer);
        Ui.useLightSystemBarIcons(this);

        // 动效第 10 项：首屏分环扫过 + 分组卡 stagger；
        // 刷新重建直接终值不重播（星M10/OFF 全关同口径）
        if (animate) {
            ring.animateToScore();
        } else {
            ring.showFinal();
        }
        if (animate && Motion.mode(this) != Motion.OFF) {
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
        if (animate && !hapticDone) {
            hapticDone = true;
            Motion.haptic(body); // 星M8：体检完成轻触觉一次
        }
        String summary = report.summary();
        if (animate || !summary.equals(lastSummary)) {
            body.announceForAccessibility(report.total == 0
                    ? "体检完成，" + summary
                    : "体检完成，健康分 " + report.score + " 分，" + summary);
        }
        lastSummary = summary;
    }

    private LinearLayout statCard(String label, int n) {
        LinearLayout card = Ui.card(this);
        card.setGravity(Gravity.CENTER_HORIZONTAL);
        TextView num = Ui.text(this, String.valueOf(n), Ui.T_STAT,
                n > 0 ? Ui.DANGER : Ui.OK);
        num.setTypeface(num.getTypeface(), android.graphics.Typeface.BOLD);
        num.setGravity(Gravity.CENTER);
        card.addView(num);
        TextView lab = Ui.text(this, label, Ui.T_LABEL, Ui.TEXT_DIM);
        lab.setGravity(Gravity.CENTER);
        card.addView(lab);
        card.setContentDescription(label + " " + n);
        return card;
    }

    private TextView groupTitle(String s) {
        TextView t = Ui.labelOnBg(this, s, Ui.T_BODY_S);
        t.setBackground(Ui.roundRectStroke(Ui.CHIP_GLASS, Ui.R_PILL,
                Ui.GLASS_LINE_DARK, 1, this));
        // 1.9.6 同类扫：体检分区名上下空白收紧（胶囊内距 6→3、
        // 外距 16/8→4/2），与设置页紧贴口径一致
        t.setPadding(Ui.dp(this, 12), Ui.dp(this, 3),
                Ui.dp(this, 12), Ui.dp(this, 3));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = Ui.dp(this, 4);
        lp.bottomMargin = Ui.dp(this, 2);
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
        TextView t = Ui.text(this, title, Ui.T_BUTTON, Ui.TEXT);
        t.setSingleLine(true);
        t.setEllipsize(android.text.TextUtils.TruncateAt.END);
        texts.addView(t);
        TextView r = Ui.text(this, reason + "  ·  ●●●●●●●●",
                Ui.T_LABEL, Ui.TEXT_DIM);
        texts.addView(r);
        row.addView(texts, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView go = Ui.pill(this, "去修改", Ui.accent(this), 0x1A000000);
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

    /**
     * 健康分环：FULL 档 600ms ease-out 一次性扫过；
     * FADE_ONLY 直接终值只淡入、OFF 定格终值（星M10）。
     * 空库不显 100：环面画「—」、弧长 0，不计分口径与
     * 副标题文案一致。
     */
    private static final class HealthRing extends View {
        private final int targetScore;
        private final boolean empty;
        private float shownScore;
        private android.animation.ValueAnimator anim;

        HealthRing(android.content.Context c, int score, boolean empty) {
            super(c);
            targetScore = score;
            this.empty = empty;
            shownScore = Motion.mode(c) == Motion.FULL && !empty
                    ? 0 : score;
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        }

        void animateToScore() {
            int mode = Motion.mode(getContext());
            if (mode == Motion.OFF || empty) {
                showFinal();
                return;
            }
            if (mode == Motion.FADE_ONLY) {
                // 低端只淡入淡出：环面终值，整环淡入
                showFinal();
                Motion.fadeIn(this, 200);
                return;
            }
            cancelAnim();
            anim = android.animation.ValueAnimator.ofFloat(0f, targetScore);
            anim.setDuration(Motion.HEALTH_RING_MS);
            anim.setInterpolator(
                    new android.view.animation.DecelerateInterpolator(1.6f));
            anim.addUpdateListener(a -> {
                shownScore = (Float) a.getAnimatedValue();
                invalidate();
            });
            anim.start();
        }

        void showFinal() {
            cancelAnim();
            shownScore = targetScore;
            invalidate();
        }

        /** onPause 调用：取消在跑的扫环并落终值 */
        void cancelAnim() {
            if (anim != null) {
                anim.cancel();
                anim = null;
                shownScore = targetScore;
                invalidate();
            }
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
            if (!empty) {
                canvas.drawArc(arc, -90, shownScore / 100f * 360f, false, fg);
            }
            Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);
            text.setColor(Ui.TEXT);
            text.setTextAlign(Paint.Align.CENTER);
            text.setFakeBoldText(true);
            // 环面数字随字体缩放但封顶 1.3 倍：环径固定
            // 132dp，2 倍字体下 68sp 会溢出环面（大字体不撑破）
            float fontScale = getContext().getResources()
                    .getConfiguration().fontScale;
            text.setTextSize(Ui.dp(getContext(),
                    34f * Math.min(fontScale, 1.3f)));
            float y = getHeight() / 2f
                    - (text.descent() + text.ascent()) / 2f;
            canvas.drawText(empty ? "—"
                            : String.valueOf(Math.round(shownScore)),
                    getWidth() / 2f, y, text);
        }
    }
}
