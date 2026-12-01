package com.kemi.vault.autofill;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * 待确认的自动保存。
 *
 * 系统回调 onSaveRequest 时，本鱼不能当场弹确认框（面板盖在别人应用上），
 * 也不能不问就存（可能是打错的密码）。所以先搁这儿，
 * 等用户下次打开可密时再问一句。
 */
public class PendingSave {

    private static final String FILE = "pending_save";
    private static final String KEY = "items";
    /** 最多攒这么多，太多说明用户根本没在管，别无限堆 */
    private static final int MAX = 20;

    private final SharedPreferences sp;

    public PendingSave(Context ctx) {
        sp = ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE);
    }

    /** 一条待确认记录 */
    public static class Item {
        public String title;
        public String url;
        public String username;
        public String password;
        public String email;
        public String phone;
        public long capturedAt;

        public Item() {
        }

        public Item(String title, String url, String username, String password,
                    String email, String phone, long capturedAt) {
            this.title = title;
            this.url = url;
            this.username = username;
            this.password = password;
            this.email = email;
            this.phone = phone;
            this.capturedAt = capturedAt;
        }

        public String describe() {
            StringBuilder sb = new StringBuilder();
            sb.append(title == null || title.isEmpty() ? "(未知)" : title);
            if (username != null && !username.isEmpty()) sb.append("  ·  ").append(username);
            else if (email != null && !email.isEmpty()) sb.append("  ·  ").append(email);
            return sb.toString();
        }
    }

    public List<Item> all() {
        List<Item> out = new ArrayList<>();
        String raw = sp.getString(KEY, null);
        if (raw == null) return out;
        try {
            JSONArray arr = new JSONArray(raw);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.getJSONObject(i);
                Item it = new Item();
                it.title = o.optString("t", "");
                it.url = o.optString("u", "");
                it.username = o.optString("n", "");
                it.password = o.optString("p", "");
                it.email = o.optString("e", "");
                it.phone = o.optString("m", "");
                it.capturedAt = o.optLong("at", 0);
                out.add(it);
            }
        } catch (Exception ignored) {
        }
        return out;
    }

    /** 加一条。同样的账号+密码已经有了就不重复加。 */
    public void add(Item item) {
        if (item == null) return;
        if (item.password == null) item.password = "";
        if (item.username == null) item.username = "";

        // 全空没意义
        if (item.password.isEmpty() && item.username.isEmpty()
                && item.email.isEmpty() && item.phone.isEmpty()) {
            return;
        }

        List<Item> list = all();

        // 去重：同标题 + 同账号 + 同密码，就不再存
        for (Item x : list) {
            if (eq(x.title, item.title)
                    && eq(x.username, item.username)
                    && eq(x.password, item.password)
                    && eq(x.email, item.email)) {
                return;
            }
        }

        list.add(0, item);
        while (list.size() > MAX) {
            list.remove(list.size() - 1);
        }
        persist(list);
    }

    public void remove(Item item) {
        List<Item> list = all();
        for (int i = 0; i < list.size(); i++) {
            Item x = list.get(i);
            if (eq(x.title, item.title) && eq(x.username, item.username)
                    && eq(x.password, item.password) && x.capturedAt == item.capturedAt) {
                list.remove(i);
                break;
            }
        }
        persist(list);
    }

    public void clear() {
        sp.edit().remove(KEY).apply();
    }

    public int count() {
        return all().size();
    }

    private void persist(List<Item> list) {
        try {
            JSONArray arr = new JSONArray();
            for (Item it : list) {
                JSONObject o = new JSONObject();
                o.put("t", nz(it.title));
                o.put("u", nz(it.url));
                o.put("n", nz(it.username));
                o.put("p", nz(it.password));
                o.put("e", nz(it.email));
                o.put("m", nz(it.phone));
                o.put("at", it.capturedAt);
                arr.put(o);
            }
            sp.edit().putString(KEY, arr.toString()).apply();
        } catch (Exception ignored) {
        }
    }

    private static String nz(String s) {
        return s == null ? "" : s;
    }

    private static boolean eq(String a, String b) {
        String x = a == null ? "" : a;
        String y = b == null ? "" : b;
        return x.equals(y);
    }
}
