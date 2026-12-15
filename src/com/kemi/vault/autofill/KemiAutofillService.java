package com.kemi.vault.autofill;

import android.app.assist.AssistStructure;
import android.os.Build;
import android.service.autofill.Dataset;
import android.service.autofill.FillCallback;
import android.service.autofill.FillRequest;
import android.service.autofill.FillResponse;
import android.service.autofill.SaveCallback;
import android.service.autofill.SaveInfo;
import android.service.autofill.SaveRequest;
import android.view.autofill.AutofillId;
import android.view.autofill.AutofillValue;

import com.kemi.vault.App;
import com.kemi.vault.Prefs;
import com.kemi.vault.data.Entry;
import com.kemi.vault.data.Vault;

import java.util.ArrayList;
import java.util.List;

/**
 * 可密的自动填充服务。
 *
 * 做的事只有三件：
 *   1. 别的 APP / 浏览器弹出登录框，系统来问"你这儿有没有能填的"
 *   2. 可密从加密库里找出匹配的条目，做成可点的选项
 *   3. 用户真正登录成功后，系统回调问"要不要存这个新密码"
 *
 * 注意第 3 条：不是用户敲完密码就存，是系统确认表单提交了才回调。
 * 而且可密不只管存，还要先问用户——避免把打错的密码存进库里。
 */
public class KemiAutofillService extends android.service.autofill.AutofillService {


    @Override
    public void onFillRequest(FillRequest request,
                              android.os.CancellationSignal cancellationSignal,
                              FillCallback callback) {
        try {
            AssistStructure structure = request.getFillContexts()
                    .get(request.getFillContexts().size() - 1).getStructure();

            Vault vault = App.get().getVault();
            // S2：离开超时到期按锁库处理，候选不再出现；
            // 闲置到期同样（分屏 pause 不 stop 时离开线不走，
            // 只看离开线会漏，星语附带项）
            boolean locked = vault == null || !App.get().canFillNow();

            // 本 APP 自己的页面一律不管。
            // 可密是密码管理器，新建/编辑页里全是密码框，
            // 系统会把它们当成登录表单弹填充 —— 这对用户毫无意义，
            // 还会把上一条记录的密码糊进新建页。
            String selfPkg = getPackageName();
            String actPkg = structure.getActivityComponent() == null
                    ? "" : structure.getActivityComponent().getPackageName();
            if (selfPkg.equals(actPkg)) {
                callback.onSuccess(null);
                return;
            }

            List<FieldInfo> fields = parseFields(structure);
            if (fields.isEmpty()) {
                callback.onSuccess(null);
                return;
            }

            AutofillId usernameId = null;
            AutofillId passwordId = null;
            AutofillId emailId = null;
            AutofillId phoneId = null;
            FieldInfo passwordField = null;

            // 先单独把密码框定下来。
            // 之前是一遍扫描，谁在前面谁先占位；某些页面的密码框
            // 排在账号框前面、或者 inputType 判得不准，就会把密码
            // 填到本来该放账号的框里。分两遍扫，密码永远是密码。
            // 星N4：改密表单填充选当前密码框，不糊新密码框
            java.util.List<FieldInfo> pwFields = new java.util.ArrayList<>();
            for (FieldInfo f : fields) {
                if (f.isPassword) pwFields.add(f);
            }
            if (!pwFields.isEmpty()) {
                int[] kinds = new int[pwFields.size()];
                for (int i = 0; i < kinds.length; i++) kinds[i] = pwFields.get(i).kind;
                passwordField = pwFields.get(
                        AutofillMatcher.chooseFillPasswordIndex(kinds));
                passwordId = passwordField.id;
            }
            // 1.8.8 A4：域名与字段绑定。候选域名只认密码框
            // 祖先链上的 webDomain（无密码框时认账号/邮箱框的），
            // 不再全结构取第一个 webDomain——恶意 App 内嵌隐藏
            // WebView 加载银行站 + 原生密码框，骗不到银行候选；
            // 账号/邮箱/手机框也只收与密码框同域（或同为原生）
            // 的，凭据不跨子树填。
            String boundDomain = passwordField != null
                    ? passwordField.webDomain : null;
            if (passwordField == null) {
                for (FieldInfo f : fields) {
                    if (!f.isPassword && !f.isUrl
                            && (f.isUsername || f.isEmail)) {
                        boundDomain = f.webDomain;
                        break;
                    }
                }
            }
            for (FieldInfo f : fields) {
                if (f.isPassword || f.isUrl) continue;
                if (!sameDomain(f.webDomain, boundDomain)) continue;
                if (f.isEmail && emailId == null) emailId = f.id;
                else if (f.isPhone && phoneId == null) phoneId = f.id;
                else if (f.isUsername && usernameId == null) usernameId = f.id;
            }

            // 没有密码框，不是登录表单，不管
            if (passwordId == null && usernameId == null && emailId == null) {
                callback.onSuccess(null);
                return;
            }

            // v3：域名与包名分开判定——密码框在 webDomain 子树
            // 里只认该域名，不在（原生 App）才按包名精确匹配
            String webDomain = boundDomain;
            String query = webDomain != null && !webDomain.isEmpty() ? webDomain : actPkg;

            FillResponse.Builder resp = new FillResponse.Builder();
            int shown = 0;
            if (!locked) {
                List<Entry> candidates = AutofillMatcher.findCandidates(
                        vault.entries(), webDomain, actPkg);
                for (Entry e : candidates) {
                    if (shown >= 8) break;
                    Dataset ds = buildAuthDataset(this, e, usernameId, passwordId, emailId, phoneId, query, actPkg);
                    if (ds != null) {
                        resp.addDataset(ds);
                        shown++;
                    }
                }
            }
            // F10：无候选/锁库时也挂 SaveInfo（save-only 响应），新站点登录才能被抓到待确认
            if (passwordId != null) {
                SaveInfo.Builder save = new SaveInfo.Builder(
                        SaveInfo.SAVE_DATA_TYPE_PASSWORD,
                        new AutofillId[]{passwordId});
                // 星N3：setOptionalIds 是覆盖语义，连调两次只剩
                // 最后一个——合并成一个数组一次传入（账号/邮箱/
                // 手机 + 其余密码框，改密保存要拿到新密码值）
                java.util.List<AutofillId> optional = new java.util.ArrayList<>();
                if (usernameId != null) optional.add(usernameId);
                if (emailId != null) optional.add(emailId);
                if (phoneId != null) optional.add(phoneId);
                for (FieldInfo f : pwFields) {
                    if (!f.id.equals(passwordId)
                            && sameDomain(f.webDomain, boundDomain)) {
                        optional.add(f.id);
                    }
                }
                if (!optional.isEmpty()) {
                    save.setOptionalIds(optional.toArray(new AutofillId[0]));
                }
                resp.setSaveInfo(save.build());
                callback.onSuccess(resp.build());
                return;
            }
            callback.onSuccess(shown > 0 ? resp.build() : null);

        } catch (Exception e) {
            // 只记异常类名，不记任何页面内容/凭据
            android.util.Log.w("KemiAutofill", "onFillRequest: "
                    + e.getClass().getSimpleName());
            callback.onSuccess(null);
        }
    }

    /**
     * 从 AssistStructure 里把有意义的输入框全挑出来。
     *
     * AssistStructure 是一棵 view 树，要递归走。每个 ViewNode 上带着
     * autofillId（系统用来定位这个框的）和 inputType / hint / idEntry。
     */
    private List<FieldInfo> parseFields(AssistStructure structure) {
        List<FieldInfo> out = new ArrayList<>();
        int n = structure.getWindowNodeCount();
        for (int i = 0; i < n; i++) {
            AssistStructure.ViewNode root = structure.getWindowNodeAt(i).getRootViewNode();
            walk(root, out, null);
        }
        return out;
    }

    /**
     * 递归挑字段，并把祖先链 webDomain 随字段记录（A4）：
     * 节点自己有 webDomain 就用自己的（内嵌 WebView 的域名），
     * 没有就继承祖先的；都不在 webDomain 子树内为 null（原生）。
     */
    private void walk(AssistStructure.ViewNode node, List<FieldInfo> out,
                      String inheritedDomain) {
        if (node == null) return;
        String own = node.getWebDomain();
        String domain = own != null && !own.isEmpty() ? own : inheritedDomain;

        AutofillId id = node.getAutofillId();
        if (id != null) {
            // 保存回调要靠这个取值。以前 walk 只记了字段类型、从没读过值，
            // onSaveRequest 拿到的永远是 null，保存功能等于没做过。
            AutofillValue av = node.getAutofillValue();
            CharSequence nodeValue = (av != null && av.isText()) ? av.getTextValue() : null;

            int inputType = node.getInputType();
            String hint = safe(node.getHint());
            String idEntry = safe(node.getIdEntry());
            String tag = node.getContentDescription() == null
                    ? "" : node.getContentDescription().toString();
            String className = safe(node.getClassName());

            boolean isInput = AutofillMatcher.isInputField(
                    className, inputType);

            if (isInput) {
                FieldInfo f = new FieldInfo();
                f.id = id;
                f.inputType = inputType;
                f.value = nodeValue;
                f.webDomain = domain;

                // T8：分类判定抽 AutofillMatcher.classifyField
                // 纯函数（逐分支对照原 walk，行为不变）；
                // autofillHints 语义优先（API26+ 才有）
                int packed = AutofillMatcher.classifyField(
                        inputType, hint, idEntry, tag,
                        android.os.Build.VERSION.SDK_INT >= 26
                                ? node.getAutofillHints() : null);
                f.kind = AutofillMatcher.kindOf(packed);
                f.isPassword = AutofillMatcher.hasFlag(
                        packed, AutofillMatcher.FLAG_PASSWORD);
                f.isEmail = AutofillMatcher.hasFlag(
                        packed, AutofillMatcher.FLAG_EMAIL);
                f.isPhone = AutofillMatcher.hasFlag(
                        packed, AutofillMatcher.FLAG_PHONE);
                f.isUrl = AutofillMatcher.hasFlag(
                        packed, AutofillMatcher.FLAG_URL);
                f.isUsername = AutofillMatcher.hasFlag(
                        packed, AutofillMatcher.FLAG_USERNAME);

                out.add(f);
            }
        }

        int children = node.getChildCount();
        for (int i = 0; i < children; i++) {
            walk(node.getChildAt(i), out, domain);
        }
    }

    /** 两字段是否同域：同为原生（null/空）或域名全等 */
    private static boolean sameDomain(String a, String b) {
        boolean aNative = a == null || a.isEmpty();
        boolean bNative = b == null || b.isEmpty();
        if (aNative || bNative) return aNative && bNative;
        return a.equalsIgnoreCase(b);
    }

    /**
     * 在库里找匹配的条目（委托 AutofillMatcher 纯函数核心）。
     * query 只当域名用；包名匹配走三参版，域名/包名不混用，
     * 防钓鱼域名与包名误填（规则见 AutofillMatcher 类注释）。
     */
    static List<Entry> findCandidates(List<Entry> entries, String query) {
        return AutofillMatcher.findCandidates(entries, query, null);
    }

    /** 原生 App 包名精确匹配版候选 */
    static List<Entry> findCandidates(List<Entry> entries, String webDomain, String packageName) {
        return AutofillMatcher.findCandidates(entries, webDomain, packageName);
    }

    /** 卡片上显示的文字：标题 · 账号 */
    private static String displayLabel(Entry e) {
        String label = e.title.isEmpty() ? e.subtitle() : e.title;
        if (label.isEmpty()) label = "可密";
        String sub = e.username.isEmpty() ? e.email : e.username;
        return sub.isEmpty() ? label : (label + "  ·  " + sub);
    }

    /**
     * 做「待认证」的填充选项：只有展示、没有真实值，
     * 并挂 setAuthentication。用户点了之后系统先拉起 AutofillAuthActivity，
     * 在那边确认过，才把 buildFilledDataset 的结果真正填进去。
     * 这样填充不再是「列表摆出来点一下就走」，多一道本人确认。
     */
    private Dataset buildAuthDataset(android.content.Context ctx, Entry e,
                                     AutofillId usernameId, AutofillId passwordId,
                                     AutofillId emailId, AutofillId phoneId, String target,
                                     String actPkg) {
        try {
            android.widget.RemoteViews presentation =
                    buildPresentation(ctx, displayLabel(e));
            Dataset.Builder b = new Dataset.Builder(presentation);

            boolean any = false;
            if (usernameId != null) { b.setValue(usernameId, null); any = true; }
            if (emailId != null) { b.setValue(emailId, null); any = true; }
            if (phoneId != null) { b.setValue(phoneId, null); any = true; }
            if (passwordId != null) { b.setValue(passwordId, null); any = true; }
            if (!any) return null;

            android.content.Intent intent = new android.content.Intent(
                    ctx, com.kemi.vault.ui.AutofillAuthActivity.class);
            intent.putExtra(com.kemi.vault.ui.AutofillAuthActivity.EXTRA_ENTRY_ID, e.id);
            if (target != null) intent.putExtra(com.kemi.vault.ui.AutofillAuthActivity.EXTRA_TARGET, target);
            // A4：认证框同时显示实际包名，域名对不上包名时用户能看出来
            if (actPkg != null && !actPkg.isEmpty()) intent.putExtra(
                    com.kemi.vault.ui.AutofillAuthActivity.EXTRA_PACKAGE, actPkg);
            if (usernameId != null) intent.putExtra(
                    com.kemi.vault.ui.AutofillAuthActivity.EXTRA_USERNAME_ID, usernameId);
            if (passwordId != null) intent.putExtra(
                    com.kemi.vault.ui.AutofillAuthActivity.EXTRA_PASSWORD_ID, passwordId);
            if (emailId != null) intent.putExtra(
                    com.kemi.vault.ui.AutofillAuthActivity.EXTRA_EMAIL_ID, emailId);
            if (phoneId != null) intent.putExtra(
                    com.kemi.vault.ui.AutofillAuthActivity.EXTRA_PHONE_ID, phoneId);

            android.app.PendingIntent pi = android.app.PendingIntent.getActivity(
                    ctx, e.id.hashCode(), intent,
                    android.app.PendingIntent.FLAG_MUTABLE
                            | android.app.PendingIntent.FLAG_UPDATE_CURRENT);
            b.setAuthentication(pi.getIntentSender());
            return b.build();
        } catch (Exception ex) {
            android.util.Log.w("KemiAutofill", "buildAuthDataset: "
                    + ex.getClass().getSimpleName());
            return null;
        }
    }

    /**
     * 把一条记录做成带真实值的填充 Dataset。
     * 只由 AutofillAuthActivity 在用户确认后调用（认证结果回传给系统）。
     *
     * 星语 B1 服务侧复查：组装真实值之前现查锁定状态，不只靠
     * Activity 那边查过——确认框切后台超时回来、或调用方漏查，
     * 这里都兜底返回 null，明文不出门。
     */
    public static Dataset buildFilledDataset(android.content.Context ctx, Entry e,
                                             AutofillId usernameId, AutofillId passwordId,
                                             AutofillId emailId, AutofillId phoneId) {
        if (e == null || e.isDeleted()
                || App.get() == null || !App.get().canFillNow()) {
            return null;
        }
        try {
            Dataset.Builder b = new Dataset.Builder();

            android.widget.RemoteViews presentation =
                    buildPresentation(ctx, displayLabel(e));

            boolean setAny = false;

            if (usernameId != null) {
                String user = !e.username.isEmpty() ? e.username : e.email;
                if (user.isEmpty()) user = e.phone;
                if (!user.isEmpty()) {
                    b.setValue(usernameId, AutofillValue.forText(user), presentation);
                    setAny = true;
                }
            }
            if (emailId != null && !e.email.isEmpty()) {
                b.setValue(emailId, AutofillValue.forText(e.email), presentation);
                setAny = true;
            }
            if (phoneId != null && !e.phone.isEmpty()) {
                b.setValue(phoneId, AutofillValue.forText(e.phone), presentation);
                setAny = true;
            }
            if (passwordId != null && !e.password.isEmpty()) {
                b.setValue(passwordId, AutofillValue.forText(e.password), presentation);
                setAny = true;
            }

            if (!setAny) return null;

            // 记下是哪条，方便以后做使用统计
            b.setId(e.id);
            return b.build();

        } catch (Exception ex) {
            return null;
        }
    }

    /**
     * 做填充选项的显示样式。
     *
     * 这里必须用「android」包名去拿系统布局，不能用自己的包名。
     * 原因：这个 RemoteViews 是要显示在**别的 APP 的自动填充面板**上的，
     * 系统会按 RemoteViews 里写的包名去查资源。写自己的包名，
     * 系统就去可密的资源表里找 android.R.layout.simple_list_item_1，
     * 而可密自己并没有这个资源，结果是直接抛异常、填充面板一片空白。
     *
     * 用 "android" 这个包名，系统就会去 framework 里取，这才是对的。
     */
    private static android.widget.RemoteViews buildPresentation(android.content.Context ctx, String text) {
        android.widget.RemoteViews rv = new android.widget.RemoteViews(
                "android", android.R.layout.simple_list_item_1);
        rv.setTextViewText(android.R.id.text1, text);
        return rv;
    }

    /**
     * 系统回调：用户提交了表单，问要不要存。
     *
     * 可密的做法是先把值抓出来，存进一个"待确认"的暂存区，
     * 等用户下次打开可密时弹出来问一句"这条要存吗"。
     *
     * 为什么不当场存：自动填充面板盖在别人的 APP 上，
     * 那里弹不了可密自己的确认界面。而且提交失败了也不该存。
     */
    @Override
    public void onSaveRequest(SaveRequest request, SaveCallback callback) {
        try {
            AssistStructure structure = request.getFillContexts()
                    .get(request.getFillContexts().size() - 1).getStructure();

            // F10：锁库也照常写 PendingSave（Keystore 加密暂存本就支持锁库写）

            // 本 APP 自己的页面不记录，理由同 onFillRequest
            String actPkg2 = structure.getActivityComponent() == null
                    ? "" : structure.getActivityComponent().getPackageName();
            if (getPackageName().equals(actPkg2)) {
                callback.onSuccess();
                return;
            }

            List<FieldInfo> fields = parseFields(structure);

            String username = "";
            String password = "";
            String email = "";
            String phone = "";

            // 星N4：改密三框（旧/新/确认）保存取新密码，
            // 不抓第一个旧密码存进库
            java.util.List<FieldInfo> pwFields = new java.util.ArrayList<>();
            for (FieldInfo f : fields) {
                if (f.isPassword) pwFields.add(f);
            }
            // A4 保存侧同绑定：域名只认被抓密码框祖先链的
            // webDomain，账号等只收同域字段，防原生框抓到的
            // 密码被记成内嵌 WebView 的站点
            String boundDomain = null;
            if (!pwFields.isEmpty()) {
                int[] kinds = new int[pwFields.size()];
                String[] values = new String[pwFields.size()];
                for (int i = 0; i < kinds.length; i++) {
                    kinds[i] = pwFields.get(i).kind;
                    CharSequence v = pwFields.get(i).value;
                    values[i] = v == null ? "" : v.toString();
                }
                int pick = AutofillMatcher.chooseSavePasswordIndex(kinds, values);
                if (pick >= 0) {
                    password = values[pick];
                    boundDomain = pwFields.get(pick).webDomain;
                } else {
                    boundDomain = pwFields.get(0).webDomain;
                }
            } else {
                // 无密码框的保存（只有账号）：认账号框的域名，
                // 别把浏览器包名记成原生来源
                for (FieldInfo f : fields) {
                    if (!f.isPassword && (f.isUsername || f.isEmail)) {
                        boundDomain = f.webDomain;
                        break;
                    }
                }
            }
            for (FieldInfo f : fields) {
                CharSequence v = f.value;
                if (v == null) continue;
                String s = v.toString();
                if (s.isEmpty()) continue;
                if (f.isPassword) continue;
                if (!pwFields.isEmpty()
                        && !sameDomain(f.webDomain, boundDomain)) continue;
                else if (f.isEmail && email.isEmpty()) email = s;
                else if (f.isPhone && phone.isEmpty()) phone = s;
                else if (f.isUsername && username.isEmpty()) username = s;
            }

            if (password.isEmpty() && username.isEmpty()) {
                callback.onSuccess();
                return;
            }

            // 找到域或包名，作为标题；网址只记密码框绑定的
            // 真域名，原生 App 来源记包名（v3），浏览器不记包名
            String domain = boundDomain;
            String pkg = structure.getActivityComponent() == null
                    ? "" : structure.getActivityComponent().getPackageName();
            boolean nativeApp = domain == null || domain.isEmpty();

            PendingSave store = new PendingSave(this);
            PendingSave.Item item = new PendingSave.Item(
                    nativeApp ? pkg : domain,
                    nativeApp ? "" : domain,
                    username,
                    password,
                    email,
                    phone,
                    System.currentTimeMillis());
            if (nativeApp && Entry.isValidPackageName(pkg)) {
                item.packageName = pkg;
            }
            store.add(item);

            callback.onSuccess();

        } catch (Exception e) {
            android.util.Log.w("KemiAutofill", "onSaveRequest: "
                    + e.getClass().getSimpleName());
            callback.onSuccess();
        }
    }

    /** 内部用的字段信息 */
    private static final class FieldInfo {
        AutofillId id;
        int inputType;
        boolean isPassword;
        boolean isUrl;
        boolean isUsername;
        boolean isEmail;
        boolean isPhone;
        int kind;             // AutofillMatcher.FIELD_*（星N2/N4）
        CharSequence value;   // onSaveRequest 时才有
        String webDomain;     // 祖先链 webDomain，null=原生字段（A4）
    }

    private static String safe(String s) {
        return s == null ? "" : s;
    }
}
