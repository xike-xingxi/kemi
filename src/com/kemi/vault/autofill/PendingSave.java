package com.kemi.vault.autofill;

import android.content.Context;
import android.content.SharedPreferences;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;
import android.util.Log;

import com.kemi.vault.crypto.Crypto;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.security.KeyStore;
import java.util.ArrayList;
import java.util.List;

import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;

/**
 * 待确认的自动保存。
 *
 * 系统回调 onSaveRequest 时，可密不能当场弹确认框（面板盖在别人应用上），
 * 也不能不问就存（可能是打错的密码）。所以先搁这儿，
 * 等用户下次打开可密时再问一句。
 *
 * 落盘格式（1.7.5 起）：账号密码先序列化成字节，再用 Android Keystore 里
 * 一把独立密钥（alias kemi_pending_key）做 AES-256-GCM 加密，Base64 后
 * 才写 SharedPreferences。以前这里是明文 JSON——对密码箱是设计级倒退，
 * 这次改掉。老版本的明文数据会在第一次读取时自动迁移成加密格式，
 * 迁完即删明文。
 *
 * 这把密钥不绑生物认证：Autofill 服务在库锁着的时候也要能写暂存，
 * 没法要求用户先验指纹。它防的是「暂存文件被单独拷走/被备份读走」，
 * 密钥留在 Keystore 里不随文件走。
 */
public class PendingSave {

    private static final String TAG = "KemiPending";
    private static final String FILE = "pending_save";
    /** 老版本的明文 key，只用于一次性迁移，迁完删除 */
    private static final String KEY_LEGACY = "items";
    /** 加密后的 key */
    private static final String KEY_ENC = "items_enc";
    private static final String KEY_ALIAS = "kemi_pending_key";
    /** 最多攒这么多，太多说明用户根本没在管，别无限堆 */
    private static final int MAX = 20;
    private static final String KEY_COUNT = "count_cache";
    private static final String KEY_EVICTED = "evicted_count";
    private static final long EXPIRE_MS = 7L * 24 * 3600 * 1000; // S12：7 天过期

    private final SharedPreferences sp;
    private final Context appCtx;

    public PendingSave(Context ctx) {
        appCtx = ctx.getApplicationContext();
        sp = appCtx.getSharedPreferences(FILE, Context.MODE_PRIVATE);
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
        /** 原生 App 来源包名（v3）；浏览器来源为空，不记浏览器包名 */
        public String packageName = "";

        /**
         * 确认保存时组装成条目：包名合法才写入 packageNames；
         * url 只在是域名且不等于包名时才加，不再把包名补成 https 网址。
         */
        public com.kemi.vault.data.Entry toEntry(String entryTitle) {
            com.kemi.vault.data.Entry e = new com.kemi.vault.data.Entry();
            e.title = entryTitle == null || entryTitle.trim().isEmpty()
                    ? nz(title) : entryTitle.trim();
            e.type = com.kemi.vault.data.Entry.TYPE_LOGIN;
            e.categoryId = com.kemi.vault.data.Category.ID_LOGIN;
            e.username = nz(username);
            e.email = nz(email);
            e.phone = nz(phone);
            e.password = nz(password);
            String u = nz(url).trim();
            if (!u.isEmpty() && !u.equals(nz(packageName).trim())) {
                if (!u.startsWith("http://") && !u.startsWith("https://")
                        && u.contains(".")) {
                    u = "https://" + u;
                }
                e.urls.add(u);
            }
            if (com.kemi.vault.data.Entry.isValidPackageName(nz(packageName).trim())) {
                e.addPackage(nz(packageName).trim());
            }
            return e;
        }

        /** 把包名并入已有条目（待确认更新已有条目时用），非法/重复不加 */
        public boolean applyPackageTo(com.kemi.vault.data.Entry e) {
            if (e == null) return false;
            return e.addPackage(nz(packageName).trim());
        }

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
        String enc = sp.getString(KEY_ENC, null);
        if (enc != null) {
            try {
                byte[] blob = Base64.decode(enc, Base64.NO_WRAP);
                byte[] plain = Crypto.decrypt(getOrCreateKey(), blob);
                try {
                    List<Item> raw = itemsFromBytes(plain);
                    List<Item> items = pruneExpired(raw);
                    // 星N20：过期清掉后落盘+同步计数，不留陈旧 count
                    if (items.size() != raw.size()) persist(items);
                    return items;
                } finally {
                    Crypto.wipe(plain);
                }
            } catch (Exception e) {
                // 密钥没了/数据坏了：这批暂存解不开，清掉重来，别一直报错
                Log.w(TAG, "暂存解密失败，清掉重来：" + e.getClass().getSimpleName());
                // 星N20：计数同步清零，不留「有 N 条待确认」假象
                sp.edit().remove(KEY_ENC).putInt(KEY_COUNT, 0).commit();
                return new ArrayList<>();
            }
        }

        // 老版本明文：读出来 → 立刻加密重存 → 删明文
        String legacy = sp.getString(KEY_LEGACY, null);
        if (legacy != null) {
            List<Item> items = parseLegacyJson(legacy);
            persist(items);
            return items;
        }
        return new ArrayList<>();
    }

    /** 解析老版本的明文 JSON（只为迁移保留） */
    private List<Item> parseLegacyJson(String raw) {
        List<Item> out = new ArrayList<>();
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
                it.packageName = o.optString("k", "");
                out.add(it);
            }
        } catch (Exception e) {
            Log.w(TAG, "老暂存解析失败：" + e.getClass().getSimpleName());
        }
        return out;
    }

    /** 加一条。同样的账号+密码已经有了就不重复加。 */
    public void add(Item item) {
        if (item == null) return;
        if (item.password == null) item.password = "";
        if (item.username == null) item.username = "";
        if (item.title == null) item.title = "";
        if (item.url == null) item.url = "";
        if (item.email == null) item.email = "";
        if (item.phone == null) item.phone = "";
        if (item.packageName == null) item.packageName = "";
        if (!com.kemi.vault.data.Entry.isValidPackageName(item.packageName.trim())) {
            item.packageName = "";
        } else {
            item.packageName = item.packageName.trim();
        }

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
                    && eq(x.email, item.email)
                    && eq(x.phone, item.phone)
                    && eq(x.url, item.url)
                    && eq(x.packageName, item.packageName)) {
                return;
            }
        }

        list.add(0, item);
        int evicted = 0;
        while (list.size() > MAX) {
            list.remove(list.size() - 1);
            evicted++;
        }
        if (evicted > 0) {
            // 星N20：满了静默淘汰最旧的要留痕，待确认页提示
            sp.edit().putInt(KEY_EVICTED,
                    sp.getInt(KEY_EVICTED, 0) + evicted).commit();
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
        sp.edit().remove(KEY_ENC).remove(KEY_LEGACY)
                .putInt(KEY_COUNT, 0).putInt(KEY_EVICTED, 0).commit();
    }

    /** 因满 20 条被淘汰的累计数（星N20），待确认页显示提示 */
    public int evictedCount() {
        return sp.getInt(KEY_EVICTED, 0);
    }

    /** P9：条数明文缓存（非敏感），进主页/设置页不再主线程解密暂存 */
    public int count() {
        if (sp.contains(KEY_COUNT)) return sp.getInt(KEY_COUNT, 0);
        int n = all().size();
        sp.edit().putInt(KEY_COUNT, n).commit();
        return n;
    }

    static List<Item> pruneExpired(List<Item> items) {
        long now = System.currentTimeMillis();
        List<Item> out = new ArrayList<>();
        for (Item it : items) {
            if (it.capturedAt > 0 && now - it.capturedAt > EXPIRE_MS) continue;
            out.add(it);
        }
        return out;
    }

    private void persist(List<Item> list) {
        try {
            byte[] plain = itemsToBytes(list);
            byte[] blob;
            try {
                blob = Crypto.encrypt(getOrCreateKey(), plain);
            } finally {
                Crypto.wipe(plain);
            }
            boolean ok = sp.edit()
                    .putString(KEY_ENC, Base64.encodeToString(blob, Base64.NO_WRAP))
                    .putInt(KEY_COUNT, list.size())
                    .remove(KEY_LEGACY)
                    .commit();
            if (!ok) Log.w(TAG, "暂存写入未落盘");
        } catch (Exception e) {
            // 只记异常类名，绝不把内容打进日志
            Log.w(TAG, "暂存写入失败：" + e.getClass().getSimpleName());
        }
    }

    // ---------------- 序列化（纯 Java，单测直接测这层） ----------------

    /**
     * 暂存序列化版本标记：负数与旧格式的 count（>=0）不会撞。
     * v2 = MARKER + count + 每项 7 个 writeUTF（含 packageName）+ capturedAt；
     * 旧格式 = count + 每项 6 个 writeUTF + capturedAt，读端兼容。
     */
    private static final int FORMAT_MARKER_V2 = -20261214;

    /** 条目列表 -> 字节（v2，带 packageName） */
    public static byte[] itemsToBytes(List<Item> list) throws Exception {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        DataOutputStream out = new DataOutputStream(bos);
        out.writeInt(FORMAT_MARKER_V2);
        out.writeInt(list.size());
        for (Item it : list) {
            out.writeUTF(nz(it.title));
            out.writeUTF(nz(it.url));
            out.writeUTF(nz(it.username));
            out.writeUTF(nz(it.password));
            out.writeUTF(nz(it.email));
            out.writeUTF(nz(it.phone));
            out.writeUTF(nz(it.packageName));
            out.writeLong(it.capturedAt);
        }
        out.flush();
        return bos.toByteArray();
    }

    /** 字节 -> 条目列表，兼容旧格式（无 packageName，读为 ""） */
    public static List<Item> itemsFromBytes(byte[] data) throws Exception {
        List<Item> out = new ArrayList<>();
        DataInputStream in = new DataInputStream(new ByteArrayInputStream(data));
        int first = in.readInt();
        boolean v2 = first == FORMAT_MARKER_V2;
        int count = v2 ? in.readInt() : first;
        if (count < 0 || count > 1000) throw new IllegalArgumentException("暂存条数异常");
        for (int i = 0; i < count; i++) {
            Item it = new Item();
            it.title = in.readUTF();
            it.url = in.readUTF();
            it.username = in.readUTF();
            it.password = in.readUTF();
            it.email = in.readUTF();
            it.phone = in.readUTF();
            it.packageName = v2 ? in.readUTF() : "";
            it.capturedAt = in.readLong();
            out.add(it);
        }
        return out;
    }

    // ---------------- Keystore 密钥 ----------------

    /** 取暂存加密密钥，没有就建一把。不绑用户认证，理由见类注释 */
    private SecretKey getOrCreateKey() throws Exception {
        KeyStore ks = KeyStore.getInstance("AndroidKeyStore");
        ks.load(null);
        java.security.Key k = ks.getKey(KEY_ALIAS, null);
        if (k instanceof SecretKey) return (SecretKey) k;

        KeyGenerator kg = KeyGenerator.getInstance(
                KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
        kg.init(new KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build());
        return kg.generateKey();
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
