package com.kemi.vault.ui;

import android.app.AlertDialog;
import android.content.Intent;
import android.os.Bundle;
import android.service.autofill.Dataset;
import android.view.WindowManager;
import android.view.autofill.AutofillId;
import android.view.autofill.AutofillManager;
import android.widget.Toast;

import com.kemi.vault.App;
import com.kemi.vault.autofill.KemiAutofillService;
import com.kemi.vault.data.Entry;
import com.kemi.vault.data.Vault;

/**
 * 自动填充的认证关口。
 *
 * 填充选项（Dataset）上挂了 setAuthentication，指向这里。
 * 用户在别的 APP 里点了一条可密的填充候选，系统先把这个页面拉起来，
 * 本人点「填入」确认后，才把带真实值的 Dataset 作为认证结果回传，
 * 系统这时才真正往表单里填。
 *
 * 库锁着的时候不硬撑：提示先去解锁，本次填充取消。
 * （解锁页的成功路径是跳主页，没法把结果链回 autofill，所以不代劳。）
 *
 * 星语 B1 补修：锁定判定不能只在 onCreate 查一次。宽限期内弹出
 * 确认框、切走超过自动锁定档位、回来点「填入」——旧版直接用
 * onCreate 捕获的明文条目回填，自动锁定被绕过。现在三道复查：
 * onResume 回前台时查、点「填入」时查、服务侧组装 Dataset 前
 * 再查（KemiAutofillService.buildFilledDataset）；条目按 id
 * 现取，不持有捕获的明文引用。任一到期：取消回填、锁库、
 * 提示回可密解锁，本次填充作废。
 */
public class AutofillAuthActivity extends BaseActivity {

    public static final String EXTRA_ENTRY_ID = "entryId";
    public static final String EXTRA_USERNAME_ID = "usernameId";
    public static final String EXTRA_PASSWORD_ID = "passwordId";
    public static final String EXTRA_EMAIL_ID = "emailId";
    public static final String EXTRA_PHONE_ID = "phoneId";
    public static final String EXTRA_TARGET = "target";
    /** 实际请求填充的 App 包名（A4：与目标域名一起显示供核对） */
    public static final String EXTRA_PACKAGE = "actPackage";

    private String entryId;
    private AutofillId usernameId;
    private AutofillId passwordId;
    private AutofillId emailId;
    private AutofillId phoneId;
    private AlertDialog dialog;
    /** onCreate 已判定不可填并 finish，onResume 别再重复提示 */
    private boolean rejected;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().setFlags(WindowManager.LayoutParams.FLAG_SECURE,
                WindowManager.LayoutParams.FLAG_SECURE);

        Intent in = getIntent();
        entryId = in.getStringExtra(EXTRA_ENTRY_ID);
        usernameId = in.getParcelableExtra(EXTRA_USERNAME_ID);
        passwordId = in.getParcelableExtra(EXTRA_PASSWORD_ID);
        emailId = in.getParcelableExtra(EXTRA_EMAIL_ID);
        phoneId = in.getParcelableExtra(EXTRA_PHONE_ID);

        Vault v = App.get().getVault();
        // S2：离开超时到期按锁库处理；闲置到期同样不填
        if (v == null || !App.get().canFillNow()) {
            rejected = true;
            cancelFill(true);
            return;
        }
        final Entry e = entryId == null ? null : v.findActiveById(entryId);
        if (e == null) {
            rejected = true;
            setResult(RESULT_CANCELED);
            finish();
            return;
        }

        String who = !e.username.isEmpty() ? e.username
                : (!e.email.isEmpty() ? e.email : e.phone);
        String target = in.getStringExtra(EXTRA_TARGET);
        String actPkg = in.getStringExtra(EXTRA_PACKAGE);
        StringBuilder msgSb = new StringBuilder();
        msgSb.append("把「").append(e.title.isEmpty() ? "未命名" : e.title).append("」");
        if (!who.isEmpty()) msgSb.append(" / ").append(who);
        msgSb.append(" 的账号密码填到当前页面？");
        if (target != null || actPkg != null) {
            msgSb.append("\n\n");
            if (target != null) msgSb.append("目标：").append(target).append("\n");
            // A4：域名之外同时报实际包名——内嵌 WebView 骗
            // 候选时域名看着对、包名对不上，用户能看出来
            if (actPkg != null) msgSb.append("来自应用：").append(actPkg).append("\n");
            msgSb.append("核对一下是不是你要填的地方。");
        }
        String msg = msgSb.toString();

        dialog = Ui.showSecure(new AlertDialog.Builder(this, Ui.dialogTheme(this))
                .setTitle("填入这条？")
                .setMessage(msg)
                .setPositiveButton("填入", (d, w) -> confirmFill())
                .setNegativeButton("取消", (d, w) -> {
                    setResult(RESULT_CANCELED);
                    finish();
                })
                .setOnCancelListener(d -> {
                    setResult(RESULT_CANCELED);
                    finish();
                })
                .create());
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (rejected || isFinishing()) return;
        // B1：切后台停留超时后回来，确认框还在，但已经不许填了。
        // 注意本方法在 App 的 onActivityResumed 回调（touchActivity
        // 刷新闲置计时）之前执行，闲置到期在这里查得到。
        if (!App.get().canFillNow()) {
            cancelFill(true);
        }
    }

    /** 点「填入」：现查锁定、按 id 现取条目，再组装回填 */
    private void confirmFill() {
        if (!App.get().canFillNow()) {
            cancelFill(true);
            return;
        }
        Vault v = App.get().getVault();
        Entry e = (v == null || entryId == null)
                ? null : v.findActiveById(entryId);
        if (e == null) {
            setResult(RESULT_CANCELED);
            finish();
            return;
        }
        Dataset ds = KemiAutofillService.buildFilledDataset(
                this, e, usernameId, passwordId, emailId, phoneId);
        if (ds == null) {
            // 服务侧复查没过（或条目无可填值）：同样取消，不回传
            cancelFill(!App.get().canFillNow());
            return;
        }
        Intent result = new Intent();
        result.putExtra(AutofillManager.EXTRA_AUTHENTICATION_RESULT, ds);
        setResult(RESULT_OK, result);
        finish();
    }

    /**
     * 取消本次填充。lock=true 表示因锁定到期取消：顺手把库
     * 真锁掉（明文清掉），用户回可密走解锁流程；不从这里
     * 硬拉解锁页劫持当前 APP 的任务栈，与 onCreate 锁库时
     * 的既有口径一致。
     */
    private void cancelFill(boolean lock) {
        if (dialog != null && dialog.isShowing()) dialog.dismiss();
        if (lock) {
            App.get().lock();
            Toast.makeText(this, "可密已超时锁定，先打开可密解锁再回来填",
                    Toast.LENGTH_LONG).show();
        }
        setResult(RESULT_CANCELED);
        finish();
    }
}
