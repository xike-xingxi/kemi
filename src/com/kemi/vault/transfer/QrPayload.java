package com.kemi.vault.transfer;

import com.kemi.vault.data.Entry;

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
 *   s=TOTP 密钥  y=条目类型  c=自定义字段对象
 *   a=TOTP 算法（非 SHA1 才写）  d=TOTP 位数（非 6 才写）  r=TOTP 周期（非 30 才写）
 * 后加的字段老版本解码器会直接忽略，不影响兼容。
 */
public final class QrPayload {

    private static final String PREFIX = "KEMI1:";

    private QrPayload() {
    }

    /** 把一条记录编码成二维码文本 */
    public static String encode(Entry e) {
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
            return PREFIX + o.toString();
        } catch (Exception ex) {
            return PREFIX + "{}";
        }
    }

    /** 这是不是一个可密二维码 */
    public static boolean looks(String text) {
        return text != null && text.startsWith(PREFIX);
    }

    /**
     * 解出一条记录。解析失败返回 null。
     * 解出来的 Entry 是全新的，没有 id，交给 Vault 保存时再分配。
     */
    public static Entry decode(String text) {
        if (!looks(text)) return null;
        try {
            String json = text.substring(PREFIX.length()).trim();
            JSONObject o = new JSONObject(json);

            Entry e = new Entry();
            e.title = o.optString("t", "");
            e.username = o.optString("n", "");
            e.email = o.optString("e", "");
            e.phone = o.optString("m", "");
            e.password = o.optString("p", "");
            e.notes = o.optString("o", "");
            e.totpSecret = o.optString("s", "");
            String algo = o.optString("a", "SHA1");
            e.totpAlgo = com.kemi.vault.crypto.Totp.isKnownAlgo(algo) ? algo : "SHA1";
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

            // 什么都没解出来，认为是废的
            if (e.title.isEmpty() && e.username.isEmpty() && e.password.isEmpty()
                    && e.email.isEmpty() && e.urls.isEmpty()) {
                return null;
            }
            int type = o.optInt("y", Entry.TYPE_LOGIN);
            e.type = (type >= Entry.TYPE_LOGIN && type <= Entry.TYPE_IDENTITY)
                    ? type : Entry.TYPE_LOGIN;
            return e;
        } catch (Exception ex) {
            return null;
        }
    }

    private static String nz(String s) {
        return s == null ? "" : s;
    }
}
