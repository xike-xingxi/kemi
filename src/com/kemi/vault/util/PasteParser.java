package com.kemi.vault.util;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 从一段乱七八糟的文字里，把账号信息认出来。
 *
 * 常见于这几种场合：
 *   - 别人微信发来一句「淘宝账号 xxx 密码 yyy」
 *   - 网站上复制的一段注册信息
 *   - 记事本里存的「网址：… 账号：… 密码：…」
 *   - 随手写的「xxx@qq.com / 123456」
 *
 * 目标不是 100% 准，而是**把明显的东西拆对，剩下的留给用户改**。
 * 宁可少认一项，也不能填错密码 —— 填错比空着更坑。
 */
public final class PasteParser {

    private PasteParser() {}

    /** 解析结果 */
    public static final class Result {
        public String title = "";
        public String url = "";
        public String username = "";
        public String email = "";
        public String phone = "";
        public String password = "";
        public String notes = "";
        /** 认出来的字段数，用来判断值不值得弹结果框 */
        public int found = 0;

        public boolean isEmpty() {
            return found == 0;
        }
    }

    // 邮箱
    private static final Pattern EMAIL =
            Pattern.compile("[A-Za-z0-9._%+\\-]+@[A-Za-z0-9.\\-]+\\.[A-Za-z]{2,}");

    // 网址：带协议，或 www. 开头，或 xxx.com 这种
    private static final Pattern URL = Pattern.compile(
            "(?:https?://)?(?:[A-Za-z0-9][A-Za-z0-9\\-]*\\.)+[A-Za-z]{2,}(?:/[^\\s]*)?",
            Pattern.CASE_INSENSITIVE);

    // 中国大陆手机号
    private static final Pattern PHONE = Pattern.compile("(?<!\\d)1[3-9]\\d{9}(?!\\d)");

    // 带标签的字段：账号/用户名/登录名/login/user/account
    private static final String[] USER_LABELS = {
        "账号", "帐号", "账户", "帐户", "用户名", "登录名", "登录账号", "用户",
        "account", "username", "user name", "login", "user", "id"
    };
    // 密码标签
    private static final String[] PASS_LABELS = {
        "密码", "口令", "password", "passwd", "pwd", "pass"
    };
    // 网址标签
    private static final String[] URL_LABELS = {
        "网址", "网站", "链接", "地址", "url", "site", "website", "link"
    };
    // 邮箱标签
    private static final String[] EMAIL_LABELS = {
        "邮箱", "邮件", "email", "mail", "e-mail"
    };
    // 手机标签
    private static final String[] PHONE_LABELS = {
        "手机", "手机号", "电话", "phone", "mobile", "tel"
    };
    // 注释标签
    private static final String[] NOTE_LABELS = {
        "备注", "说明", "note", "notes", "备注信息", "提示"
    };
    // 名称标签
    private static final String[] TITLE_LABELS = {
        "名称", "名字", "标题", "应用", "网站名", "title", "name", "app"
    };

    /**
     * 主入口：吃一段文字，吐一个结果。
     */
    public static Result parse(String raw) {
        Result r = new Result();
        if (raw == null) return r;
        String text = raw.trim();
        if (text.isEmpty()) return r;

        // 先把文本按行切开，带标签的行优先处理
        String[] lines = text.split("\\r?\\n");

        // 用来记住「哪些文字已经被认领了」，避免同一个值被填到两个字段
        List<String> consumed = new ArrayList<>();
        // 带标签的整行（账号：xxx 这种），选标题时要跳过
        List<String> labelLines = new ArrayList<>();

        // ---- 第一轮：带标签的（账号：xxx / 密码：yyy）----
        // 顺便记下「这一行是标签行」，后面选标题时要跳过它们，
        // 否则会出现标题 = "url: https://github.com/login" 这种鬼东西
        for (String line : lines) {
            String l = line.trim();
            if (l.isEmpty()) continue;

            // 中英文冒号、等号、制表符、多个空格都算分隔
            String[] kv = splitLabel(l);
            if (kv == null) continue;

            String label = kv[0].toLowerCase(Locale.ROOT).trim();
            String value = kv[1].trim();
            if (value.isEmpty()) continue;

            // 整行记下来，后面选标题时跳过它。
            // 注意不能塞进 consumed —— consumed 参与"包含"匹配，
            // 一行里有网址的话会把网址本身也判成"已消费"，
            // 导致网址认不出来（这个 bug 出现过一次）。
            labelLines.add(l);
            consumed.add(value);

            if (matchesAny(label, PASS_LABELS)) {
                if (r.password.isEmpty()) {
                    r.password = value;
                    consumed.add(value);
                }
            } else if (matchesAny(label, EMAIL_LABELS)) {
                if (r.email.isEmpty()) {
                    r.email = value;
                    consumed.add(value);
                }
            } else if (matchesAny(label, PHONE_LABELS)) {
                if (r.phone.isEmpty()) {
                    r.phone = value;
                    consumed.add(value);
                }
            } else if (matchesAny(label, URL_LABELS)) {
                if (r.url.isEmpty()) {
                    r.url = value;
                    consumed.add(value);
                }
            } else if (matchesAny(label, USER_LABELS)) {
                if (r.username.isEmpty()) {
                    r.username = value;
                    consumed.add(value);
                }
            } else if (matchesAny(label, NOTE_LABELS)) {
                if (r.notes.isEmpty()) {
                    r.notes = value;
                }
            } else if (matchesAny(label, TITLE_LABELS)) {
                if (r.title.isEmpty()) {
                    r.title = value;
                    consumed.add(value);
                }
            }
        }

        // ---- 第二轮：不带标签的，按特征认 ----

        // 邮箱
        if (r.email.isEmpty()) {
            Matcher m = EMAIL.matcher(text);
            while (m.find()) {
                String v = m.group();
                if (isConsumed(consumed, v)) continue;
                r.email = v;
                consumed.add(v);
                break;
            }
        }

        // 手机号
        if (r.phone.isEmpty()) {
            Matcher m = PHONE.matcher(text);
            while (m.find()) {
                String v = m.group();
                if (isConsumed(consumed, v)) continue;
                r.phone = v;
                consumed.add(v);
                break;
            }
        }

        // 网址
        if (r.url.isEmpty()) {
            Matcher m = URL.matcher(text);
            while (m.find()) {
                String v = m.group();
                if (isConsumed(consumed, v)) continue;
                // 邮箱里的域名会被 URL 正则误抓，排掉
                if (EMAIL.matcher(v).matches()) continue;
                // 太短的不像网址（比如 1.5 这种）
                if (v.length() < 4) continue;
                r.url = v;
                consumed.add(v);
                break;
            }
        }

        // ---- 第四轮：密码 ----
        // 密码最不好认。有标签上面已经拿了；没标签的话再试两招：
        //   a) 一行话里出现「密码」这个词，取它后面的东西
        //   b) 文本很短、恰好两个候选行，第二个当密码
        if (r.password.isEmpty()) {
            String guess = guessInlinePassword(text, consumed);
            if (guess != null) {
                r.password = guess;
                consumed.add(guess);
            }
        }
        if (r.username.isEmpty() && r.email.isEmpty() && r.phone.isEmpty()) {
            // 一行话里没找到账号，试试无标签多行的结构
            boolean hasUrl = false;
            for (String line : lines) {
                String l = line.trim();
                if (!l.isEmpty() && URL.matcher(l).matches() && l.contains(".")) {
                    hasUrl = true;
                    break;
                }
            }
            if (hasUrl) {
                String guess = guessBareUsername(lines, consumed);
                if (guess != null) {
                    r.username = guess;
                    consumed.add(guess);
                }
            }
        }

        if (r.password.isEmpty() && !r.username.isEmpty()) {
            // 账号已经认出来了，紧跟着的那行就是密码
            String guess = barePasswordAfterUsername(lines, consumed);
            if (guess != null) {
                r.password = guess;
                consumed.add(guess);
            }
        }
        if (r.password.isEmpty()) {
            String guess = guessBarePassword(lines, consumed);
            if (guess != null) {
                r.password = guess;
                consumed.add(guess);
            }
        }

        // ---- 纯值顺序识别 ----
        // 宝宝要的那种：不用写任何标签，直接「taobao.com，14774817008，htx200315」
        // 或者换行、空格、空行隔开都行。这里按特征自动归类。
        parseByOrder(r, text, consumed);

        // 账号也一样：一行话里「账号是 xxx」这种
        if (r.username.isEmpty()) {
            String guess = guessInlineUsername(text, consumed);
            if (guess != null) {
                r.username = guess;
                consumed.add(guess);
            }
        }

        // ---- 最后一轮：标题 ----
        // 没有明确标签时，拿第一行当名字（人写东西习惯先写名字）。
        //
        // 但有个前提：这段文字里得先有一个「像账号信息」的强特征
        // （网址/手机/邮箱/密码）。否则一段随手写的日记也会被当成
        // 站点名建一条记录，那是垃圾数据 —— 宁可什么都不认。
        boolean hasStrong = !r.url.isEmpty() || !r.phone.isEmpty()
                || !r.email.isEmpty() || !r.password.isEmpty()
                || !r.username.isEmpty();
        if (!hasStrong) {
            return r;
        }
        if (r.title.isEmpty()) {
            for (String line : lines) {
                String l = line.trim();
                if (l.isEmpty()) continue;
                if (labelLines.contains(l)) continue;
                if (isConsumed(consumed, l)) continue;
                // 太长的不像名字
                if (l.length() > 30) continue;
                // 一句话（含标点、空格多）不像名字
                int spaces = 0;
                for (int ci = 0; ci < l.length(); ci++) {
                    if (Character.isWhitespace(l.charAt(ci))) spaces++;
                }
                if (spaces >= 2) continue;
                if (l.contains("。") || l.contains("，") || l.contains("！")
                        || l.contains("？")) continue;
                // 中文长句不像站点名（人名/站名一般不超过 15 字）
                if (l.length() > 15 && spaces == 0) continue;
                // 下划线/纯英文数字混排更像账号名，不当标题
                if (l.matches("[A-Za-z0-9_.\\-]{4,}")) continue;
                // 明显是别的字段的不算
                if (EMAIL.matcher(l).matches()) continue;
                if (PHONE.matcher(l).matches()) continue;
                r.title = l;
                consumed.add(l);
                break;
            }
        }

        // 数一下认出来几项
        if (!r.title.isEmpty()) r.found++;
        if (!r.url.isEmpty()) r.found++;
        if (!r.username.isEmpty()) r.found++;
        if (!r.email.isEmpty()) r.found++;
        if (!r.phone.isEmpty()) r.found++;
        if (!r.password.isEmpty()) r.found++;

        return r;
    }

    /**
     * 纯值顺序识别：不需要任何标签，按值的特征猜。
     *
     * 宝宝要的就是这个 —— 直接写：
     *     taobao.com，14774817008，htx200315
     * 逗号、空格、换行、空行、顿号、分号都行，混着来也行。
     *
     * 做法：先把所有片段分类，再统一分配。
     *   - 域名/网址   -> 网址（顺带反查站点名当标题，taobao.com -> 淘宝）
     *   - 11 位手机号 -> 手机
     *   - 邮箱        -> 邮箱
     *   - 纯中文短词   -> 标题
     *   - 其余的      -> 按顺序：最后一个是密码，前一个是账号
     *
     * 只有在认出至少一个「强特征」（网址/手机/邮箱）时才生效。
     * 否则一段普通的话也会被拆成一堆垃圾字段。
     */
    private static void parseByOrder(Result r, String text, List<String> consumed) {
        List<String> tokens = splitTokens(text);
        if (tokens.isEmpty()) return;

        // 只有一个词：可能是「淘宝」这种纯站名。
        // 这种情况反查站点表，能查到就把名字和网址一起填上；
        // 查不到就什么都不填，留给用户自己写 —— 不瞎猜。
        if (tokens.size() == 1) {
            String only = tokens.get(0).trim();
            if (only.isEmpty()) return;
            // 已经是网址/邮箱/手机，前面的逻辑处理过了，不重复
            if (looksLikeUrl(only) || EMAIL.matcher(only).matches()
                    || PHONE.matcher(only).matches()) return;

            String domain = com.kemi.vault.util.DomainUtil.lookupDomain(only);
            if (!domain.isEmpty()) {
                if (r.title.isEmpty()) r.title = only;
                if (r.url.isEmpty()) r.url = domain;
                consumed.add(only);
                consumed.add(domain);
            } else if (isChineseName(only) && r.title.isEmpty()) {
                // 查不到对应网站，但确实像个站名 —— 名字照填，网址留空
                r.title = only;
                consumed.add(only);
            }
            return;
        }

        List<String> urls = new ArrayList<>();
        List<String> rest = new ArrayList<>();   // 待定：账号 / 密码
        String phone = "";
        String email = "";
        String name = "";

        for (String t : tokens) {
            if (t.isEmpty()) continue;

            if (EMAIL.matcher(t).matches()) {
                if (email.isEmpty()) email = t;
                continue;
            }
            if (PHONE.matcher(t).matches()) {
                if (phone.isEmpty()) phone = t;
                continue;
            }
            if (looksLikeUrl(t)) {
                if (!urls.contains(t)) urls.add(t);
                continue;
            }
            if (isChineseName(t)) {
                // 有网址/手机/邮箱时，中文词多半是账号，不是站名。
                // 站名可以用网址反查（taobao.com -> 淘宝），比猜准。
                boolean identityKnown = !urls.isEmpty() || !phone.isEmpty()
                        || !email.isEmpty();
                if (name.isEmpty() && !identityKnown) {
                    name = t;               // 第一个中文词当站名
                } else if (!rest.contains(t)) {
                    // 后面的中文词当账号。
                    // 「淘宝 星稀，123456789」里的「星稀」以前被直接丢掉，
                    // 结果整段判定成"没有强特征"，什么都认不出来。
                    rest.add(t);
                }
                continue;
            }
            // 不是中文、不是网址 —— 也可能是「GitHub」「alipay」这种站名。
            // 站点表里查得到就认成标题，别白白丢给待定项。
            if (name.isEmpty() && com.kemi.vault.util.DomainUtil
                    .lookupDomain(t).length() > 0 && !looksLikeUrl(t)) {
                name = t;
                continue;
            }
            if (!rest.contains(t)) rest.add(t);
        }

        // 判断这段是不是「账号信息」。
        // 除了网址/手机/邮箱，还有一种结构：中文站名 + 两个值（账号 + 密码），
        // 比如「淘宝 星稀，123456789」。这种情况没有强特征，但明显是账号信息。
        boolean strong = !urls.isEmpty() || !phone.isEmpty() || !email.isEmpty()
                || (!name.isEmpty() && rest.size() >= 2);
        if (!strong) return;

        // ---- 分配 ----
        if (r.url.isEmpty() && !urls.isEmpty()) r.url = urls.get(0);
        if (r.phone.isEmpty() && !phone.isEmpty()) r.phone = phone;
        if (r.email.isEmpty() && !email.isEmpty()) r.email = email;

        // 待定项怎么分账号密码：
        //   已经有邮箱/手机了 -> 账号就是那个，剩下的待定项就是密码
        //   否则 -> 最后一个是密码，前一个是账号（人习惯把密码写最后）
        boolean hasIdentity = !email.isEmpty() || !phone.isEmpty();
        if (!rest.isEmpty()) {
            if (hasIdentity) {
                // 邮箱/手机已代表账号，密码取最后一个（人习惯把它写最后）。
                // 前面那些当备注性账号别丢，能塞进账号就塞。
                if (r.password.isEmpty()) r.password = rest.get(rest.size() - 1);
                if (r.username.isEmpty() && rest.size() >= 2) {
                    r.username = rest.get(0);
                }
            } else if (rest.size() == 1) {
                // 只有一个待定项，分不清账号还是密码。
                // 给密码 —— 账号空着用户还会注意到，密码空着容易漏。
                if (r.password.isEmpty()) r.password = rest.get(0);
            } else {
                if (r.password.isEmpty()) r.password = rest.get(rest.size() - 1);
                if (r.username.isEmpty()) r.username = rest.get(0);
            }
        }

        // ---- 标题 ----
        if (!name.isEmpty()) {
            r.title = name;
            // 名字是「淘宝」这种能查到对应网站的，把网址一起补上。
            // 宝宝要的就是：写「淘宝」，网址栏自动填 taobao.com。
            if (r.url.isEmpty()) {
                String d = com.kemi.vault.util.DomainUtil.lookupDomain(name);
                if (!d.isEmpty()) r.url = d;
            }
        }
        // 名字空着、或者名字本身就是个网址 —— 用域名反查站点名
        if (r.title.isEmpty() || looksLikeUrl(r.title)) {
            String src = !r.url.isEmpty() ? r.url
                    : (!urls.isEmpty() ? urls.get(0) : "");
            if (!src.isEmpty()) {
                String n = com.kemi.vault.util.DomainUtil.lookupTitle(src);
                if (!n.isEmpty()) {
                    r.title = n;
                } else {
                    String d = com.kemi.vault.util.DomainUtil.rootDomain(src);
                    if (!d.isEmpty()) r.title = d;
                }
            }
        }

        // 认领，防止后面别的分支再覆盖
        consumed.add(r.url);
        consumed.add(r.username);
        consumed.add(r.password);
        consumed.add(r.phone);
        consumed.add(r.email);
    }

    /** 切 token：换行、空行、中英文逗号、空格、制表符、分号、竖线、顿号都算分隔 */
    private static List<String> splitTokens(String text) {
        List<String> out = new ArrayList<>();
        if (text == null) return out;
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            boolean sep = c == '\n' || c == '\r' || c == ',' || c == '，'
                    || c == ' ' || c == '\u3000' || c == '\t'
                    || c == ';' || c == '；' || c == '|' || c == '、';
            if (sep) {
                String t = sb.toString().trim();
                if (!t.isEmpty()) out.add(t);
                sb.setLength(0);
            } else {
                sb.append(c);
            }
        }
        String t = sb.toString().trim();
        if (!t.isEmpty()) out.add(t);
        return out;
    }

    /** 看着像不像网址 */
    private static boolean looksLikeUrl(String t) {
        if (t == null || t.isEmpty()) return false;
        String s = t.trim();
        if (s.length() < 4) return false;
        String low = s.toLowerCase(Locale.ROOT);
        if (low.startsWith("http://") || low.startsWith("https://")) return true;
        if (EMAIL.matcher(s).matches()) return false;
        if (!s.contains(".") || s.contains("@")) return false;

        String core = s;
        int slash = core.indexOf('/');
        if (slash > 0) core = core.substring(0, slash);

        // IP
        if (core.matches("\\d{1,3}(\\.\\d{1,3}){3}")) return true;

        String[] parts = core.split("\\.");
        if (parts.length < 2) return false;
        String last = parts[parts.length - 1];
        // 顶级域：2-6 个字母
        return last.matches("[A-Za-z]{2,6}");
    }

    /** 纯中文、长度合理的站点名 */
    private static boolean isChineseName(String t) {
        if (t == null) return false;
        String s = t.trim();
        if (s.length() < 2 || s.length() > 15) return false;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c < 0x4E00 || c > 0x9FFF) return false;
        }
        return true;
    }

    /**
     * 一行话里找密码：
     *   「我的账号是 xxx 密码 Abc123」
     *   「密码是 abc123，账号 xxx」
     * 思路是找到「密码」二字，把后面紧跟的那一串非空白词当密码。
     */
    private static String guessInlinePassword(String text, List<String> consumed) {
        String[] keys = {"密码是", "密码为", "密码", "口令是", "口令",
                         "password is", "password:", "password"};
        for (String k : keys) {
            int i = indexOfIgnoreCase(text, k);
            if (i < 0) continue;
            String tail = text.substring(i + k.length()).trim();
            String v = firstToken(tail);
            if (v == null || v.isEmpty()) continue;
            if (isConsumed(consumed, v)) continue;
            // 别把「密码」「忘记密码」这种词当值
            if (v.contains("密码") || v.contains("忘记") || v.contains("重置")) continue;
            if (v.length() > 100) continue;
            return v;
        }
        return null;
    }

    /** 一行话里找账号：「账号是 xxx」「用户名 xxx」 */
    private static String guessInlineUsername(String text, List<String> consumed) {
        String[] keys = {"账号是", "账号为", "账号", "帐号", "用户名是", "用户名",
                         "username is", "username:", "username", "account"};
        for (String k : keys) {
            int i = indexOfIgnoreCase(text, k);
            if (i < 0) continue;
            String tail = text.substring(i + k.length()).trim();
            String v = firstToken(tail);
            if (v == null || v.isEmpty()) continue;
            if (isConsumed(consumed, v)) continue;
            if (v.contains("账号") || v.contains("帐号")) continue;
            if (v.length() > 100) continue;
            return v;
        }
        return null;
    }

    /** 取开头那一串（到空白或标点为止） */
    private static String firstToken(String s) {
        if (s == null) return null;
        String t = s.trim();
        if (t.isEmpty()) return null;
        // 去掉开头的标点
        while (!t.isEmpty() && "：:＝=，,、。.是 ".indexOf(t.charAt(0)) >= 0) {
            t = t.substring(1);
        }
        // 截到空白或常见分隔
        int end = t.length();
        for (int i = 0; i < t.length(); i++) {
            char c = t.charAt(i);
            if (Character.isWhitespace(c) || "，,、。;；".indexOf(c) >= 0) {
                end = i;
                break;
            }
        }
        return t.substring(0, end).trim();
    }

    private static int indexOfIgnoreCase(String hay, String needle) {
        return hay.toLowerCase(Locale.ROOT).indexOf(needle.toLowerCase(Locale.ROOT));
    }

    /**
     * 没标签时猜密码。
     *
     * 规则很保守：只在「恰好有两个还没被认领的短行」时才把第二个当密码。
     * 因为误判密码代价最大 —— 填错了用户不会发现，等真去登录才知道。
     */
    private static String guessBarePassword(String[] lines, List<String> consumed) {
        List<String> candidates = new ArrayList<>();
        for (String line : lines) {
            String l = line.trim();
            if (l.isEmpty()) continue;
            if (isConsumed(consumed, l)) continue;
            if (l.length() > 64) continue;              // 太长不像密码
            if (EMAIL.matcher(l).matches()) continue;
            if (PHONE.matcher(l).matches()) continue;
            if (URL.matcher(l).matches() && l.contains(".")) continue;
            candidates.add(l);
        }
        // 只有正好两个候选，第二个当密码
        if (candidates.size() == 2) return candidates.get(1);
        return null;
    }

    /**
     * 无标签时，把候选行成对分配：第一个当账号，第二个当密码。
     * 这个方法在账号已经认出之后调用，所以只需要再找密码。
     */
    private static String barePasswordAfterUsername(String[] lines, List<String> consumed) {
        List<String> candidates = new ArrayList<>();
        for (String line : lines) {
            String l = line.trim();
            if (l.isEmpty()) continue;
            if (isConsumed(consumed, l)) continue;
            if (l.length() > 64) continue;
            if (EMAIL.matcher(l).matches()) continue;
            if (PHONE.matcher(l).matches()) continue;
            if (URL.matcher(l).matches() && l.contains(".")) continue;
            candidates.add(l);
        }
        // 账号已经认走了，剩下第一个就是密码
        return candidates.isEmpty() ? null : candidates.get(0);
    }

    /**
     * 无标签多行时认账号。
     *
     * 典型样子：
     *     https://www.zhihu.com
     *     zhihu_user
     *     MyPass123
     * 第一行是网址、后两行一个账号一个密码。
     * 有网址的时候，剩下第一个"像账号"的行就是账号。
     */
    private static String guessBareUsername(String[] lines, List<String> consumed) {
        List<String> candidates = new ArrayList<>();
        for (String line : lines) {
            String l = line.trim();
            if (l.isEmpty()) continue;
            if (isConsumed(consumed, l)) continue;
            if (l.length() > 64) continue;
            if (EMAIL.matcher(l).matches()) continue;
            if (PHONE.matcher(l).matches()) continue;
            if (URL.matcher(l).matches() && l.contains(".")) continue;
            if (l.contains(" ") || l.contains("　")) continue;   // 账号一般不带空格
            candidates.add(l);
        }
        if (candidates.isEmpty()) return null;
        // 有 2 个候选：第一个账号、第二个密码；1 个候选：就是账号
        return candidates.get(0);
    }

    /** 把「账号：xxx」拆成 [账号, xxx]，拆不出来返回 null */
    private static String[] splitLabel(String line) {
        // 冒号（中英文）、等号
        int idx = -1;
        for (char c : new char[]{'：', ':', '=', '＝'}) {
            int i = line.indexOf(c);
            if (i > 0 && (idx < 0 || i < idx)) idx = i;
        }
        if (idx > 0 && idx < line.length() - 1) {
            String label = line.substring(0, idx).trim();
            // 标签不能太长，也不能像网址/邮箱
            if (label.length() <= 12 && !label.contains("@") && !label.contains("/")) {
                return new String[]{label, line.substring(idx + 1).trim()};
            }
        }

        // 制表符或多个空格
        String[] parts = line.split("\\t+|\\s{2,}");
        if (parts.length == 2) {
            String label = parts[0].trim();
            if (label.length() <= 12 && !label.contains("@")) {
                return new String[]{label, parts[1].trim()};
            }
        }
        return null;
    }

    private static boolean matchesAny(String label, String[] keys) {
        for (String k : keys) {
            if (label.equals(k) || label.contains(k)) return true;
        }
        return false;
    }

    private static boolean isConsumed(List<String> consumed, String value) {
        if (value == null || value.isEmpty()) return false;
        for (String c : consumed) {
            if (c.equalsIgnoreCase(value)) return true;
            // 包含也算：比如标题行里含了账号
            if (value.length() >= 4 && c.contains(value)) return true;
        }
        return false;
    }

    /**
     * 首行是不是认得出的 CSV 表头（认出 >=2 列）。
     * 单行数据 CSV（表头+1 条）靠它走批量导入路径，
     * 不落通用粘贴识别把标题/账号认错（1.8.8 C线 BUG-4a）。
     */
    public static boolean hasCsvHeader(String raw) {
        if (raw == null) return false;
        List<List<String>> rows = splitCsv(stripBom(raw));
        return !rows.isEmpty() && csvHeaderColumns(rows.get(0)).size() >= 2;
    }

    /** 剥 UTF-8 BOM：Excel 等工具导出的 CSV 常带，不剥表头首列认不出 */
    private static String stripBom(String raw) {
        return raw != null && raw.startsWith("\ufeff")
                ? raw.substring(1) : raw;
    }

    /** 表头行 -> 列映射（认不出的列不进映射） */
    private static Map<String, Integer> csvHeaderColumns(List<String> head) {
        Map<String, Integer> col = new LinkedHashMap<>();
        if (head == null) return col;
        for (int i = 0; i < head.size(); i++) {
            String h = head.get(i).replace("\ufeff", "")
                    .trim().toLowerCase(Locale.ROOT);
            if (h.equals("name") || h.equals("名称") || h.equals("标题") || h.equals("title")) col.put("title", i);
            else if (h.equals("url") || h.equals("网址") || h.equals("网站") || h.equals("login_uri")) col.put("url", i);
            else if (h.equals("username") || h.equals("用户名") || h.equals("账号") || h.equals("login_username")) col.put("user", i);
            else if (h.equals("password") || h.equals("密码") || h.equals("login_password")) col.put("pass", i);
            else if (h.equals("note") || h.equals("notes") || h.equals("备注") || h.equals("field_notes")) col.put("note", i);
            else if (h.equals("login_totp") || h.equals("totp") || h.equals("动态验证码")) col.put("totp", i);
            else if (h.equals("category") || h.equals("folder") || h.equals("分类") || h.equals("字段")) col.put("category", i);
            else if (h.equals("pinned") || h.equals("favorite") || h.equals("favourite") || h.equals("置顶") || h.equals("收藏")) col.put("pinned", i);
            else if (h.equals("package_names") || h.equals("packages") || h.equals("package") || h.equals("包名") || h.equals("应用包名")) col.put("packages", i);
            else if (h.equals("email") || h.equals("邮箱") || h.equals("login_email")) col.put("email", i);
            else if (h.equals("phone") || h.equals("mobile") || h.equals("手机") || h.equals("手机号") || h.equals("电话")) col.put("phone", i);
            else if (h.equals("custom_fields") || h.equals("custom") || h.equals("自定义字段")) col.put("custom", i);
        }
        return col;
    }

    /**
     * 解析 CSV。
     *
     * Chrome / Google 密码管理器导出的格式：
     *     name,url,username,password,note
     * 中文版可能是：
     *     名称,网址,用户名,密码,备注
     *
     * 返回每条一行 [title, url, username, password, note, totp,
     * category, pinned, packageNames, email, phone, customFields]
     * （F15 含 TOTP 列；v3 扩分类名/置顶/包名列，补修再扩邮箱/
     * 手机/自定义字段列，旧列下标不变）。pinned 为 "1" 或 ""，
     * packageNames 为 ";" 分隔，customFields 为转义的
     * 「键\t值」逐行文本（见 encodeCustomFields）。
     * CSV 只带分类名不带定义，见 exportCsv。
     */
    public static List<String[]> parseCsv(String raw) {
        List<String[]> out = new ArrayList<>();
        if (raw == null) return out;

        List<List<String>> rows = splitCsv(stripBom(raw));
        if (rows.isEmpty()) return out;

        // 认表头，决定每列对应什么；认出表头了才跳过第一行
        Map<String, Integer> col = csvHeaderColumns(rows.get(0));
        int start = col.size() >= 2 ? 1 : 0;

        // 没有表头就按 Chrome 的默认顺序
        if (col.isEmpty()) {
            col.put("title", 0);
            col.put("url", 1);
            col.put("user", 2);
            col.put("pass", 3);
            col.put("note", 4);
        }

        for (int i = start; i < rows.size(); i++) {
            List<String> row = rows.get(i);
            if (row.isEmpty()) continue;
            String title = get(row, col.get("title"));
            String url = get(row, col.get("url"));
            String user = get(row, col.get("user"));
            String pass = getRaw(row, col.get("pass")); // F15：密码首尾空格不 trim
            String note = get(row, col.get("note"));
            String totp = get(row, col.get("totp"));
            String category = get(row, col.get("category"));
            String pinnedRaw = get(row, col.get("pinned")).toLowerCase(Locale.ROOT);
            String pinned = (pinnedRaw.equals("1") || pinnedRaw.equals("true")
                    || pinnedRaw.equals("yes") || pinnedRaw.equals("是")
                    || pinnedRaw.equals("置顶")) ? "1" : "";
            String packages = get(row, col.get("packages"));
            String email = get(row, col.get("email"));
            String phone = get(row, col.get("phone"));
            String custom = getRaw(row, col.get("custom"));
            // 全空的跳过（只有备注/邮箱/手机/自定义字段/动态
            // 验证码的也保留，1.8.8 C线 BUG-5：仅 TOTP 行旧版整行丢）
            if (title.isEmpty() && url.isEmpty() && user.isEmpty() && pass.isEmpty()
                    && note.isEmpty() && email.isEmpty() && phone.isEmpty()
                    && totp.isEmpty() && custom.trim().isEmpty()) continue;
            // 没名字的话用域名顶
            if (title.isEmpty() && !url.isEmpty()) {
                title = DomainUtil.rootDomain(url);
            }
            out.add(new String[]{title, url, user, pass, note, totp, category, pinned,
                    packages, email, phone, custom});
        }
        return out;
    }

    private static String getRaw(List<String> row, Integer idx) {
        if (idx == null || idx < 0 || idx >= row.size()) return "";
        String v = row.get(idx);
        return v == null ? "" : v;
    }

    private static String get(List<String> row, Integer idx) {
        if (idx == null || idx < 0 || idx >= row.size()) return "";
        String v = row.get(idx);
        return v == null ? "" : v.trim();
    }

    /**
     * 导出 CSV（明文交换格式，v3 新增核心 API）。
     *
     * 规则：只导出未删条目（回收站不导出）；墓碑不导出；
     * 分类只带名字不带定义；pinned/package_names/email/phone/
     * custom_fields 带列（邮箱/手机/自定义字段往返不丢）；
     * 多网址 ";" 拼接；TOTP 只带密钥（algo/digits/period 无列约定，不带）；
     * 密码历史不带。以上不带项 UI 导出警告与 README 须明说，
     * 别让用户拿 CSV 当完整迁移。
     * 这是明文，含全部密码——UI 导出前必须警告（文案见 V3-DESIGN/报告）。
     *
     * @param categoryNameById 分类 id -> 名字，可空（空则用内置名，
     *        未知 categoryId 写「未分类」不留空，保住语义；
     *        导入时「未分类」为保留名，落登录不新建分类）
     */
    public static String exportCsv(List<com.kemi.vault.data.Entry> entries,
                                   Map<String, String> categoryNameById) {
        StringBuilder sb = new StringBuilder();
        sb.append("name,url,username,password,note,totp,category,pinned,package_names,email,phone,custom_fields\n");
        if (entries == null) return sb.toString();
        for (com.kemi.vault.data.Entry e : entries) {
            if (e == null || e.isDeleted()) continue;
            String category = "";
            if (categoryNameById != null && e.categoryId != null) {
                String n = categoryNameById.get(e.categoryId);
                if (n != null) category = n;
            }
            if (category.isEmpty() && e.categoryId != null
                    && !e.categoryId.isEmpty()) {
                category = com.kemi.vault.data.Category.builtinDefaultName(e.categoryId);
            }
            if (category.isEmpty()) {
                if (e.categoryId == null || e.categoryId.isEmpty()) {
                    // 无 id 才按 type 认内置类（与显示层口径一致）
                    category = com.kemi.vault.data.Category.builtinDefaultName(
                            com.kemi.vault.data.Category.builtinId(e.type));
                }
                // 未知 categoryId 不按 type 撞本地分类，写「未分类」
                if (category.isEmpty()) category = "未分类";
            }
            StringBuilder urls = new StringBuilder();
            if (e.urls != null) {
                for (String u : e.urls) {
                    if (u == null || u.isEmpty()) continue;
                    if (urls.length() > 0) urls.append(';');
                    urls.append(u);
                }
            }
            StringBuilder pkgs = new StringBuilder();
            for (String pkg : com.kemi.vault.data.Entry.sanitizePackageNames(e.packageNames)) {
                if (pkgs.length() > 0) pkgs.append(';');
                pkgs.append(pkg);
            }
            sb.append(csvCell(e.title)).append(',')
                    .append(csvCell(urls.toString())).append(',')
                    .append(csvCell(e.username)).append(',')
                    .append(csvCell(e.password)).append(',')
                    .append(csvCell(e.notes)).append(',')
                    .append(csvCell(e.totpSecret)).append(',')
                    .append(csvCell(category)).append(',')
                    .append(e.pinned ? "1" : "").append(',')
                    .append(csvCell(pkgs.toString())).append(',')
                    .append(csvCell(e.email)).append(',')
                    .append(csvCell(e.phone)).append(',')
                    .append(csvCell(encodeCustomFields(e.custom))).append('\n');
        }
        return sb.toString();
    }

    /** 导出 CSV（分类名从库内定义取） */
    public static String exportCsv(com.kemi.vault.data.Vault vault) {
        if (vault == null) return exportCsv(null, null);
        Map<String, String> names = new LinkedHashMap<>();
        for (com.kemi.vault.data.Category c : vault.categories()) {
            names.put(c.id, c.name);
        }
        return exportCsv(vault.entries(), names);
    }

    private static String csvCell(String v) {
        String s = v == null ? "" : v;
        if (s.contains(",") || s.contains("\"") || s.contains("\n") || s.contains("\r")) {
            return "\"" + s.replace("\"", "\"\"") + "\"";
        }
        return s;
    }

    /**
     * 自定义字段编码进一个 CSV 单元格：「键\t值」逐行，
     * 键/值里的反斜杠、制表符、换行、回车转义，任意文本往返不丢。
     */
    static String encodeCustomFields(java.util.Map<String, String> custom) {
        if (custom == null || custom.isEmpty()) return "";
        StringBuilder sb = new StringBuilder();
        for (java.util.Map.Entry<String, String> en : custom.entrySet()) {
            if (en.getKey() == null || en.getKey().isEmpty()) continue;
            if (sb.length() > 0) sb.append('\n');
            sb.append(escapeCustomPart(en.getKey())).append('\t')
                    .append(escapeCustomPart(en.getValue()));
        }
        return sb.toString();
    }

    private static String escapeCustomPart(String v) {
        if (v == null) return "";
        return v.replace("\\", "\\\\").replace("\t", "\\t")
                .replace("\n", "\\n").replace("\r", "\\r");
    }

    /** encodeCustomFields 的逆操作；格式不对的行跳过，不丢整条 */
    static java.util.Map<String, String> decodeCustomFields(String raw) {
        java.util.Map<String, String> out = new java.util.LinkedHashMap<>();
        if (raw == null || raw.trim().isEmpty()) return out;
        for (String line : raw.split("\n", -1)) {
            int tab = line.indexOf('\t');
            if (tab <= 0) continue;
            String k = unescapeCustomPart(line.substring(0, tab));
            String v = unescapeCustomPart(line.substring(tab + 1));
            if (!k.isEmpty()) out.put(k, v);
        }
        return out;
    }

    private static String unescapeCustomPart(String v) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < v.length(); i++) {
            char c = v.charAt(i);
            if (c == '\\' && i + 1 < v.length()) {
                char n = v.charAt(++i);
                if (n == 't') sb.append('\t');
                else if (n == 'n') sb.append('\n');
                else if (n == 'r') sb.append('\r');
                else sb.append(n);
            } else {
                sb.append(c);
            }
        }
        return sb.toString();
    }

    /**
     * CSV 一行组装成条目（parseCsv 的 12 列格式，旧 6/9 列也兼容）。
     * 分类按名落位：库内有同名用之，没有则新建分类（CSV 不带定义）；
     * vault 为空时分类名无法落位、其余字段照常。导入条目均为未删。
     * 调用方负责查重与 vault.save + 落盘。
     */
    public static com.kemi.vault.data.Entry csvRowToEntry(
            String[] row, com.kemi.vault.data.Vault vault) {
        if (row == null || row.length == 0) return null;
        String title = cell(row, 0).trim();
        String url = cell(row, 1).trim();
        String user = cell(row, 2).trim();
        String pass = cell(row, 3); // 密码首尾空格不 trim（F15）
        String note = cell(row, 4).trim();
        String totp = cell(row, 5).trim();
        String category = cell(row, 6).trim();
        boolean pinned = "1".equals(cell(row, 7).trim());
        String packages = cell(row, 8).trim();
        String email = cell(row, 9).trim();
        String phone = cell(row, 10).trim();
        String custom = cell(row, 11);
        if (title.isEmpty() && user.isEmpty() && url.isEmpty()
                && email.isEmpty() && phone.isEmpty() && note.isEmpty()
                && pass.isEmpty() && totp.isEmpty()
                && custom.trim().isEmpty()) return null;
        // 只有一列动态验证码且密钥无效：整行无可导入内容，
        // 返回 null 由调用方按无效计数提示，不建空条目
        if (title.isEmpty() && user.isEmpty() && url.isEmpty()
                && email.isEmpty() && phone.isEmpty() && note.isEmpty()
                && pass.isEmpty() && custom.trim().isEmpty()
                && csvRowTotpInvalid(row)) return null;

        com.kemi.vault.data.Entry e = new com.kemi.vault.data.Entry();
        e.type = com.kemi.vault.data.Entry.TYPE_LOGIN;
        e.categoryId = com.kemi.vault.data.Category.ID_LOGIN;
        e.title = !title.isEmpty() ? title
                : (!url.isEmpty() ? url
                    : (!totp.isEmpty() ? "动态验证码" : ""));
        for (String u : url.split(";")) {
            String t = u.trim();
            if (!t.isEmpty()) e.urls.add(t);
        }
        e.username = user;
        e.email = email;
        e.phone = phone;
        e.custom.putAll(decodeCustomFields(custom));
        e.password = pass;
        e.notes = note;
        e.pinned = pinned;
        if (!totp.isEmpty()) {
            com.kemi.vault.crypto.Totp.OtpAuth parsed =
                    com.kemi.vault.crypto.Totp.parseOtpAuth(totp);
            if (parsed != null) {
                e.totpSecret = parsed.secret;
                e.totpAlgo = parsed.algo;
                e.totpDigits = parsed.digits;
                e.totpPeriod = parsed.period;
            } else if (com.kemi.vault.crypto.Totp.isValidSecret(totp)) {
                e.totpSecret = totp.replace(" ", "");
            }
        }
        for (String pkg : packages.split("[;|\\s]+")) {
            e.addPackage(pkg.trim());
        }
        if (!category.isEmpty() && vault != null) {
            com.kemi.vault.data.Category c = vault.categoryByName(category);
            // 「未分类」是导出未知分类的保留名：库内真有此分类才落位，
            // 没有则不新建、落登录（与旧版空分类列口径一致）
            if (c == null && !"未分类".equals(category)) {
                c = vault.addCategory(category);
            }
            if (c != null) {
                e.categoryId = c.id;
                e.type = c.number;
            }
        }
        return e;
    }

    /**
     * CSV 行的动态验证码列是否填了但无效（1.8.8 C线 BUG-5）：
     * 调用方据此计数并明确提示，不再静默丢密钥。空列不算无效；
     * otpauth:// 链接能解析、或裸密钥合法，都不算无效。
     */
    public static boolean csvRowTotpInvalid(String[] row) {
        String totp = cell(row, 5).trim();
        if (totp.isEmpty()) return false;
        return com.kemi.vault.crypto.Totp.parseOtpAuth(totp) == null
                && !com.kemi.vault.crypto.Totp.isValidSecret(totp);
    }

    private static String cell(String[] row, int idx) {
        if (row == null || idx < 0 || idx >= row.length || row[idx] == null) return "";
        return row[idx];
    }

    /** 切 CSV，处理引号包裹和 "" 转义 */
    private static List<List<String>> splitCsv(String raw) {
        List<List<String>> rows = new ArrayList<>();
        List<String> cur = new ArrayList<>();
        StringBuilder sb = new StringBuilder();
        boolean inQuote = false;

        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            if (inQuote) {
                if (c == '"') {
                    // 两个引号 = 一个字面引号
                    if (i + 1 < raw.length() && raw.charAt(i + 1) == '"') {
                        sb.append('"');
                        i++;
                    } else {
                        inQuote = false;
                    }
                } else {
                    sb.append(c);
                }
            } else {
                if (c == '"') {
                    inQuote = true;
                } else if (c == ',') {
                    cur.add(sb.toString());
                    sb.setLength(0);
                } else if (c == '\n') {
                    cur.add(sb.toString());
                    sb.setLength(0);
                    rows.add(cur);
                    cur = new ArrayList<>();
                } else if (c == '\r') {
                    // 忽略，等 \n
                } else {
                    sb.append(c);
                }
            }
        }
        // 收尾
        if (sb.length() > 0 || !cur.isEmpty()) {
            cur.add(sb.toString());
            rows.add(cur);
        }
        return rows;
    }
}
