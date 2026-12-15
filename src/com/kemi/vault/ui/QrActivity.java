package com.kemi.vault.ui;

import android.app.Activity;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import com.kemi.vault.App;
import com.kemi.vault.data.Entry;
import com.kemi.vault.data.Vault;
import com.kemi.vault.qr.QrEncoder;
import com.kemi.vault.transfer.QrPayload;

/**
 * 把一条记录显示成二维码，用另一台设备扫走。
 *
 * 走的是「一条一条传」的路子。整库传还是走导出的加密文件。
 */
public class QrActivity extends BaseActivity {

    public static final String EXTRA_ENTRY_ID = "entryId";

    /** 二维码在屏幕上画多大（dp） */
    private static final int QR_SIZE_DP = 260;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        // 码里是明文凭据，不许截图/进最近任务缩略图
        getWindow().setFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE,
                android.view.WindowManager.LayoutParams.FLAG_SECURE);

        String id = getIntent().getStringExtra(EXTRA_ENTRY_ID);
        Vault v = App.get().getVault();
        if (v == null) { finish(); return; }
        Entry e = id == null ? null : v.findById(id);
        if (e == null) { finish(); return; }

        buildUi(e);
    }

    @Override
    protected void onResume() {
        super.onResume();
        // 码里是明文凭据：离开太久被自动锁定后，这一页不能还开着，
        // 更不能还能点「复制这条的内容」。跟其他页面一样送回解锁页
        if (App.get().requireReauthIfNeeded()) {
            startActivity(new android.content.Intent(this,
                    com.kemi.vault.ui.UnlockActivity.class));
            finish();
            return;
        }
        if (!App.get().hasVault()) { finish(); return; }
    }

    private void buildUi(Entry e) {
        ScrollView scroll = new ScrollView(this);

        LinearLayout root = Ui.column(this);
        int pad = Ui.dp(this, 18);
        root.setPadding(pad, Ui.dp(this, 4), pad, Ui.dp(this, 32));
        root.setGravity(Gravity.CENTER_HORIZONTAL);
        scroll.addView(root, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // 顶栏：固定在滚动区外面，标题居中
        LinearLayout back = Ui.backButton(this);
        back.setOnClickListener(x -> finish());
        View top = Ui.topBar(this, back, "传一条", null);
        top.setPadding(pad, Ui.dp(this, 16), pad, Ui.dp(this, 8));

        root.addView(Ui.spacer(this, 6));

        // 标题区进深玻璃面板（滚动区内只染色）
        LinearLayout headBox = Ui.column(this);
        int hp = Ui.dp(this, 16);
        headBox.setPadding(hp, hp, hp, hp);
        String title = e.title.isEmpty() ? "这条记录" : e.title;
        TextView t = Ui.labelOnBg(this, title, Ui.T_APP_TITLE); t.setSingleLine(true); t.setEllipsize(android.text.TextUtils.TruncateAt.END);
        headBox.addView(t);

        String sub = !e.username.isEmpty() ? e.username : e.email;
        if (!sub.isEmpty()) {
            TextView st = Ui.text(this, sub, Ui.T_BODY_S, Ui.TEXT_ON_BG_DIM); st.setSingleLine(true); st.setEllipsize(android.text.TextUtils.TruncateAt.END);
            st.setPadding(0, Ui.dp(this, 4), 0, 0);
            headBox.addView(st);
        }
        root.addView(Ui.glassPanel(this, headBox, false, false),
                new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT));

        root.addView(Ui.spacer(this, 20));

        // 二维码（v3：编码带该条的分类定义，置顶/包名/软删状态
        // 一并带上，接收端走合并判定；B-1 分类门控开时才灌 SP 定义）
        Vault vault = App.get().getVault();
        com.kemi.vault.data.Category cat = null;
        if (vault != null && vault.isUnlocked()) {
            com.kemi.vault.data.FieldStore.reconcileCategories(this, vault);
            cat = vault.categoryById(e.categoryId);
            // 未知 categoryId 不按 type 撞本地分类定义（建议 3）
            if (cat == null && (e.categoryId == null || e.categoryId.isEmpty())) {
                cat = vault.categoryByNumber(e.type);
            }
        }
        String payload = QrPayload.encode(e, cat);

        LinearLayout qrCard = Ui.card(this);
        qrCard.setBackground(Ui.roundRect(0xFFFFFFFF, Ui.R_CARD, this));
        int qp = Ui.dp(this, 14);
        qrCard.setPadding(qp, qp, qp, qp);
        qrCard.setGravity(Gravity.CENTER);

        ImageView iv = new ImageView(this);
        // U11：小屏/分屏不溢出
        int screenWdp = (int) (getResources().getDisplayMetrics().widthPixels
                / getResources().getDisplayMetrics().density);
        int qrDp = Math.min(QR_SIZE_DP, Math.max(160, screenWdp - 64));
        final int sizePx = Ui.dp(this, qrDp);
        iv.setContentDescription("「" + title + "」的二维码");
        // 1.8.9 骨架占位：编码在后台时先给同尺寸灰面+脉冲，
        // 码到位停脉冲换图（减动效静态灰面）
        iv.setBackground(Ui.roundRect(0x14000000, Ui.R_CARD, this));
        Motion.pulse(iv);
        qrCard.addView(iv, new LinearLayout.LayoutParams(sizePx, sizePx));
        TextView qrStatus = Ui.text(this, "正在生成二维码…", Ui.T_BODY_S, Ui.TEXT_DIM);
        qrStatus.setGravity(Gravity.CENTER);
        qrCard.addView(qrStatus);
        if (payload == null) {
            // 星N21：编码失败显式报错，不画空码
            Motion.stopPulse(iv);
            qrStatus.setText("这条记录编码失败，没法生成二维码。改用「导出加密库」整个传吧。");
            qrStatus.setTextColor(Ui.DANGER);
        } else {
            // 星P4：编码+渲染移后台线程，主线程只占位
            new Thread(() -> {
                Bitmap bmp = null;
                try {
                    boolean[][] modules = QrEncoder.encode(payload);
                    bmp = renderQr(modules, sizePx);
                } catch (Exception ignored) {
                }
                final Bitmap fBmp = bmp;
                runOnUiThread(() -> {
                    if (isFinishing()) return;
                    Motion.stopPulse(iv);
                    if (fBmp != null) {
                        iv.setBackground(null);
                        iv.setImageBitmap(fBmp);
                        Motion.crossFade(iv, Motion.CHIP_MS);
                        qrStatus.setVisibility(android.view.View.GONE);
                    } else {
                        qrStatus.setText("这条内容太长，塞不进一个二维码。\n改用「导出加密库」整个传吧。");
                        qrStatus.setTextColor(Ui.DANGER);
                    }
                });
            }).start();
        }

        int qrCardWidth = ViewGroup.LayoutParams.WRAP_CONTENT;
        LinearLayout.LayoutParams qcLp = new LinearLayout.LayoutParams(
                qrCardWidth, ViewGroup.LayoutParams.WRAP_CONTENT);
        qcLp.gravity = Gravity.CENTER_HORIZONTAL;
        root.addView(qrCard, qcLp);

        root.addView(Ui.spacer(this, 16));

        TextView hint = Ui.text(this,
            "1. 在新设备上用任意扫码工具扫这个码\n"
            + "2. 把扫到的文字复制下来\n"
            + "3. 打开可密主页点「导入」，粘贴进去\n"
            + "不要通过聊天软件发送这段文字——里面是明文密码。",
            Ui.T_BODY_S, Ui.TEXT_ON_BG_DIM);
        hint.setGravity(Gravity.CENTER);
        hint.setLineSpacing(0, 1.35f);
        Ui.onBgBackdrop(hint, Ui.R_BTN); // 星V2/V5
        root.addView(hint);

        root.addView(Ui.spacer(this, 12));

        TextView copyText = Ui.secondaryButton(this, "复制文字（粘到新设备导入）");
        Ui.pressable(copyText);
        copyText.setOnClickListener(x -> {
            if (payload == null) {
                Toast.makeText(this, "编码失败，没有可复制的内容",
                        Toast.LENGTH_SHORT).show();
                return;
            }
            // 走 ClipboardUtil：这份内容含明文密码，到期自动清
            com.kemi.vault.util.ClipboardUtil.copy(this, "可密记录", payload);
            Toast.makeText(this, "已复制，粘到新设备的「导入」里",
                    Toast.LENGTH_SHORT).show();
        });
        LinearLayout.LayoutParams ctLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        root.addView(copyText, ctLp);

        root.addView(Ui.spacer(this, 20));

        // 明示内容里有什么
        LinearLayout infoCard = Ui.card(this);
        infoCard.addView(Ui.labelInCard(this, "这个码里装了什么"));
        StringBuilder sb = new StringBuilder();
        if (!e.username.isEmpty()) sb.append("· 账号\n");
        if (!e.email.isEmpty()) sb.append("· 邮箱\n");
        if (!e.phone.isEmpty()) sb.append("· 手机\n");
        if (!e.password.isEmpty()) sb.append("· 密码\n");
        if (!e.urls.isEmpty()) sb.append("· ").append(e.urls.size()).append(" 个网址\n");
        if (!e.totpSecret.isEmpty()) sb.append("· 动态验证码密钥\n");
        if (e.custom != null && !e.custom.isEmpty()) sb.append("· 自定义字段\n");
        if (!e.notes.isEmpty()) sb.append("· 备注\n");
        if (cat != null && cat.name != null && !cat.name.isEmpty()) {
            sb.append("· 分类「").append(cat.name).append("」\n");
        }
        if (e.pinned) sb.append("· 置顶状态\n");
        if (e.packageNames != null && !e.packageNames.isEmpty()) {
            sb.append("· 关联的 App 包名 ").append(e.packageNames.size())
                    .append(" 个\n");
        }
        if (e.isDeleted()) sb.append("· 已在回收站（对方收到也会进回收站）\n");
        TextView info = Ui.text(this, sb.length() == 0 ? "（无内容）" : sb.toString().trim(),
            Ui.T_BODY_S, Ui.TEXT);
        info.setLineSpacing(0, 1.45f);
        info.setPadding(0, Ui.dp(this, 6), 0, Ui.dp(this, 2));
        infoCard.addView(info);

        TextView warn = Ui.text(this,
            "注意：二维码里的内容是明文的。别人扫了就能看到，\n"
            + "别在有摄像头的场合打开，也别截图发出去。",
            Ui.T_LABEL, Ui.WARN);
        warn.setPadding(0, Ui.dp(this, 10), 0, 0);
        warn.setLineSpacing(0, 1.35f);
        infoCard.addView(warn);

        LinearLayout.LayoutParams infoLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        root.addView(infoCard, infoLp);

        LinearLayout outer = Ui.pinnedTop(this, top, scroll);
        outer.setBackground(com.kemi.vault.ui.Wallpaper.create(this,
                com.kemi.vault.ui.Wallpaper.current(this)));
        setContentView(outer);
        Ui.applySystemBarInsets(outer);
        Ui.useLightSystemBarIcons(this);
    }

    /** 把模块矩阵画成位图。每个模块用整数像素，画出来边缘才不会糊。 */
    private Bitmap renderQr(boolean[][] modules, int sizePx) {
        int n = modules.length;
        // 静默区 4 个模块（total=n+8，两边各 4）
        int total = n + 8;
        int scale = Math.max(1, sizePx / total);
        int dim = total * scale;

        Bitmap bmp = Bitmap.createBitmap(dim, dim, Bitmap.Config.ARGB_8888);
        int[] pixels = new int[dim * dim];
        for (int i = 0; i < pixels.length; i++) pixels[i] = Color.WHITE;

        int off = 4 * scale;
        for (int y = 0; y < n; y++) {
            for (int x = 0; x < n; x++) {
                if (!modules[y][x]) continue;
                int px = off + x * scale;
                int py = off + y * scale;
                for (int dy = 0; dy < scale; dy++) {
                    int row = (py + dy) * dim;
                    for (int dx = 0; dx < scale; dx++) {
                        pixels[row + px + dx] = Color.BLACK;
                    }
                }
            }
        }
        bmp.setPixels(pixels, 0, dim, 0, 0, dim, dim);
        return bmp;
    }

    @Override
    public void onBackPressed() {
        finish();
    }
}
