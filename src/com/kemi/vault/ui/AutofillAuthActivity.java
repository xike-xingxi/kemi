package com.kemi.vault.ui;

import android.app.Activity;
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
 */
public class AutofillAuthActivity extends BaseActivity {

    public static final String EXTRA_ENTRY_ID = "entryId";
    public static final String EXTRA_USERNAME_ID = "usernameId";
    public static final String EXTRA_PASSWORD_ID = "passwordId";
    public static final String EXTRA_EMAIL_ID = "emailId";
    public static final String EXTRA_PHONE_ID = "phoneId";
    public static final String EXTRA_TARGET = "target";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().setFlags(WindowManager.LayoutParams.FLAG_SECURE,
                WindowManager.LayoutParams.FLAG_SECURE);

        Intent in = getIntent();
        String entryId = in.getStringExtra(EXTRA_ENTRY_ID);
        final AutofillId usernameId = in.getParcelableExtra(EXTRA_USERNAME_ID);
        final AutofillId passwordId = in.getParcelableExtra(EXTRA_PASSWORD_ID);
        final AutofillId emailId = in.getParcelableExtra(EXTRA_EMAIL_ID);
        final AutofillId phoneId = in.getParcelableExtra(EXTRA_PHONE_ID);

        Vault v = App.get().getVault();
        // S2：离开超时到期按锁库处理
        if (v == null || App.get().isReauthDue()) {
            Toast.makeText(this, "可密还锁着，先打开可密解锁再回来填",
                    Toast.LENGTH_LONG).show();
            finish();
            return;
        }
        final Entry e = entryId == null ? null : v.findById(entryId);
        if (e == null) {
            finish();
            return;
        }

        String who = !e.username.isEmpty() ? e.username
                : (!e.email.isEmpty() ? e.email : e.phone);
        String msg = "把「" + (e.title.isEmpty() ? "未命名" : e.title) + "」"
                + (who.isEmpty() ? "" : " / " + who)
                + " 的账号密码填到当前页面？"
                + (in.getStringExtra(EXTRA_TARGET) == null ? ""
                   : "\n\n目标：" + in.getStringExtra(EXTRA_TARGET) + "\n核对一下是不是你要填的地方。");

        Ui.showSecure(new AlertDialog.Builder(this, Ui.dialogTheme(this))
                .setTitle("填入这条？")
                .setMessage(msg)
                .setPositiveButton("填入", (d, w) -> {
                    Dataset ds = KemiAutofillService.buildFilledDataset(
                            AutofillAuthActivity.this, e,
                            usernameId, passwordId, emailId, phoneId);
                    if (ds == null) {
                        finish();
                        return;
                    }
                    Intent result = new Intent();
                    result.putExtra(AutofillManager.EXTRA_AUTHENTICATION_RESULT, ds);
                    setResult(RESULT_OK, result);
                    finish();
                })
                .setNegativeButton("取消", (d, w) -> finish())
                .setOnCancelListener(d -> finish())
                .create());
    }
}
