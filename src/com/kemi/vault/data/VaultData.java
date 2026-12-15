package com.kemi.vault.data;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * 整库明文（解密后）的序列化，格式 v3。
 *
 * 布局：
 *   int fmt = 3
 *   int entryCount;      每条 int recordLen + recordBytes（Entry.write）
 *   int categoryCount;   每条 int recordLen + recordBytes（id/name/builtin/number）
 *   int tombstoneCount;  每条 int recordLen + recordBytes（id/deletedAt）
 *   [剩余字节 = 库级未知尾部 unknownTail，原样保留往返]
 *
 * 每条记录带长度前缀：未来版本在记录尾部追加字段时，本版把
 * 不认识的尾部存进 unknownTail 并在保存时原样写回，不静默丢。
 * 若未来改动记录中部布局或升 fmt 到 4，本版明确报错拒绝，
 * 不猜布局（降级口径见 V3-DESIGN.md / README）。
 *
 * 读端兼容 fmt=1（writeUTF 老库）与 fmt=2：条目全量读入，
 * 新字段取默认值，分类/墓碑为空，迁移在保存时落盘为 v3。
 */
public final class VaultData {

    /** 当前内层格式版本 */
    public static final int FORMAT_VERSION = 3;

    private static final int MAX_ENTRIES = 100_000;
    private static final int MAX_CATEGORIES = 10_000;
    private static final int MAX_TOMBSTONES = 100_000;
    private static final int MAX_RECORD_BYTES = 64 * 1024 * 1024;
    private static final int MAX_STR_BYTES = 16 * 1024 * 1024;

    /**
     * 是不是「版本太新、请升级」类错误（1.8.8 C线 BUG-3）：
     * 内层 fmt 不支持（本类）与外层库文件版本不支持
     * （VaultFile）都带「版本不支持」。UI 层据此把原文案
     * 上屏并跳过 .bak 回退，不再吞成「文件损坏」。
     */
    public static boolean isUnsupportedVersion(Throwable e) {
        return e != null && e.getMessage() != null
                && e.getMessage().contains("版本不支持");
    }

    /** 读到的源格式版本（1/2/3）；新建数据为 3 */
    public int formatVersion = FORMAT_VERSION;
    public final List<Entry> entries = new ArrayList<>();
    public final List<Category> categories = new ArrayList<>();
    public final List<Tombstone> tombstones = new ArrayList<>();
    /** 库级未知尾部字节，原样往返保留 */
    public byte[] unknownTail = new byte[0];

    public VaultData() {
    }

    // ---------------- 写（恒 v3） ----------------

    public static byte[] serialize(VaultData d) throws Exception {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        DataOutputStream out = new DataOutputStream(bos);
        out.writeInt(FORMAT_VERSION);

        out.writeInt(d.entries.size());
        for (Entry e : d.entries) {
            ByteArrayOutputStream rb = new ByteArrayOutputStream();
            DataOutputStream rout = new DataOutputStream(rb);
            e.write(rout);
            rout.flush();
            byte[] rec = rb.toByteArray();
            out.writeInt(rec.length);
            out.write(rec);
        }

        out.writeInt(d.categories.size());
        for (Category c : d.categories) {
            ByteArrayOutputStream rb = new ByteArrayOutputStream();
            DataOutputStream rout = new DataOutputStream(rb);
            writeStr(rout, c.id);
            writeStr(rout, c.name);
            rout.writeBoolean(c.builtin);
            rout.writeInt(c.number);
            if (c.unknownTail != null && c.unknownTail.length > 0) rout.write(c.unknownTail);
            rout.flush();
            byte[] rec = rb.toByteArray();
            out.writeInt(rec.length);
            out.write(rec);
        }

        out.writeInt(d.tombstones.size());
        for (Tombstone t : d.tombstones) {
            ByteArrayOutputStream rb = new ByteArrayOutputStream();
            DataOutputStream rout = new DataOutputStream(rb);
            writeStr(rout, t.id);
            rout.writeLong(t.deletedAt);
            if (t.unknownTail != null && t.unknownTail.length > 0) rout.write(t.unknownTail);
            rout.flush();
            byte[] rec = rb.toByteArray();
            out.writeInt(rec.length);
            out.write(rec);
        }

        if (d.unknownTail != null && d.unknownTail.length > 0) out.write(d.unknownTail);
        out.flush();
        return bos.toByteArray();
    }

    // ---------------- 读（v1/v2/v3） ----------------

    public static VaultData deserialize(byte[] data) throws Exception {
        if (data == null || data.length < 8) {
            throw new IllegalArgumentException("条目数据太短，文件可能损坏");
        }
        DataInputStream in = new DataInputStream(new ByteArrayInputStream(data));
        int fmt = in.readInt();
        if (fmt != 1 && fmt != 2 && fmt != FORMAT_VERSION) {
            // 降级口径：旧版打开新版库在此明确报错，不忽略、不静默丢字段
            throw new IllegalArgumentException("条目数据版本不支持：" + fmt
                    + "（可能是新版本创建的库，请升级可密后再打开）");
        }
        VaultData d = new VaultData();
        d.formatVersion = fmt;

        int count = in.readInt();
        if (count < 0 || count > MAX_ENTRIES) throw new IllegalArgumentException("条目数量异常");
        for (int i = 0; i < count; i++) {
            if (fmt == FORMAT_VERSION) {
                byte[] rec = readRecord(in);
                d.entries.add(Entry.read(
                        new DataInputStream(new ByteArrayInputStream(rec)), fmt));
            } else {
                // v1/v2 无长度前缀，定序直读；新字段取默认值
                d.entries.add(Entry.read(in, fmt));
            }
        }
        if (fmt < FORMAT_VERSION) {
            // 老格式没有分类/墓碑段；尾部若有残余字节视为坏数据，不猜
            if (in.available() > 0) {
                throw new IllegalArgumentException("条目数据尾部异常，文件可能损坏");
            }
            dedupeInPlace(d);
            return d;
        }

        int catCount = in.readInt();
        if (catCount < 0 || catCount > MAX_CATEGORIES) {
            throw new IllegalArgumentException("分类数量异常");
        }
        for (int i = 0; i < catCount; i++) {
            byte[] rec = readRecord(in);
            DataInputStream rin = new DataInputStream(new ByteArrayInputStream(rec));
            Category c = new Category();
            c.id = readStr(rin);
            c.name = readStr(rin);
            c.builtin = rin.readBoolean();
            c.number = rin.readInt();
            c.unknownTail = readTail(rin);
            if (!c.id.isEmpty()) d.categories.add(c);
        }

        int tombCount = in.readInt();
        if (tombCount < 0 || tombCount > MAX_TOMBSTONES) {
            throw new IllegalArgumentException("墓碑数量异常");
        }
        for (int i = 0; i < tombCount; i++) {
            byte[] rec = readRecord(in);
            DataInputStream rin = new DataInputStream(new ByteArrayInputStream(rec));
            Tombstone t = new Tombstone();
            t.id = readStr(rin);
            t.deletedAt = rin.readLong();
            t.unknownTail = readTail(rin);
            if (!t.id.isEmpty() && t.deletedAt > 0) d.tombstones.add(t);
        }

        d.unknownTail = readTail(in);
        dedupeInPlace(d);
        return d;
    }

    /**
     * 读端去重（建议 8）：文件经 GCM 认证，重复 id 只可能来自
     * 持密码者手工构造或旧 bug；保留较新一条，免得 findById
     * 只认第一条、另一条成影子条目。分类同 id 取先到者，
     * 墓碑同 id 取较新 deletedAt。
     */
    static void dedupeInPlace(VaultData d) {
        // 星N22：空 id 条目补新 UUID——空 id 无法被 findById/
        // 墓碑/合并认领，会成影子条目；补号后下次保存落盘。
        for (Entry e : d.entries) {
            if (e != null && (e.id == null || e.id.isEmpty())) {
                e.id = java.util.UUID.randomUUID().toString();
            }
        }
        List<Entry> es = dedupeEntries(d.entries);
        d.entries.clear();
        d.entries.addAll(es);
        List<Tombstone> ts = dedupeTombstones(d.tombstones);
        d.tombstones.clear();
        d.tombstones.addAll(ts);
        java.util.Set<String> seenCat = new java.util.HashSet<>();
        d.categories.removeIf(c -> c == null || c.id == null
                || c.id.isEmpty() || !seenCat.add(c.id));
    }

    /** 条目按 id 去重：同 id 保留 updatedAt 较新者（等时取后到者），位置取首次出现 */
    public static List<Entry> dedupeEntries(List<Entry> in) {
        java.util.LinkedHashMap<String, Entry> byId =
                new java.util.LinkedHashMap<>();
        List<Entry> noId = new ArrayList<>();
        if (in != null) {
            for (Entry e : in) {
                if (e == null) continue;
                if (e.id == null || e.id.isEmpty()) { noId.add(e); continue; }
                Entry prev = byId.get(e.id);
                if (prev == null || e.updatedAt >= prev.updatedAt) {
                    byId.put(e.id, e);
                }
            }
        }
        List<Entry> out = new ArrayList<>(byId.values());
        out.addAll(noId);
        return out;
    }

    /** 墓碑按 id 去重：同 id 保留 deletedAt 较新者 */
    public static List<Tombstone> dedupeTombstones(List<Tombstone> in) {
        java.util.LinkedHashMap<String, Tombstone> byId =
                new java.util.LinkedHashMap<>();
        if (in != null) {
            for (Tombstone t : in) {
                if (t == null || t.id == null || t.id.isEmpty()
                        || t.deletedAt <= 0) continue;
                Tombstone prev = byId.get(t.id);
                if (prev == null || t.deletedAt >= prev.deletedAt) {
                    byId.put(t.id, t);
                }
            }
        }
        return new ArrayList<>(byId.values());
    }

    private static byte[] readRecord(DataInputStream in) throws Exception {
        int len = in.readInt();
        if (len < 0 || len > MAX_RECORD_BYTES || len > in.available()) {
            throw new IllegalArgumentException("记录长度异常，文件可能损坏");
        }
        byte[] rec = new byte[len];
        in.readFully(rec);
        return rec;
    }

    private static byte[] readTail(DataInputStream in) throws Exception {
        int n = in.available();
        if (n <= 0) return new byte[0];
        byte[] tail = new byte[n];
        in.readFully(tail);
        return tail;
    }

    private static void writeStr(DataOutputStream out, String s) throws Exception {
        byte[] b = (s == null ? "" : s).getBytes(StandardCharsets.UTF_8);
        out.writeInt(b.length);
        out.write(b);
    }

    private static String readStr(DataInputStream in) throws Exception {
        int len = in.readInt();
        if (len < 0 || len > MAX_STR_BYTES) throw new IllegalArgumentException("字符串长度异常");
        byte[] b = new byte[len];
        in.readFully(b);
        return new String(b, StandardCharsets.UTF_8);
    }
}
