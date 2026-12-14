package com.kemi.vault.data;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.ArrayList;
import java.util.List;

/**
 * 字段（分类）管理。
 *
 * 宝宝原来的「类型」只有登录/银行卡/笔记/身份四个硬编码选项，
 * 不够用 —— 申请 API 的网站想标记成 API，工作号想标记成工作。
 *
 * 现在改成可自定义的字段列表：
 *   - 内置四个默认项（登录/银行卡/笔记/身份），不能删，但能改名
 *   - 可以自己加，比如「API」「工作」「私人」「游戏」
 *   - 一条记录只归一个字段（宝宝定的：分细致点就行）
 *
 * ## 关键设计：记录里存 id，不存名字
 *
 * 每条记录存的是字段的 **id**（比如 "f_api"），不是「API」这三个字。
 * 这样宝宝把「API」改名成「接口」，所有记录自动跟着变，
 * 不用去改几百条记录。删字段时记录会回退到默认字段。
 *
 * 字段定义本身存 SharedPreferences —— 它不是敏感数据，
 * 而且要在锁屏状态下也能读（列表页要按字段筛选）。
 *
 * 格式 v3 起定义同时进加密库（Vault.categories），随备份/二维码传递；
 * SharedPreferences 降为本机缓存与老库迁移源（B-1）：
 *   exportCategories()    SP -> Category 列表
 *   reconcileCategories() 保存/导出/导入前统一入口：分类门控开时
 *                         SP 灌入，门控关时反向刷 SP 缓存（B-3R 双标志）
 *   syncIntoVault()       旧名保留，内部同 reconcile 门控
 *   syncFromVault()       库内定义写回 SP 供 UI 显示
 * 分类 CRUD 事实源是 Vault API（addCategory/renameCategory/
 * removeCategory）+ syncFromVault + 保存。v3 库绝不许 SP 旧定义
 * 盖库内新定义、SP 残留复活已删分类。
 */
public final class FieldStore {

    private static final String FILE = "fields";
    private static final String KEY_ORDER = "order";        // id 列表，逗号分隔
    private static final String KEY_NAME_PREFIX = "name_";  // name_<id> = 显示名
    private static final String KEY_BUILTIN_PREFIX = "bi_"; // bi_<id> = 是否内置

    /** 内置字段的 id —— 和老的 Entry.type 一一对应，保证老数据能接上 */
    public static final String ID_LOGIN = "builtin_login";
    public static final String ID_CARD = "builtin_card";
    public static final String ID_NOTE = "builtin_note";
    public static final String ID_IDENTITY = "builtin_identity";

    private FieldStore() {}

    /** 一个字段 */
    public static final class Field {
        public String id;
        public String name;
        public boolean builtin;

        public Field(String id, String name, boolean builtin) {
            this.id = id;
            this.name = name;
            this.builtin = builtin;
        }
    }

    private static SharedPreferences sp(Context c) {
        return c.getApplicationContext()
                .getSharedPreferences(FILE, Context.MODE_PRIVATE);
    }

    /** 首次使用时写入内置字段 */
    private static void ensureDefaults(Context c) {
        SharedPreferences p = sp(c);
        if (p.contains(KEY_ORDER)) return;
        SharedPreferences.Editor e = p.edit();
        e.putString(KEY_ORDER, ID_LOGIN + "," + ID_CARD + "," + ID_IDENTITY);
        e.putString(KEY_NAME_PREFIX + ID_LOGIN, "登录");
        e.putString(KEY_NAME_PREFIX + ID_CARD, "银行卡");
        e.putString(KEY_NAME_PREFIX + ID_IDENTITY, "身份");
        e.putBoolean(KEY_BUILTIN_PREFIX + ID_LOGIN, true);
        e.putBoolean(KEY_BUILTIN_PREFIX + ID_CARD, true);
        e.putBoolean(KEY_BUILTIN_PREFIX + ID_IDENTITY, true);
        e.apply();
    }

    /**
     * 把「笔记」从字段列表里摘掉。
     *
     * ensureDefaults 只在第一次运行时装字段，装过的人早就有 KEY_ORDER 了，
     * 光改默认值对老用户无效。所以这里做一次迁移。
     *
     * 注意只摘字段、不动记录：库里的笔记记录 type 还是 2，
     * 打开照样能看能改，只是新建时不再提供这个分类。
     * 真要删数据得用户自己决定，不能替人家下手。
     */
    private static void dropNoteField(Context c) {
        SharedPreferences p = sp(c);
        String order = p.getString(KEY_ORDER, "");
        if (order == null || !order.contains(ID_NOTE)) return;

        StringBuilder sb = new StringBuilder();
        for (String id : order.split(",")) {
            String t = id.trim();
            if (t.isEmpty() || t.equals(ID_NOTE)) continue;
            if (sb.length() > 0) sb.append(',');
            sb.append(t);
        }
        p.edit().putString(KEY_ORDER, sb.toString()).apply();
    }

    private static List<Field> cache;
    private static void invalidate() { cache = null; }

    /** type -> 显示名 一次取齐（P5：列表每行不再查 SP） */
    public static java.util.Map<Integer, String> typeNameMap(Context c) {
        java.util.Map<Integer, String> m = new java.util.HashMap<>();
        for (Field f : all(c)) m.put(typeOfId(c, f.id), f.name);
        m.put(Entry.TYPE_NOTE, "笔记");
        return m;
    }

    /** 所有字段，按用户排的顺序（进程内缓存，增删改时失效） */
    public static List<Field> all(Context c) {
        if (cache != null) return new ArrayList<>(cache);
        List<Field> out = allUncached(c);
        cache = new ArrayList<>(out);
        return out;
    }

    private static List<Field> allUncached(Context c) {
        ensureDefaults(c);
        dropNoteField(c);
        SharedPreferences p = sp(c);
        List<Field> out = new ArrayList<>();
        String order = p.getString(KEY_ORDER, "");
        if (order == null || order.isEmpty()) return out;
        for (String id : order.split(",")) {
            String t = id.trim();
            if (t.isEmpty()) continue;
            String name = p.getString(KEY_NAME_PREFIX + t, "");
            if (name == null || name.isEmpty()) continue;
            out.add(new Field(t, name, p.getBoolean(KEY_BUILTIN_PREFIX + t, false)));
        }
        return out;
    }

    /** 按 id 取名字，找不到返回空 */
    public static String nameOf(Context c, String id) {
        if (id == null || id.isEmpty()) return "";
        ensureDefaults(c);
        return sp(c).getString(KEY_NAME_PREFIX + id, "");
    }

    /** 界面显示用：id 对应的名字，取不到就给个兜底 */
    public static String displayName(Context c, String id) {
        String n = nameOf(c, id);
        return n.isEmpty() ? "未分类" : n;
    }

    /** 新增一个字段，返回它的 id */
    public static String add(Context c, String name) {
        ensureDefaults(c);
        String clean = name == null ? "" : name.trim();
        if (clean.isEmpty()) return null;
        // 重名就不加了，返回已有的那个
        for (Field f : all(c)) {
            if (f.name.equalsIgnoreCase(clean)) return f.id;
        }
        // 星N17：UUID 防毫秒撞 id；名字/顺序/编号同一次
        // editor commit 落盘，不留半截定义
        String id = "f_" + java.util.UUID.randomUUID().toString();
        SharedPreferences p = sp(c);
        String order = p.getString(KEY_ORDER, "");
        int next = p.getInt(KEY_NEXT_NUM, 1000);
        boolean ok = p.edit()
                .putString(KEY_NAME_PREFIX + id, clean)
                .putBoolean(KEY_BUILTIN_PREFIX + id, false)
                .putString(KEY_ORDER, order.isEmpty() ? id : order + "," + id)
                .putInt(KEY_NEXT_NUM, next + 1)
                .putInt(KEY_NUM_PREFIX + id, next)
                .commit();
        invalidate();
        return ok ? id : null;
    }

    /**
     * 改名。
     *
     * 记录里存的是 id，所以这里只要改名字，所有记录自动跟着变 —— 
     * 不需要遍历记录。（这正是用 id 而不是存名字的原因）
     */
    public static void rename(Context c, String id, String newName) {
        String clean = newName == null ? "" : newName.trim();
        if (clean.isEmpty() || id == null || id.isEmpty()) return;
        sp(c).edit().putString(KEY_NAME_PREFIX + id, clean).apply();
        invalidate();
    }

    /** 删除一个字段（内置的不许删） */
    public static boolean remove(Context c, String id) {
        if (id == null || id.isEmpty()) return false;
        SharedPreferences p = sp(c);
        if (p.getBoolean(KEY_BUILTIN_PREFIX + id, false)) return false;

        String order = p.getString(KEY_ORDER, "");
        StringBuilder sb = new StringBuilder();
        for (String t : order.split(",")) {
            String s = t.trim();
            if (s.isEmpty() || s.equals(id)) continue;
            if (sb.length() > 0) sb.append(",");
            sb.append(s);
        }
        p.edit()
                .putString(KEY_ORDER, sb.toString())
                .remove(KEY_NAME_PREFIX + id)
                .remove(KEY_BUILTIN_PREFIX + id)
                .apply();
        invalidate();
        return true;
    }

    // ---------------- 和 Entry 的映射 ----------------
    //
    // 老库里每条记录存的是数字 type（0 登录 / 1 银行卡 / 2 笔记 / 3 身份）。
    // 为了不动库文件格式，这里在数字和字段 id 之间做双向映射。
    //
    // 自定义字段**不能按序号映射**（1000 + 第几个）：
    // 删掉中间一个字段，后面所有字段的序号会前移，
    // 已有记录就会串到别的字段里去。所以每个自定义字段
    // 在创建时就把自己的编号**固定**下来存进偏好里。

    private static final String KEY_NUM_PREFIX = "num_";   // num_<id> = 固定编号
    private static final String KEY_NEXT_NUM = "nextNum";  // 下一个可用编号

    /** 数字 type -> 字段 id */
    public static String idOfType(Context c, int type) {
        switch (type) {
            case Entry.TYPE_LOGIN: return ID_LOGIN;
            case Entry.TYPE_CARD: return ID_CARD;
            case Entry.TYPE_NOTE: return ID_NOTE;
            case Entry.TYPE_IDENTITY: return ID_IDENTITY;
            default: break;
        }
        // 自定义字段：按固定编号反查
        for (Field f : all(c)) {
            if (f.builtin) continue;
            if (numberOf(c, f.id) == type) return f.id;
        }
        return ID_LOGIN;
    }

    /** 字段 id -> 数字 type（写进库的那个） */
    public static int typeOfId(Context c, String id) {
        if (id == null) return Entry.TYPE_LOGIN;
        switch (id) {
            case ID_LOGIN: return Entry.TYPE_LOGIN;
            case ID_CARD: return Entry.TYPE_CARD;
            case ID_NOTE: return Entry.TYPE_NOTE;
            case ID_IDENTITY: return Entry.TYPE_IDENTITY;
            default: break;
        }
        int n = numberOf(c, id);
        return n > 0 ? n : Entry.TYPE_LOGIN;
    }

    /** 取某个自定义字段的固定编号，没有返回 -1 */
    private static int numberOf(Context c, String id) {
        if (id == null || id.isEmpty()) return -1;
        return sp(c).getInt(KEY_NUM_PREFIX + id, -1);
    }

    /** 给新字段分配一个不会重复的编号（1000 起） */
    private static int allocNumber(Context c, String id) {
        SharedPreferences p = sp(c);
        int next = p.getInt(KEY_NEXT_NUM, 1000);
        p.edit()
                .putInt(KEY_NEXT_NUM, next + 1)
                .putInt(KEY_NUM_PREFIX + id, next)
                .apply();
        return next;
    }

    // ---------------- v3：与库内分类定义同步 ----------------

    /** SP 全部定义导出为 Category 列表（含固定编号；内置编号固定） */
    public static java.util.List<Category> exportCategories(Context c) {
        java.util.List<Category> out = new ArrayList<>();
        for (Field f : all(c)) {
            int num = typeOfId(c, f.id);
            out.add(new Category(f.id, f.name, f.builtin, num));
        }
        return out;
    }

    /**
     * 保存/导出/导入前统一入口（B-1）：分类门控开着（打开
     * v1/v2 老库、定义只在 SP，且未覆盖替换/未首次落盘）时
     * 把 SP 定义灌入进库，之后刷回 SP 使缓存与库一致；门控
     * 关时以库内定义为准，只把库内定义刷回 SP 缓存（SP 旧名
     * 不盖新名、SP 残留不复活已删分类）。判定只看分类门控
     * 标志，不看磁盘迁移标志（B-3R）。库已锁定跳过。
     */
    public static void reconcileCategories(Context c, Vault vault) {
        if (c == null || vault == null || !vault.isUnlocked()) return;
        if (vault.isCategoryImportPending()) {
            vault.syncCategoriesFromStore(exportCategories(c));
        }
        syncFromVault(c, vault);
    }

    /**
     * 旧名保留：内部走 reconcileCategories 同款门控，
     * 不再无条件灌入（B-1）。新代码请用 reconcileCategories。
     */
    public static void syncIntoVault(Context c, Vault vault) {
        reconcileCategories(c, vault);
    }

    /**
     * 把库内定义写回 SP 供 UI 显示（解锁/导入后调用）。
     * 跳过 builtin_note，尊重既有「摘掉笔记字段」迁移；
     * nextNum 抬到不与库内编号冲突，避免新分类撞号串类。
     */
    public static void syncFromVault(Context c, Vault vault) {
        if (c == null || vault == null || !vault.isUnlocked()) return;
        ensureDefaults(c);
        // 缓存已与库内一致就不写 SP：ensure/reconcile 在列表刷新
        // 路径上会被频繁调用，无变化写盘纯属浪费
        if (cacheMatchesVault(c, vault)) return;
        SharedPreferences p = sp(c);
        SharedPreferences.Editor e = p.edit();
        StringBuilder order = new StringBuilder();
        int maxNum = p.getInt(KEY_NEXT_NUM, 1000) - 1;
        for (Category cat : vault.categories()) {
            if (ID_NOTE.equals(cat.id)) continue;
            if (order.length() > 0) order.append(',');
            order.append(cat.id);
            e.putString(KEY_NAME_PREFIX + cat.id, cat.name);
            e.putBoolean(KEY_BUILTIN_PREFIX + cat.id, cat.builtin);
            if (!cat.builtin) {
                e.putInt(KEY_NUM_PREFIX + cat.id, cat.number);
                if (cat.number > maxNum) maxNum = cat.number;
            }
        }
        if (order.length() > 0) e.putString(KEY_ORDER, order.toString());
        e.putInt(KEY_NEXT_NUM, Math.max(1000, maxNum + 1));
        e.apply();
        invalidate();
    }

    /**
     * 锁库清 SP 明文分类名缓存（星N17）：仅当分类定义已在
     * 加密库内（门控关）才清，解锁时 reconcile 从库内刷回；
     * 老库迁移未落盘（门控开）SP 是唯一定义源，绝不清。
     * nextNum 保留防编号复用串类。进程被杀时若没走锁库，
     * 缓存仍在——残留已在台账注明。
     */
    public static void clearCacheOnLock(Context c, Vault vault) {
        if (c == null || vault == null) return;
        if (vault.isCategoryImportPending()) return;
        SharedPreferences p = sp(c);
        SharedPreferences.Editor e = p.edit();
        String order = p.getString(KEY_ORDER, "");
        if (order != null) {
            for (String id : order.split(",")) {
                String t = id.trim();
                if (t.isEmpty()) continue;
                e.remove(KEY_NAME_PREFIX + t);
                e.remove(KEY_BUILTIN_PREFIX + t);
                e.remove(KEY_NUM_PREFIX + t);
            }
        }
        e.remove(KEY_ORDER);
        e.commit();
        invalidate();
    }

    /** SP 缓存是否已与库内定义一致（顺序/名字/内置/编号/nextNum） */
    private static boolean cacheMatchesVault(Context c, Vault vault) {
        SharedPreferences p = sp(c);
        java.util.List<Category> cats = new ArrayList<>();
        for (Category cat : vault.categories()) {
            if (!ID_NOTE.equals(cat.id)) cats.add(cat);
        }
        if (cats.isEmpty()) return false;
        String[] order = p.getString(KEY_ORDER, "").split(",");
        if (order.length != cats.size()) return false;
        int maxNum = 999;
        for (int i = 0; i < cats.size(); i++) {
            Category cat = cats.get(i);
            if (!cat.id.equals(order[i].trim())) return false;
            if (!cat.name.equals(p.getString(KEY_NAME_PREFIX + cat.id, ""))) {
                return false;
            }
            if (cat.builtin != p.getBoolean(KEY_BUILTIN_PREFIX + cat.id, false)) {
                return false;
            }
            if (!cat.builtin) {
                if (p.getInt(KEY_NUM_PREFIX + cat.id, -1) != cat.number) {
                    return false;
                }
                if (cat.number > maxNum) maxNum = cat.number;
            }
        }
        return p.getInt(KEY_NEXT_NUM, 1000) >= Math.max(1000, maxNum + 1);
    }
}
