package com.kemi.vault.data;

/**
 * 一个分类（字段）定义，格式 v3 起随加密库一起存。
 *
 * 以前定义只存 SharedPreferences（FieldStore），备份/二维码不带，
 * 换机就丢分类甚至串类（F6）。v3 把定义放进库内：
 *   id      稳定身份，条目 Entry.categoryId 指它，跨设备不变
 *   name    显示名，可改名
 *   builtin 内置分类（登录/银行卡/笔记/身份）不可删
 *   number  本机数字编号，条目 Entry.type 存它（老代码/UI 的关联键）；
 *           内置固定 0/1/2/3，自定义 >=1000。number 是本机分配的，
 *           跨设备导入撞号时由 Vault 换新号并重映射条目，id 才是身份。
 */
public final class Category {

    public static final String ID_LOGIN = "builtin_login";
    public static final String ID_CARD = "builtin_card";
    public static final String ID_NOTE = "builtin_note";
    public static final String ID_IDENTITY = "builtin_identity";

    public String id = "";
    public String name = "";
    public boolean builtin;
    public int number;
    /** v3 记录尾部未知字节（未来版本追加字段），原样往返保留，不进 UI */
    public byte[] unknownTail = new byte[0];

    public Category() {
    }

    public Category(String id, String name, boolean builtin, int number) {
        this.id = id == null ? "" : id;
        this.name = name == null ? "" : name;
        this.builtin = builtin;
        this.number = number;
    }

    public Category copy() {
        Category c = new Category(id, name, builtin, number);
        c.unknownTail = unknownTail == null ? new byte[0] : unknownTail.clone();
        return c;
    }

    public boolean isBuiltinId() {
        return ID_LOGIN.equals(id) || ID_CARD.equals(id)
                || ID_NOTE.equals(id) || ID_IDENTITY.equals(id);
    }

    /** 内置 id 对应的固定 number，非内置返回 -1 */
    public static int builtinNumber(String id) {
        if (ID_LOGIN.equals(id)) return Entry.TYPE_LOGIN;
        if (ID_CARD.equals(id)) return Entry.TYPE_CARD;
        if (ID_NOTE.equals(id)) return Entry.TYPE_NOTE;
        if (ID_IDENTITY.equals(id)) return Entry.TYPE_IDENTITY;
        return -1;
    }

    /** 内置 number 对应的固定 id，非内置返回 "" */
    public static String builtinId(int number) {
        switch (number) {
            case Entry.TYPE_LOGIN: return ID_LOGIN;
            case Entry.TYPE_CARD: return ID_CARD;
            case Entry.TYPE_NOTE: return ID_NOTE;
            case Entry.TYPE_IDENTITY: return ID_IDENTITY;
            default: return "";
        }
    }

    /** 内置默认名（本机可改名，改名只影响显示） */
    public static String builtinDefaultName(String id) {
        if (ID_LOGIN.equals(id)) return "登录";
        if (ID_CARD.equals(id)) return "银行卡";
        if (ID_NOTE.equals(id)) return "笔记";
        if (ID_IDENTITY.equals(id)) return "身份";
        return "";
    }

    /** 四个内置分类的默认定义 */
    public static java.util.List<Category> builtins() {
        java.util.List<Category> out = new java.util.ArrayList<>();
        out.add(new Category(ID_LOGIN, "登录", true, Entry.TYPE_LOGIN));
        out.add(new Category(ID_CARD, "银行卡", true, Entry.TYPE_CARD));
        out.add(new Category(ID_NOTE, "笔记", true, Entry.TYPE_NOTE));
        out.add(new Category(ID_IDENTITY, "身份", true, Entry.TYPE_IDENTITY));
        return out;
    }

    /**
     * 定义是否相同（合并判定用）：name + builtin 相同即同定义。
     * number 是本机编号，不算定义的一部分——同 id 同名但 number 不同
     * 是同一个分类在两台设备上的编号差异，合并时重映射即可，不另存。
     */
    public boolean sameDefinition(Category other) {
        if (other == null) return false;
        return builtin == other.builtin
                && nz(name).trim().equals(nz(other.name).trim());
    }

    private static String nz(String s) {
        return s == null ? "" : s;
    }
}
