package com.kemi.vault.util;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 网址处理：把一坨乱写的东西归一成一个站点标识，用来做「同站多账号」的归组。
 *
 * 为什么不改数据结构：
 * 一个账号就是一条 Entry，本来就能存同一个网址。
 * 真正缺的不是存储，是**看得见它们的关联**。
 * 所以这里只做纯计算，不动加密格式 —— 老数据不用迁移，也不会有兼容问题。
 */
public final class DomainUtil {

    private DomainUtil() {}

    /**
     * 常见站点库，用来做输入补全。
     *
     * 格式：{域名, 显示名}
     * 加的时候按热度排，常用的放前面 —— 列表只显示前几条，越靠前越容易被选中。
     */
    public static final String[][] COMMON_SITES = {
        // ===== 国内购物/生活 =====
        {"taobao.com", "淘宝"},
        {"tmall.com", "天猫"},
        {"jd.com", "京东"},
        {"pinduoduo.com", "拼多多"},
        {"alipay.com", "支付宝"},
        {"1688.com", "阿里巴巴"},
        {"meituan.com", "美团"},
        {"ele.me", "饿了么"},
        {"dianping.com", "大众点评"},
        {"ctrip.com", "携程"},
        {"qunar.com", "去哪儿"},
        {"xianyu.com", "闲鱼"},
        {"vip.com", "唯品会"},
        {"suning.com", "苏宁"},
        {"kaola.com", "考拉"},
        {"xiaohongshu.com", "小红书"},

        // ===== 国内社交/内容 =====
        {"weibo.com", "微博"},
        {"zhihu.com", "知乎"},
        {"bilibili.com", "哔哩哔哩"},
        {"douban.com", "豆瓣"},
        {"douyin.com", "抖音"},
        {"kuaishou.com", "快手"},
        {"tieba.baidu.com", "百度贴吧"},
        {"jianshu.com", "简书"},
        {"csdn.net", "CSDN"},
        {"cnblogs.com", "博客园"},
        {"segmentfault.com", "思否"},
        {"v2ex.com", "V2EX"},
        {"sspai.com", "少数派"},
        {"36kr.com", "36氪"},
        {"huxiu.com", "虎嗅"},

        // ===== 国内工具/云服务 =====
        {"baidu.com", "百度"},
        {"qq.com", "腾讯 QQ"},
        {"163.com", "网易"},
        {"126.com", "126 邮箱"},
        {"yeah.net", "Yeah 邮箱"},
        {"aliyun.com", "阿里云"},
        {"aliyuncs.com", "阿里云服务"},
        {"tencentcloud.com", "腾讯云"},
        {"cloud.tencent.com", "腾讯云控制台"},
        {"huaweicloud.com", "华为云"},
        {"volcengine.com", "火山引擎"},
        {"qiniu.com", "七牛云"},
        {"upyun.com", "又拍云"},
        {"dnspod.cn", "DNSPod"},
        {"wanwang.aliyun.com", "阿里云域名"},
        {"xiaomi.com", "小米"},
        {"mi.com", "小米商城"},
        {"hikvision.com", "海康威视"},
        {"dji.com", "大疆"},
        {"autohome.com.cn", "汽车之家"},

        // ===== 建站/开发 =====
        {"github.com", "GitHub"},
        {"gitee.com", "Gitee"},
        {"gitlab.com", "GitLab"},
        {"bitbucket.org", "Bitbucket"},
        {"cloudflare.com", "Cloudflare"},
        {"vercel.com", "Vercel"},
        {"netlify.com", "Netlify"},
        {"heroku.com", "Heroku"},
        {"npmjs.com", "npm"},
        {"pypi.org", "PyPI"},
        {"docker.com", "Docker"},
        {"stackoverflow.com", "Stack Overflow"},
        {"developer.mozilla.org", "MDN"},
        {"jetbrains.com", "JetBrains"},
        {"figma.com", "Figma"},
        {"notion.so", "Notion"},
        {"atlassian.com", "Atlassian"},
        {"trello.com", "Trello"},
        {"slack.com", "Slack"},
        {"zoom.us", "Zoom"},

        // ===== 国外常用 =====
        {"google.com", "Google"},
        {"gmail.com", "Gmail"},
        {"youtube.com", "YouTube"},
        {"apple.com", "Apple"},
        {"icloud.com", "iCloud"},
        {"microsoft.com", "微软"},
        {"outlook.com", "Outlook"},
        {"live.com", "Microsoft 账户"},
        {"office.com", "Office"},
        {"amazon.com", "Amazon"},
        {"ebay.com", "eBay"},
        {"paypal.com", "PayPal"},
        {"stripe.com", "Stripe"},
        {"twitter.com", "Twitter / X"},
        {"x.com", "X"},
        {"facebook.com", "Facebook"},
        {"instagram.com", "Instagram"},
        {"t.me", "Telegram"},
        {"telegram.org", "Telegram 官网"},
        {"discord.com", "Discord"},
        {"reddit.com", "Reddit"},
        {"steampowered.com", "Steam"},
        {"epicgames.com", "Epic Games"},
        {"netflix.com", "Netflix"},
        {"spotify.com", "Spotify"},
        {"twitch.tv", "Twitch"},
        {"linkedin.com", "LinkedIn"},
        {"pinterest.com", "Pinterest"},
        {"tumblr.com", "Tumblr"},
        {"dropbox.com", "Dropbox"},
        {"openai.com", "OpenAI"},
        {"anthropic.com", "Anthropic"},
        {"claude.ai", "Claude"},
        {"huggingface.co", "Hugging Face"},
        {"patreon.com", "Patreon"},
        {"onlyfans.com", "OnlyFans"},

        // ===== 银行/金融 =====
        {"icbc.com.cn", "工商银行"},
        {"ccb.com", "建设银行"},
        {"abchina.com", "农业银行"},
        {"boc.cn", "中国银行"},
        {"bankcomm.com", "交通银行"},
        {"cmbchina.com", "招商银行"},
        {"spdb.com.cn", "浦发银行"},
        {"cib.com.cn", "兴业银行"},
        {"citicbank.com", "中信银行"},
        {"cebbank.com", "光大银行"},
        {"psbc.com", "邮储银行"},
        {"pingan.com", "平安"},

        // ===== 运营商/生活缴费 =====
        {"10086.cn", "中国移动"},
        {"chinaunicom.com", "中国联通"},
        {"189.cn", "中国电信"},
        {"12306.cn", "铁路 12306"},

        // ===== 学校/政务 =====
        {"chsi.com.cn", "学信网"},
        {"gov.cn", "中国政府网"},
        {"12345.gov.cn", "政务热线"},
    };

    /**
     * 从用户瞎写的网址里抠出主域名。
     *
     * 输入什么都认：
     *   https://www.taobao.com/xxx?a=1  -> taobao.com
     *   taobao.com                      -> taobao.com
     *   www.taobao.com                  -> taobao.com
     *   192.168.1.1                     -> 192.168.1.1
     *   随手写的「淘宝」                 -> 空（认不出来就不归组，不瞎猜）
     */
    public static String rootDomain(String url) {
        if (url == null) return "";
        String s = url.trim().toLowerCase(Locale.ROOT);
        if (s.isEmpty()) return "";

        // 去掉协议
        int p = s.indexOf("://");
        if (p >= 0) s = s.substring(p + 3);

        // 去掉路径、查询、锚点
        int cut = s.length();
        for (char c : new char[]{'/', '?', '#'}) {
            int i = s.indexOf(c);
            if (i >= 0 && i < cut) cut = i;
        }
        s = s.substring(0, cut);

        // 先剥 userinfo（星N9）：user:pass@host 里的冒号在 @ 之前，
        // 先切端口会把 pass@host 当端口、把 user 当主机，归组全错，
        // 含密码串还可能被当条目标题展示。
        int at = s.lastIndexOf('@');
        if (at >= 0) s = s.substring(at + 1);

        // 端口单独记下来，后面按「主机:端口」归组（IPv6 字面量不处理）
        String port = "";
        int colon = s.indexOf(':');
        if (colon >= 0) {
            String rest = s.substring(colon + 1);
            if (rest.matches("\\d{1,5}")) {
                port = s.substring(colon);  // 含冒号
                s = s.substring(0, colon);
            } else {
                return "";
            }
        }
        // 尾点（FQDN 根点）与无尾点是同一主机，不去会漏填（星N9）
        while (s.endsWith(".")) s = s.substring(0, s.length() - 1);

        s = s.trim();
        if (s.isEmpty()) return "";
        // S13：中文域名归一成 punycode，条目里写 Unicode、浏览器给 xn-- 也能对上
        if (s.contains(".")) { try { s = java.net.IDN.toASCII(s); } catch (Exception ignored) { } }

        // 纯 IP 直接返回
        if (s.matches("\\d{1,3}(\\.\\d{1,3}){3}")) return s;

        // 去掉开头的 www. / m. / wap.
        for (String pre : new String[]{"www.", "m.", "wap.", "mobile."}) {
            if (s.startsWith(pre)) {
                s = s.substring(pre.length());
                break;
            }
        }

        // 没有点的分两种情况：
        //   buttiannet / localhost / 内网机器名 —— 有效主机名，**必须认**
        //   随手写的中文（淘宝、微信）—— 认不出来就返回空，不瞎猜
        //
        // 之前这里写得太严，把 buttiannet 这种自建站也丢了，
        // 导致「同站账号」和「历史建议」全都对不上号。
        if (!s.contains(".")) {
            boolean looksLikeHost = s.matches("[a-z0-9][a-z0-9\\-]*");
            return (looksLikeHost && s.length() >= 3) ? s + port : "";
        }

        String[] parts = s.split("\\.");
        if (parts.length <= 2) return s + port;

        // 共享托管后缀（星N9 扩表）：后缀本身不是站点，租户在它
        // 前面一段——alice.github.io 与 bob.github.io 不是同站，
        // 跨租户互认会把密码填到别人站上。取「租户+后缀」。
        String shared = sharedSuffixOf(s);
        if (shared != null) {
            String[] sp = shared.split("\\.");
            if (parts.length > sp.length) {
                StringBuilder sb = new StringBuilder();
                for (int i = parts.length - sp.length - 1; i < parts.length; i++) {
                    if (sb.length() > 0) sb.append('.');
                    sb.append(parts[i]);
                }
                return sb.toString() + port;
            }
            return s + port;
        }

        String last2 = parts[parts.length - 2] + "." + parts[parts.length - 1];
        // 二级后缀（co.uk/com.cn/me.uk/or.jp…）取三段
        if (isSecondLevelSuffix(last2) && parts.length >= 3) {
            return parts[parts.length - 3] + "." + last2 + port;
        }
        return last2 + port;
    }

    /** 共享托管后缀表（精简版公共后缀，星N9）；命中返回后缀本身 */
    private static final String[] SHARED_SUFFIXES = {
        "github.io", "gitlab.io", "netlify.app", "vercel.app",
        "pages.dev", "blogspot.com", "wordpress.com", "appspot.com",
        "herokuapp.com", "firebaseapp.com", "web.app", "workers.dev",
        "r2.dev", "surge.sh", "gitbook.io", "readthedocs.io",
        "azurewebsites.net", "cloudfront.net", "bitbucket.io",
        "s3.amazonaws.com", "storage.googleapis.com",
        "blob.core.windows.net", "cloudfunctions.net", "run.app",
        "fly.dev", "onrender.com", "railway.app", "deno.dev",
        "repl.co", "glitch.me", "shinyapps.io", "pythonanywhere.com",
        "ngrok.io", "ngrok-free.app", "trycloudflare.com",
    };

    private static String sharedSuffixOf(String host) {
        String best = null;
        for (String suf : SHARED_SUFFIXES) {
            if ((host.equals(suf) || host.endsWith("." + suf))
                    && (best == null || suf.length() > best.length())) {
                best = suf;
            }
        }
        return best;
    }

    /**
     * 二级公共后缀：通用类（co/com/net/org/gov/edu/ac）只在
     * 两字母国家域下成立（foo.com.cn），foo.com.com 不是；
     * 另补 me.uk/or.jp 这类通用类盖不住的（星N9）。
     */
    private static boolean isSecondLevelSuffix(String last2) {
        String[] p = last2.split("\\.");
        if (p.length != 2) return false;
        switch (last2) {
            case "me.uk": case "sch.uk": case "ltd.uk": case "plc.uk":
            case "net.uk": case "nhs.uk": case "police.uk": case "mod.uk":
            case "or.jp": case "ne.jp": case "go.jp": case "ad.jp":
            case "ed.jp": case "gr.jp": case "lg.jp":
            case "asn.au": case "id.au":
            case "gen.nz": case "kiwi.nz": case "maori.nz":
            case "com.br": case "com.tw": case "com.hk": case "com.sg":
            case "com.my": case "com.ph": case "com.vn": case "com.tr":
            case "com.mx": case "com.ar": case "com.co": case "com.pe":
            case "co.kr": case "co.in": case "co.id": case "co.th":
            case "co.za": case "co.il": case "co.nz": case "co.jp":
                return true;
            default:
                break;
        }
        if (p[1].length() != 2) return false;
        switch (p[0]) {
            case "co": case "com": case "net": case "org":
            case "gov": case "edu": case "ac":
                return true;
            default:
                return false;
        }
    }

    /**
     * 展示用网址掩码（星N9）：user:pass@host 里的凭据不许原样
     * 出现在详情页/读屏描述里，掩成 ***@host。无 userinfo 原样返回。
     */
    public static String maskUserinfo(String url) {
        if (url == null) return "";
        int scheme = url.indexOf("://");
        int start = scheme >= 0 ? scheme + 3 : 0;
        int cut = url.length();
        for (char c : new char[]{'/', '?', '#'}) {
            int i = url.indexOf(c, start);
            if (i >= 0 && i < cut) cut = i;
        }
        int at = url.lastIndexOf('@', cut - 1);
        if (at < start) return url;
        return url.substring(0, start) + "***@" + url.substring(at + 1);
    }

    /** 网址 scheme 是否 http/https（星N12 打开白名单）；无 scheme 视为可补 https */
    public static boolean isHttpUrl(String url) {
        if (url == null) return false;
        String s = url.trim().toLowerCase(Locale.ROOT);
        if (s.isEmpty()) return false;
        int p = s.indexOf("://");
        if (p < 0) {
            // intent:... / javascript:... 这类无 // 的 scheme 同样拒
            int colon = s.indexOf(':');
            if (colon > 0 && s.substring(0, colon).matches("[a-z][a-z0-9+.-]*")
                    && !s.substring(colon + 1).matches("\\d+.*")) {
                return false;
            }
            return true;
        }
        String scheme = s.substring(0, p);
        return scheme.equals("http") || scheme.equals("https");
    }

    /**
     * 自动填充用的站点匹配：**注册域等值**才算命中。
     *
     * 以前 Autofill 用的是双向子串包含，库里存 bank.com，
     * 钓鱼页 evilbank.com 也能命中。这里改成把 query 和条目网址
     * 各取 rootDomain 后严格相等：login.bank.com ↔ bank.com 命中，
     * evilbank.com、bank.com.evil.com 都不命中。
     *
     * @param query 当前页面域名（webDomain）或网址
     * @param urls  条目的网址列表
     */
    public static boolean siteMatches(String query, List<String> urls) {
        // S13：页面 webDomain 无端口，条目网址带 :8443 也应命中；
        // 但两边都带端口且不同 = 同主机不同服务，不互填（星N9）。
        String qRoot = rootDomain(query);
        String q = stripPort(qRoot);
        if (q.isEmpty() || urls == null) return false;
        String qPort = portOf(qRoot);
        for (String u : urls) {
            if (u == null) continue;
            String uRoot = rootDomain(u);
            if (!q.equals(stripPort(uRoot))) continue;
            String uPort = portOf(uRoot);
            if (!qPort.isEmpty() && !uPort.isEmpty() && !qPort.equals(uPort)) continue;
            return true;
        }
        return false;
    }

    private static String portOf(String host) {
        if (host == null) return "";
        int i = host.lastIndexOf(':');
        return i > 0 ? host.substring(i) : "";
    }

    private static String stripPort(String host) {
        if (host == null) return "";
        int i = host.lastIndexOf(':');
        return i > 0 ? host.substring(0, i) : host;
    }

    /**
     * 一条记录的所有站点标识（一条记录可以有多个网址）。
     */
    public static List<String> domainKeys(List<String> urls) {
        List<String> out = new ArrayList<>();
        if (urls == null) return out;
        for (String u : urls) {
            String d = rootDomain(u);
            if (!d.isEmpty() && !out.contains(d)) out.add(d);
        }
        return out;
    }

    /**
     * 拿用户已输入的片段去匹配常见站点，返回建议列表。
     * 空片段返回空（不主动弹一堆）。
     */
    public static List<String[]> suggest(String typed, int limit) {
        List<String[]> out = new ArrayList<>();
        if (typed == null) return out;
        String q = typed.trim().toLowerCase(Locale.ROOT);
        // 去掉协议和 www，方便匹配
        String clean = q;
        int p = clean.indexOf("://");
        if (p >= 0) clean = clean.substring(p + 3);
        if (clean.startsWith("www.")) clean = clean.substring(4);
        if (clean.isEmpty()) return out;

        // 已经写完整了就别打扰
        if (clean.contains(".") && clean.length() > 6 && looksComplete(clean)) return out;

        // 去重靠这个集合：同一个域名只出现一次。
        // （库里手滑写重复过 alipay.com，结果建议里冒出两条「支付宝」）
        java.util.Set<String> seen = new java.util.HashSet<>();

        // 第一轮：域名前缀匹配，或中文名包含
        for (String[] site : COMMON_SITES) {
            if (!seen.add(site[0])) continue;
            if (site[0].startsWith(clean)
                    || site[1].toLowerCase(Locale.ROOT).contains(clean)) {
                out.add(site);
                if (out.size() >= limit) return out;
            }
        }
        // 第二轮：域名包含匹配，补前面的空位
        for (String[] site : COMMON_SITES) {
            if (out.size() >= limit) return out;
            if (!seen.add(site[0])) continue;
            if (site[0].contains(clean)) {
                out.add(site);
            }
        }
        return out;
    }

    /** 看着像已经写好的完整域名就别再弹建议了 */
    private static boolean looksComplete(String s) {
        String d = rootDomain(s);
        if (d.isEmpty()) return false;
        for (String[] site : COMMON_SITES) {
            if (site[0].equals(d)) return true;
        }
        return false;
    }

    /**
     * 从用户自己存过的记录里出建议。
     *
     * 之前只查内置的那张常见站点表，所以宝宝输 buttiannet 这种
     * 自己建的站当然一个建议都没有 —— 内置表里根本没有它。
     * 真正该优先给的提示是「你以前记过这个站」，那才是他记不全网址时想要的。
     *
     * @param typed 当前输入
     * @param known 用户库里已有记录的 (网站名, 主域名) 对，按出现次数从多到少排
     */
    public static List<String[]> suggestFromKnown(String typed, List<String[]> known,
                                                  List<String[]> exclude, int limit) {
        List<String[]> out = new ArrayList<>();
        if (typed == null || known == null || known.isEmpty()) return out;

        String q = typed.trim().toLowerCase(Locale.ROOT);
        if (q.isEmpty()) return out;
        String clean = q;
        int p = clean.indexOf("://");
        if (p >= 0) clean = clean.substring(p + 3);
        if (clean.startsWith("www.")) clean = clean.substring(4);

        for (String[] item : known) {
            if (item == null || item.length < 2) continue;
            String name = item[0] == null ? "" : item[0].toLowerCase(Locale.ROOT);
            String domain = item[1] == null ? "" : item[1].toLowerCase(Locale.ROOT);
            if (domain.isEmpty()) continue;
            if (containsPair(exclude, item)) continue;

            // 已经敲得和某个已知站点完全一样 —— 不用再提示它了。
            // 这一条不能放在「有没有点」的分支里判断：
            // 自建站（buttiannet）是没有点的，但它同样会「写完整」，
            // 之前只在含点的分支里判，导致自建站写完了还在弹建议。
            if (domain.equals(clean)) continue;

            // 没写点：可能在打站点名（补天/淘宝），也可能在打域名的头几个字母
            // 写了点：多半在打域名，按前缀或包含匹配
            boolean hit = name.contains(clean)
                    || domain.startsWith(clean)
                    || domain.contains(clean);

            if (hit) {
                out.add(item);
                if (out.size() >= limit) return out;
            }
        }
        return out;
    }

    private static boolean containsPair(List<String[]> list, String[] item) {
        if (list == null) return false;
        for (String[] x : list) {
            if (x != null && x.length >= 2 && x[1] != null && x[1].equals(item[1])) return true;
        }
        return false;
    }

    /**
     * 域名反查站点名：taobao.com -> 淘宝。
     * 查不到就返回空，调用方自己决定用域名顶。
     */
    public static String lookupTitle(String url) {
        if (url == null) return "";
        String d = rootDomain(url);
        if (d.isEmpty()) return "";
        for (String[] site : COMMON_SITES) {
            if (site[0].equals(d)) return site[1];
        }
        // 二级域名也能试试：mail.google.com 的 rootDomain 已是 google.com
        for (String[] site : COMMON_SITES) {
            if (rootDomain(site[0]).equals(d)) return site[1];
        }
        return "";
    }

    /**
     * 站点名反查域名：淘宝 -> taobao.com。
     *
     * 中文名、英文名、域名片段都试。查不到返回空，
     * 调用方自己决定怎么处理（通常是留着让用户自己写）。
     */
    public static String lookupDomain(String name) {
        if (name == null) return "";
        String q = name.trim();
        if (q.isEmpty()) return "";
        String low = q.toLowerCase(Locale.ROOT);

        // 1) 完全等于中文名/英文名
        for (String[] site : COMMON_SITES) {
            if (site[1].equalsIgnoreCase(q)) return site[0];
        }
        // 2) 忽略大小写的完全匹配
        for (String[] site : COMMON_SITES) {
            if (site[1].toLowerCase(Locale.ROOT).equals(low)) return site[0];
        }
        // 3) 站点名包含输入（"淘宝网" -> "淘宝"）
        for (String[] site : COMMON_SITES) {
            if (site[1].contains(q)) return site[0];
        }
        // 4) 输入包含站点名（"用淘宝" -> "淘宝"）
        for (String[] site : COMMON_SITES) {
            if (q.contains(site[1])) return site[0];
        }
        // 5) 当成域名片段："taobao" -> "taobao.com"
        for (String[] site : COMMON_SITES) {
            if (site[0].startsWith(low + ".")) return site[0];
        }
        return "";
    }

    /** 把同一站点的记录归组，保持原有顺序 */
    public static Map<String, List<Integer>> groupByDomain(List<String> domainKeysPerEntry) {
        Map<String, List<Integer>> groups = new LinkedHashMap<>();
        for (int i = 0; i < domainKeysPerEntry.size(); i++) {
            String d = domainKeysPerEntry.get(i);
            if (d == null || d.isEmpty()) continue;
            List<Integer> list = groups.get(d);
            if (list == null) {
                list = new ArrayList<>();
                groups.put(d, list);
            }
            list.add(i);
        }
        return groups;
    }
}
