package com.kemi.vault.transfer;

import com.kemi.vault.data.Category;
import com.kemi.vault.data.Entry;
import com.kemi.vault.data.Tombstone;

import org.json.JSONArray;
import org.json.JSONObject;

/**
 * 一条记录在二维码里的编码。
 *
 * 用紧凑的短字段名省字节——二维码容量有限，字段名长一点就得多升一个版本，
 * 码子变大就不好扫。
 *
 * 格式：KEMI1:{json}
 *   t=标题  u=网址数组  n=账号  e=邮箱  m=手机  p=密码  o=备注
 *   s=TOTP 密钥  y=条目类型（含自定义编号）  c=自定义字段对象
 *   a=TOTP 算法（非 SHA1 才写）  d=TOTP 位数（非 6 才写）  r=TOTP 周期（非 30 才写）
 *   i=条目 id  v=createdAt  w=updatedAt（v3，接收端可走合并判定）
 *   f=置顶（1 才写）  x=deletedAt（软删才写）  k=包名数组
 *   g=分类定义 {i=id,n=name,b=builtin,u=number}  z=墓碑 {i=id,x=deletedAt}
 * 后加的字段老版本解码器会直接忽略，不影响兼容；但老版本会丢
 * 置顶/包名/分类定义/墓碑，自定义 type 被钳成登录（降级口径见 README）。
 * 密码历史不带（既有取舍）。
 */
public final class QrPayload {

    private static final String PREFIX = "KEMI1:";

    private QrPayload() {
    }

    /** 解码完整结果：条目 + 分类定义（可空）+ 墓碑（可空） */
    public static final class Decoded {
        public Entry entry;
        public Category category;
        public Tombstone tombstone;
    }

    /** 把一条记录编码成二维码文本（只带 categoryId/type，不带分类定义名） */
    public static String encode(Entry e) {
        return encode(e, null);
    }

    /** 把一条记录连同其分类定义编码（分类随二维码传递的正确入口） */
    public static String encode(Entry e, Category category) {
        try {
            JSONObject o = new JSONObject();
            o.put("t", nz(e.title));
            if (!e.urls.isEmpty()) {
                JSONArray arr = new JSONArray();
                for (String u : e.urls) arr.put(nz(u));
                o.put("u", arr);
            }
            if (!e.username.isEmpty()) o.put("n", e.username);
            if (!e.email.isEmpty()) o.put("e", e.email);
            if (!e.phone.isEmpty()) o.put("m", e.phone);
            if (!e.password.isEmpty()) o.put("p", e.password);
            if (!e.notes.isEmpty()) o.put("o", e.notes);
            // 以前漏了 TOTP 密钥，传过去的记录动态码就废了，这次带上
            if (!e.totpSecret.isEmpty()) o.put("s", e.totpSecret);
            if (e.totpAlgo != null && !"SHA1".equals(e.totpAlgo)) o.put("a", e.totpAlgo);
            if (e.totpDigits != 6) o.put("d", e.totpDigits);
            if (e.totpPeriod != 30) o.put("r", e.totpPeriod);
            if (e.type != Entry.TYPE_LOGIN) o.put("y", e.type);
            if (e.custom != null && !e.custom.isEmpty()) {
                JSONObject c = new JSONObject();
                for (java.util.Map.Entry<String, String> en : e.custom.entrySet()) {
                    c.put(en.getKey(), nz(en.getValue()));
                }
                o.put("c", c);
            }
            // ---- v3 字段：非默认才写，省二维码容量 ----
            if (e.id != null && !e.id.isEmpty()) o.put("i", e.id);
            if (e.createdAt > 0) o.put("v", e.createdAt);
            if (e.updatedAt > 0) o.put("w", e.updatedAt);
            if (e.pinned) o.put("f", 1);
            if (e.deletedAt > 0) {
                o.put("x", e.deletedAt);
                JSONObject z = new JSONObject();
                z.put("i", nz(e.id));
                z.put("x", e.deletedAt);
                o.put("z", z);
            }
            java.util.List<String> pkgs = Entry.sanitizePackageNames(e.packageNames);
            if (!pkgs.isEmpty()) {
                JSONArray arr = new JSONArray();
                for (String pkg : pkgs) arr.put(pkg);
                o.put("k", arr);
            }
            if (category != null && category.id != null && !category.id.isEmpty()) {
                JSONObject g = new JSONObject();
                g.put("i", category.id);
                g.put("n", nz(category.name));
                if (category.builtin) g.put("b", 1);
                g.put("u", category.number);
                o.put("g", g);
            }
            // 条目 categoryId 单独带，接收端重映射靠它
            if (e.categoryId != null && !e.categoryId.isEmpty()) {
                o.put("g2", e.categoryId);
            }
            return PREFIX + o.toString();
        } catch (Exception ex) {
            // 星N21：编码失败显式返回 null，调用方报错；
            // 绝不静默返回 KEMI1:{} 照常画一张空码
            return null;
        }
    }

    /** 只编码一块墓碑（分享「这条已删」时用，接收端走合并判定防复活） */
    public static String encodeTombstone(Tombstone t) {
        if (t == null || t.id == null || t.id.isEmpty() || t.deletedAt <= 0) {
            return null;
        }
        try {
            JSONObject o = new JSONObject();
            JSONObject z = new JSONObject();
            z.put("i", t.id);
            z.put("x", t.deletedAt);
            o.put("z", z);
            return PREFIX + o.toString();
        } catch (Exception ex) {
            return null;
        }
    }

    /** 这是不是一个可密二维码 */
    public static boolean looks(String text) {
        return text != null && text.startsWith(PREFIX);
    }

    /**
     * 解出一条记录（全字段）。解析失败返回 null。
     * 分类定义/墓碑需要时用 decodeFull。
     */
    public static Entry decode(String text) {
        Decoded d = decodeFull(text);
        return d == null ? null : d.entry;
    }

    /**
     * 解出完整载荷：条目 + 分类定义 + 墓碑。
     * 只有墓碑的载荷 entry 为 null、tombstone 非空。
     * 接收端接法：vault.importCategory(d.category) 落位分类并重映射条目，
     * 再 vault.merge(单条列表) 让新旧/墓碑判定生效；
     * 不要给软删条目分配新 id 当新条目存（会绕过墓碑）。
     */
    public static Decoded decodeFull(String text) {
        if (!looks(text)) return null;
        try {
            String json = text.substring(PREFIX.length()).trim();
            JSONObject o = new JSONObject(json);

            Decoded d = new Decoded();

            JSONObject z = o.optJSONObject("z");
            if (z != null) {
                String zid = z.optString("i", "");
                long zx = z.optLong("x", 0);
                if (!zid.isEmpty() && zx > 0) d.tombstone = new Tombstone(zid, zx);
            }

            JSONObject g = o.optJSONObject("g");
            if (g != null) {
                String gid = g.optString("i", "");
                if (!gid.isEmpty()) {
                    Category c = new Category();
                    c.id = gid;
                    c.name = g.optString("n", "");
                    c.builtin = g.optInt("b", 0) == 1 || c.isBuiltinId();
                    c.number = g.optInt("u", c.isBuiltinId()
                            ? Category.builtinNumber(gid) : 0);
                    d.category = c;
                }
            }

            Entry e = new Entry();
            e.title = o.optString("t", "");
            e.username = o.optString("n", "");
            e.email = o.optString("e", "");
            e.phone = o.optString("m", "");
            e.password = o.optString("p", "");
            e.notes = o.optString("o", "");
            e.totpSecret = o.optString("s", "");
            // 星N13：算法归一（SHA-256 也认），真不认识/密钥
            // 格式不对整条拒绝，不降级 SHA1、不收坏密钥
            String algo = com.kemi.vault.crypto.Totp.normalizeAlgo(
                    o.optString("a", "SHA1"));
            if (algo == null) return null;
            e.totpAlgo = algo;
            if (!e.totpSecret.isEmpty()
                    && !com.kemi.vault.crypto.Totp.isValidSecret(e.totpSecret)) {
                return null;
            }
            int digits = o.optInt("d", 6);
            e.totpDigits = (digits >= 6 && digits <= 8) ? digits : 6;
            int period = o.optInt("r", 30);
            e.totpPeriod = (period > 0 && period <= 300) ? period : 30;

            JSONArray arr = o.optJSONArray("u");
            if (arr != null) {
                for (int i = 0; i < arr.length(); i++) {
                    String u = arr.optString(i, "");
                    if (!u.isEmpty()) e.urls.add(u);
                }
            }

            JSONObject cust = o.optJSONObject("c");
            if (cust != null) {
                java.util.Iterator<String> keys = cust.keys();
                while (keys.hasNext()) {
                    String k = keys.next();
                    String val = cust.optString(k, "");
                    if (!k.isEmpty() && !val.isEmpty()) e.custom.put(k, val);
                }
            }

            // 什么都没解出来且没有墓碑，认为是废的（建议 10：
            // 纯备注/TOTP/手机/自定义字段的笔记类条目也要能传）
            if (e.title.isEmpty() && e.username.isEmpty() && e.password.isEmpty()
                    && e.email.isEmpty() && e.urls.isEmpty()
                    && e.notes.isEmpty() && e.totpSecret.isEmpty()
                    && e.phone.isEmpty() && e.custom.isEmpty()) {
                return d.tombstone == null ? null : d;
            }

            // type：自定义编号原样保留（旧版钳 0-3 是降级行为，新版不钳）
            int type = o.optInt("y", Entry.TYPE_LOGIN);
            e.type = type >= 0 ? type : Entry.TYPE_LOGIN;

            // ---- v3 字段 ----
            String id = o.optString("i", "");
            if (!id.isEmpty()) e.id = id;
            long created = o.optLong("v", 0);
            if (created > 0) e.createdAt = created;
            long updated = o.optLong("w", 0);
            if (updated > 0) e.updatedAt = updated;
            e.pinned = o.optInt("f", 0) == 1;
            long deleted = o.optLong("x", 0);
            e.deletedAt = deleted > 0 ? deleted : 0;
            JSONArray pkgs = o.optJSONArray("k");
            if (pkgs != null) {
                for (int i = 0; i < pkgs.length(); i++) {
                    e.addPackage(pkgs.optString(i, ""));
                }
            }
            String categoryId = o.optString("g2", "");
            if (categoryId.isEmpty() && d.category != null) categoryId = d.category.id;
            e.categoryId = categoryId;
            if (d.category != null && d.category.id.equals(e.categoryId)
                    && d.category.number > 0) {
                e.type = d.category.number;
            }
            if (e.deletedAt > 0 && d.tombstone == null && !e.id.isEmpty()) {
                d.tombstone = new Tombstone(e.id, e.deletedAt);
            }

            d.entry = e;
            return d;
        } catch (Exception ex) {
            return null;
        }
    }

    private static String nz(String s) {
        return s == null ? "" : s;
    }
}
