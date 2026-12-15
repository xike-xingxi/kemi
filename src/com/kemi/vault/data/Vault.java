package com.kemi.vault.data;

import com.kemi.vault.crypto.Crypto;
import com.kemi.vault.crypto.VaultFile;

import javax.crypto.SecretKey;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;

/**
 * 内存中的保险库。
 *
 * 生命周期：创建/打开 -> 拿在手里用 -> 锁定（清空）。
 * 锁定会丢掉密钥引用、清掉条目列表，并尽力擦掉可擦的字节副本。
 * 说句实话：String 和 SecretKey 对象内部的字节受 JVM 实现限制，
 * 没法保证彻底擦除——锁定是「不再持有、任其回收」，不是物理清零。
 *
 * 格式 v3（见 V3-DESIGN.md）：条目带 pinned/deletedAt/categoryId/
 * packageNames，分类定义与删除墓碑随库存。entries() 只回未删条目，
 * 回收站走 trashEntries()，全部走 allEntries()。
 */
public final class Vault {

    // B-3：全部条目增删改/merge/replaceAll/lock/拍快照共用 Vault 自身
    // 一把锁（synchronized 方法），保存序列化走深拷贝快照，见 SaveSnapshot。

    /** 回收站保留天数：超期软删条目在加载/保存时清理并留墓碑 */
    public static final long TRASH_RETENTION_MS = 30L * 24 * 3600 * 1000;
    /** 墓碑保留天数：超期后清理，极旧备份再导入可能复活（README 已注明） */
    public static final long TOMBSTONE_RETENTION_MS = 365L * 24 * 3600 * 1000;

    /** 库里的全部条目（含回收站），保持插入顺序 */
    private final List<Entry> entries = new ArrayList<>();
    /** 分类定义（v3 随库） */
    private final List<Category> categories = new ArrayList<>();
    /** 删除墓碑（v3 随库） */
    private final List<Tombstone> tombstones = new ArrayList<>();
    /** 库级未知尾部字节，原样往返保留 */
    private byte[] unknownTail = new byte[0];
    /**
     * 当前内存数据的源格式版本（1/2/3），新建/覆盖替换后为 3。
     * 只作诊断与 dataSnapshot 的源格式标记（B-2 区分旧备份），
     * 不再兼任任何门控判定——B-3R 教训：一个标志两语义，
     * 覆盖导入置 3 后把磁盘迁移判定一起关掉，.bak 不刷新。
     * 两个判定拆开见下面两个标志。
     */
    private int loadedFormatVersion = VaultData.FORMAT_VERSION;
    /**
     * 分类灌入门控（B-1/B-2）：true 时 SP 分类定义可灌入进库。
     * 只在打开 v1/v2 老库时开（老库定义只在 SP）；打开 v3、新建、
     * 覆盖替换（replaceWithData，替换后库内定义即事实源）、
     * 首次 v3 主库落盘成功时关。合并导入不关（本地定义仍在）。
     */
    private boolean categoryImportPending;
    /**
     * 磁盘迁移待刷新（B-3/B-3R）：磁盘主库/.bak 可能仍是旧格式，
     * 首次 v3 落盘后须把 .bak 刷新为 v3，免得降级旧版回退
     * 打开 v2 .bak 静默回滚。只在打开 v1/v2 老库时开；只在
     * 主库 v3 落盘且 .bak 刷新都成功后关——覆盖替换只是内存态、
     * 磁盘主库仍是旧格式，replace 绝不许动它；.bak 刷新失败
     * 也不关，下次保存重试刷新（只在标志未清时重试，日常
     * .bak=上一版语义不变）。
     */
    private boolean diskMigrationPending;

    /**
     * 成功落盘代次：每次主库文件真正写成功就 +1
     * （markPersistedAsV3/markMainPersistedAsV3 是唯一入口）。
     * 导入回滚靠它判断「导入之后有没有别的保存已经把导入态
     * 写进磁盘」——写过就绝不许再回滚内存，否则内存与磁盘
     * 反向不一致。
     */
    private long persistGeneration;

    /** 当前解锁用的密钥。锁定时置空。 */
    private SecretKey key;
    /** 本库的盐 */
    private byte[] salt;
    /** 派生密钥用的迭代次数 */
    private int iterations;
    /** 是否已解锁 */
    private boolean unlocked;

    public Vault() {
    }

    /** 新建一个库：生成随机盐，用主密码派生密钥 */
    public static Vault create(char[] masterPassword) throws Exception {
        Vault v = new Vault();
        v.salt = Crypto.randomBytes(Crypto.SALT_LEN);
        v.iterations = Crypto.DEFAULT_ITERATIONS;
        v.key = Crypto.deriveKey(masterPassword, v.salt, v.iterations);
        v.unlocked = true;
        v.entries.clear();
        v.categories.addAll(Category.builtins());
        return v;
    }

    /**
     * 打开已有库：先校验主密码能不能解开。
     *
     * 这里用"解密整库"来验证密码对不对——解不开就是密码错。
     * GCM 的认证标签保证了这个判断是可靠的，不会把错密码当成对密码放进去。
     * 内层格式 v1/v2/v3 都能读；迁移只在保存时落盘为 v3，打开不改文件。
     * 加载时顺手清理超期回收站/墓碑（内存态，下次保存落盘）。
     */
    public static Vault open(byte[] fileBytes, char[] masterPassword) throws Exception {
        VaultFile.Header h = VaultFile.unpack(fileBytes);

        SecretKey k = Crypto.deriveKey(masterPassword, h.salt, h.iterations);
        byte[] plain;
        try {
            plain = Crypto.decrypt(k, h.body);
        } catch (Exception e) {
            Crypto.wipe(k.getEncoded());
            throw new WrongPasswordException();
        }

        VaultData data;
        try {
            data = VaultData.deserialize(plain);
        } finally {
            Crypto.wipe(plain);
        }
        Vault v = new Vault();
        v.salt = h.salt;
        v.iterations = h.iterations;
        v.key = k;
        v.unlocked = true;
        v.loadedFormatVersion = data.formatVersion;
        // 老库：SP 定义待灌入（门控开）且磁盘待迁移刷新（B-3R 双标志同开，
        // 之后各自独立关闭）；v3 库两标志皆关，库内定义即事实源
        v.categoryImportPending = data.formatVersion < VaultData.FORMAT_VERSION;
        v.diskMigrationPending = data.formatVersion < VaultData.FORMAT_VERSION;
        v.entries.addAll(data.entries);
        v.categories.addAll(data.categories);
        v.tombstones.addAll(data.tombstones);
        v.unknownTail = data.unknownTail == null ? new byte[0] : data.unknownTail.clone();
        v.ensureBuiltinCategories();
        for (Entry e : v.entries) v.normalizeCategory(e);
        v.purgeExpired(System.currentTimeMillis());
        return v;
    }

    /**
     * 当前内存数据的源格式版本（诊断/B-2 旧备份判定用）。
     * 注意：覆盖替换后为 3 只说明内存数据已是 v3 形态，
     * 不代表磁盘主库/.bak 已迁移——那看 isDiskMigrationPending。
     */
    public synchronized int loadedFormatVersion() {
        return loadedFormatVersion;
    }

    /** 分类灌入门控是否开着（B-1/B-2：SP 定义可否灌入进库） */
    public synchronized boolean isCategoryImportPending() {
        return categoryImportPending;
    }

    /** 磁盘迁移是否待刷新（B-3/B-3R：首次 v3 落盘须刷新 .bak） */
    public synchronized boolean isDiskMigrationPending() {
        return diskMigrationPending;
    }

    /**
     * 主库已落盘为 v3、且 .bak 已刷新为 v3（或本无迁移待办）后
     * 调用（VaultStore.writeVaultFile 收口）：双标志全关。
     */
    public synchronized void markPersistedAsV3() {
        loadedFormatVersion = VaultData.FORMAT_VERSION;
        categoryImportPending = false;
        diskMigrationPending = false;
        persistGeneration++;
    }

    /**
     * 主库已落盘为 v3、但 .bak 刷新失败（或日常 v3 保存）后调用：
     * 分类门控必须关（磁盘与内存同为 v3，SP 再无权盖库内定义，
     * 下次保存的 reconcile 不许灌），但磁盘迁移标志保留，
     * 下次保存重试刷新 .bak。日常保存调用此方法是无操作。
     */
    public synchronized void markMainPersistedAsV3() {
        loadedFormatVersion = VaultData.FORMAT_VERSION;
        categoryImportPending = false;
        persistGeneration++;
    }

    /** 密码错误的专用异常，UI 据此显示"密码不对"而不是"文件损坏" */
    public static final class WrongPasswordException extends Exception {
        public WrongPasswordException() {
            super("主密码不正确");
        }
    }

    /**
     * B-3：保存快照。条目/分类/墓碑深拷贝 + 密钥/盐/迭代在 Vault 锁内
     * 一次拍齐，之后 UI 删改、导入 merge、甚至锁库都动不了这份快照，
     * 序列化迭代的永远是快照自己的列表，不会 CME、不会写出半新半旧。
     */
    public static final class SaveSnapshot {
        private final VaultData dataCopy;
        private final SecretKey key;
        private final byte[] salt;
        private final int iterations;

        private SaveSnapshot(VaultData dataCopy, SecretKey key,
                             byte[] salt, int iterations) {
            this.dataCopy = dataCopy;
            this.key = key;
            this.salt = salt;
            this.iterations = iterations;
        }

        /** 快照加密成库文件字节（可在后台线程跑，不再碰 Vault 本体） */
        public byte[] toFileBytes() throws Exception {
            byte[] plain = VaultData.serialize(dataCopy);
            try {
                byte[] body = Crypto.encrypt(key, plain);
                return VaultFile.pack(iterations, salt, body);
            } finally {
                Crypto.wipe(plain);
            }
        }
    }

    /** 在锁内拍保存快照（先清理超期回收站/墓碑）；已锁定时抛 IllegalStateException */
    public synchronized SaveSnapshot snapshotForSave() {
        requireUnlocked();
        purgeExpired(System.currentTimeMillis());
        return new SaveSnapshot(dataSnapshotLocked(), key,
                salt == null ? null : salt.clone(), iterations);
    }

    /** 导出成可写盘的库文件字节（经快照，序列化不迭代活列表） */
    public byte[] toFileBytes() throws Exception {
        return snapshotForSave().toFileBytes();
    }

    /** 整库数据深拷贝（条目/分类/墓碑/未知尾部），供合并/覆盖导入与导出用 */
    public synchronized VaultData dataSnapshot() {
        requireUnlocked();
        return dataSnapshotLocked();
    }

    private VaultData dataSnapshotLocked() {
        VaultData d = new VaultData();
        // 保留源格式版本：覆盖导入靠它区分旧备份（无分类段）与 v3（B-2）；
        // 序列化恒写 v3，不受此字段影响。
        d.formatVersion = loadedFormatVersion;
        for (Entry e : entries) d.entries.add(e.copy());
        for (Category c : categories) d.categories.add(c.copy());
        for (Tombstone t : tombstones) d.tombstones.add(t.copy());
        d.unknownTail = unknownTail == null ? new byte[0] : unknownTail.clone();
        return d;
    }

    /**
     * 锁定：丢掉密钥和所有明文条目。
     * 注意 wipe(key.getEncoded()) 擦的是 getEncoded 返回的副本，
     * SecretKeySpec 内部那份擦不到——这是 Java 平台的通病，如实标注。
     */
    public synchronized void lock() {
        if (key != null) {
            try {
                Crypto.wipe(key.getEncoded());
            } catch (Exception ignored) {
            }
        }
        key = null;
        salt = null;
        for (Entry e : entries) e.clearSearchCache(); // 星N25
        entries.clear();
        categories.clear();
        tombstones.clear();
        unknownTail = new byte[0];
        unlocked = false;
    }

    /**
     * 修改主密码：换新盐、重新派生、整库重加密由下次保存完成。
     * 迭代次数取 max(现存, 当前默认)：老库若是低迭代建的，改密顺手升到
     * 当前下限；已经高于默认的不降级。迭代数本就写在库文件头里，
     * 升级不改变文件格式，旧版本照常能打开（它按文件头的值派生）。
     */
    public synchronized void changeMasterPassword(char[] newPassword) throws Exception {
        requireUnlocked();
        byte[] newSalt = Crypto.randomBytes(Crypto.SALT_LEN);
        int newIterations = Math.max(iterations, Crypto.DEFAULT_ITERATIONS);
        SecretKey newKey = Crypto.deriveKey(newPassword, newSalt, newIterations);
        Crypto.wipe(key.getEncoded());
        this.key = newKey;
        this.salt = newSalt;
        this.iterations = newIterations;
    }

    /**
     * 改密前的回滚快照：记下当前密钥和盐。
     *
     * 为什么需要：changeMasterPassword 是立刻换内存密钥的，
     * 调用方随后的落盘要是失败，磁盘上还是旧密码、内存里已经是新密码，
     * 两边不一致，用户下次保存就会把库静默写成新密码、还以为没改成。
     * 调用方落盘失败时用 restoreMasterKey 把内存退回去，两边重新一致。
     *
     * 注意快照只是持有旧密钥对象的引用：changeMasterPassword 里
     * wipe 的是 key.getEncoded() 的副本（见 lock() 的说明），
     * 旧密钥对象本身仍可用，所以退回去之后照常能加密整库。
     */
    public static final class MasterKeySnapshot {
        private final SecretKey key;
        private final byte[] salt;
        private final int iterations;

        private MasterKeySnapshot(SecretKey key, byte[] salt, int iterations) {
            this.key = key;
            this.salt = salt;
            this.iterations = iterations;
        }
    }

    /** 拍一张当前密钥/盐/迭代次数的快照（改密前调用） */
    public synchronized MasterKeySnapshot snapshotMasterKey() {
        requireUnlocked();
        return new MasterKeySnapshot(key, salt, iterations);
    }

    /**
     * 把密钥/盐/迭代次数退回快照时的状态（改密落盘失败时调用）。
     * 迭代次数必须一起退：改密会把低迭代升到当前默认，若只退密钥和盐，
     * 下次保存会把「旧密钥 + 新迭代数」写进文件头，旧密码就再也打不开。
     */
    public synchronized void restoreMasterKey(MasterKeySnapshot snapshot) {
        if (snapshot == null) return;
        // S3：改密后台跑时用户已手动锁定，就不要把已锁的库在内存里复活
        if (!unlocked) return;
        this.key = snapshot.key;
        this.salt = snapshot.salt;
        this.iterations = snapshot.iterations;
    }

    /**
     * 导入前的整库状态快照（星语 N5 回滚用）：条目/分类/墓碑/
     * 未知尾部深拷贝 + 格式版本与双标志 + 落盘代次。
     * 导入是先改内存再落盘，落盘失败时靠它把内存退回导入前，
     * 免得下次任意一次保存把「导入失败」静默持久化。
     */
    public static final class StateSnapshot {
        private final VaultData data;
        private final int loadedFormatVersion;
        private final boolean categoryImportPending;
        private final boolean diskMigrationPending;
        private final long persistGeneration;

        private StateSnapshot(VaultData data, int loadedFormatVersion,
                              boolean categoryImportPending,
                              boolean diskMigrationPending,
                              long persistGeneration) {
            this.data = data;
            this.loadedFormatVersion = loadedFormatVersion;
            this.categoryImportPending = categoryImportPending;
            this.diskMigrationPending = diskMigrationPending;
            this.persistGeneration = persistGeneration;
        }
    }

    /** 拍一张整库状态快照（导入改内存之前调用） */
    public synchronized StateSnapshot snapshotState() {
        requireUnlocked();
        return new StateSnapshot(dataSnapshotLocked(), loadedFormatVersion,
                categoryImportPending, diskMigrationPending,
                persistGeneration);
    }

    /**
     * 把内存退回 before 快照，但只在「导入之后库没再被动过」
     * 时才退。双守卫，任一不过就拒绝回滚返回 false，调用方
     * 改走「内容保留在内存、请再保存」的明示文案：
     *   1. 落盘代次没变——期间没有别的保存把导入态写进磁盘
     *      （写过再退内存，磁盘是导入后、内存是导入前，反向
     *      不一致，比不退更糟）；
     *   2. 当前数据序列化字节与导入后快照 afterImport 全等——
     *      期间没人编辑/删除/再导入（活对象直改也算，字节
     *      比对兜得住），退回去不会吞掉别人的改动。
     * 已锁定时同样拒绝：不把已锁的库在内存里复活（同 S3）。
     */
    public synchronized boolean restoreStateIfUnchanged(
            StateSnapshot before, StateSnapshot afterImport) {
        if (before == null || afterImport == null) return false;
        if (!unlocked || key == null) return false;
        if (persistGeneration != afterImport.persistGeneration) return false;
        byte[] nowBytes;
        byte[] afterBytes;
        try {
            nowBytes = VaultData.serialize(dataSnapshotLocked());
            afterBytes = VaultData.serialize(afterImport.data);
        } catch (Exception e) {
            return false;
        }
        boolean same = java.util.Arrays.equals(nowBytes, afterBytes);
        Crypto.wipe(nowBytes);
        Crypto.wipe(afterBytes);
        if (!same) return false;

        entries.clear();
        categories.clear();
        tombstones.clear();
        for (Entry e : before.data.entries) entries.add(e.copy());
        for (Category c : before.data.categories) categories.add(c.copy());
        for (Tombstone t : before.data.tombstones) tombstones.add(t.copy());
        unknownTail = before.data.unknownTail == null
                ? new byte[0] : before.data.unknownTail.clone();
        loadedFormatVersion = before.loadedFormatVersion;
        categoryImportPending = before.categoryImportPending;
        diskMigrationPending = before.diskMigrationPending;
        return true;
    }

    private void requireUnlocked() {
        if (!unlocked || key == null) {
            throw new IllegalStateException("保险库已锁定");
        }
    }

    public synchronized boolean isUnlocked() {
        return unlocked;
    }

    // ---------------- 条目查询（回收站默认不进主列表/搜索/Autofill） ----------------

    /**
     * 未删条目（只读快照副本）。主列表/搜索/Autofill/查重都用这个，
     * 回收站条目不混进来。B-3：不返回活列表，锁外迭代安全。
     */
    public synchronized List<Entry> entries() {
        requireUnlocked();
        List<Entry> out = new ArrayList<>();
        for (Entry e : entries) if (!e.isDeleted()) out.add(e);
        return Collections.unmodifiableList(out);
    }

    /** entries() 的同义名，语义更直白 */
    public synchronized List<Entry> activeEntries() {
        return entries();
    }

    /** 全部条目含回收站（只读快照副本） */
    public synchronized List<Entry> allEntries() {
        requireUnlocked();
        return Collections.unmodifiableList(new ArrayList<>(entries));
    }

    /** 回收站条目，按删除时刻倒序（最近删的在前） */
    public synchronized List<Entry> trashEntries() {
        requireUnlocked();
        List<Entry> out = new ArrayList<>();
        for (Entry e : entries) if (e.isDeleted()) out.add(e);
        Collections.sort(out, new Comparator<Entry>() {
            @Override public int compare(Entry a, Entry b) {
                int c = Long.compare(b.deletedAt, a.deletedAt);
                return c != 0 ? c : titleOf(a).compareToIgnoreCase(titleOf(b));
            }
        });
        return Collections.unmodifiableList(out);
    }

    public static final int SORT_TITLE = 0;
    public static final int SORT_UPDATED = 1;
    public static final int SORT_CREATED = 2;

    /**
     * 按指定方式排序的未删条目副本（F1：标题/最近修改/最近创建）。
     * v3 置顶规则：任何档位下置顶组排在非置顶之前，组内按原档位。
     */
    public synchronized List<Entry> entriesSorted(int sortMode) {
        requireUnlocked();
        List<Entry> copy = new ArrayList<>();
        for (Entry e : entries) if (!e.isDeleted()) copy.add(e);
        Collections.sort(copy, entryComparator(sortMode));
        return copy;
    }

    /** 按标题排序的副本（置顶优先），给列表页用 */
    public synchronized List<Entry> entriesSorted() {
        return entriesSorted(SORT_TITLE);
    }

    public static Comparator<Entry> entryComparator(final int sortMode) {
        return new Comparator<Entry>() {
            @Override public int compare(Entry a, Entry b) {
                if (a.pinned != b.pinned) return a.pinned ? -1 : 1;
                int c;
                if (sortMode == SORT_UPDATED) c = Long.compare(b.updatedAt, a.updatedAt);
                else if (sortMode == SORT_CREATED) c = Long.compare(b.createdAt, a.createdAt);
                else c = titleOf(a).compareToIgnoreCase(titleOf(b));
                if (c != 0) return c;
                c = titleOf(a).compareToIgnoreCase(titleOf(b));
                if (c != 0) return c;
                String x = a.id == null ? "" : a.id;
                String y = b.id == null ? "" : b.id;
                return x.compareTo(y);
            }
        };
    }

    private static String titleOf(Entry e) {
        return e.title == null ? "" : e.title;
    }

    /**
     * 搜索未删条目：排序（含置顶优先）后按多词 AND 过滤；
     * categoryId 非空时只看该分类。回收站不进搜索结果。
     */
    public synchronized List<Entry> searchEntries(String query, int sortMode, String categoryId) {
        List<Entry> sorted = entriesSorted(sortMode);
        java.util.List<String> words = Entry.splitQuery(query);
        List<Entry> out = new ArrayList<>();
        for (Entry e : sorted) {
            if (categoryId != null && !categoryId.isEmpty()
                    && !categoryId.equals(e.categoryId)) continue;
            if (!words.isEmpty() && !e.matchesWords(words)) continue;
            out.add(e);
        }
        return out;
    }

    /** 按 id 找一条（含回收站），找不到返回 null */
    public synchronized Entry findById(String id) {
        if (id == null) return null;
        for (Entry e : entries) {
            if (id.equals(e.id)) return e;
        }
        return null;
    }

    /** 按 id 找一条未删条目，回收站里的不算，找不到返回 null */
    public synchronized Entry findActiveById(String id) {
        Entry e = findById(id);
        return e == null || e.isDeleted() ? null : e;
    }

    // ---------------- 条目增删改 / 置顶 / 回收站 ----------------

    /** 新增或更新一条。已存在同 id 就替换，否则追加。刷 updatedAt。 */
    public synchronized void save(Entry entry) {
        requireUnlocked();
        if (entry == null) return;
        entry.updatedAt = System.currentTimeMillis();
        entry.packageNames = Entry.sanitizePackageNames(entry.packageNames);
        normalizeCategory(entry);
        for (int i = 0; i < entries.size(); i++) {
            if (entries.get(i).id.equals(entry.id)) {
                entries.set(i, entry);
                syncTombstoneFor(entry);
                return;
            }
        }
        entries.add(entry);
        syncTombstoneFor(entry);
    }

    /** save 后墓碑与条目状态对齐：未删清墓碑，软删写墓碑 */
    private void syncTombstoneFor(Entry entry) {
        if (entry.isDeleted()) upsertTombstone(entry.id, entry.deletedAt, null);
        else removeTombstone(entry.id);
    }

    /** 设置/取消置顶，刷 updatedAt（合并时以新者为准）。条目不存在返回 false */
    public synchronized boolean setPinned(String id, boolean pinned) {
        requireUnlocked();
        Entry e = findById(id);
        if (e == null) return false;
        e.pinned = pinned;
        e.updatedAt = System.currentTimeMillis();
        return true;
    }

    /** 切换置顶，刷 updatedAt。条目不存在返回 false */
    public synchronized boolean togglePinned(String id) {
        requireUnlocked();
        Entry e = findById(id);
        if (e == null) return false;
        e.pinned = !e.pinned;
        e.updatedAt = System.currentTimeMillis();
        return true;
    }

    /** 整体替换某条的包名列表（非法整单拒绝），刷 updatedAt */
    public synchronized boolean setEntryPackages(String id, List<String> pkgs) {
        requireUnlocked();
        Entry e = findById(id);
        if (e == null) return false;
        if (!e.setPackageNames(pkgs)) return false;
        e.updatedAt = System.currentTimeMillis();
        return true;
    }

    /**
     * 删除一条 = 软删进回收站（v3）：deletedAt=now 并写墓碑，
     * 条目仍在库内可恢复。已在回收站或不存在返回 false。
     * 彻底删除用 permanentlyDelete。
     */
    public synchronized boolean delete(String id) {
        requireUnlocked();
        Entry e = findById(id);
        if (e == null || e.isDeleted()) return false;
        long now = System.currentTimeMillis();
        e.deletedAt = now;
        e.updatedAt = now;
        upsertTombstone(e.id, now, null);
        return true;
    }

    /** 从回收站恢复：清 deletedAt、刷 updatedAt、移除墓碑 */
    public synchronized boolean restoreFromTrash(String id) {
        requireUnlocked();
        Entry e = findById(id);
        if (e == null || !e.isDeleted()) return false;
        e.deletedAt = 0;
        e.updatedAt = System.currentTimeMillis();
        removeTombstone(e.id);
        return true;
    }

    /** 彻底删除：物理移除条目并写/更新墓碑（防旧备份复活） */
    public synchronized boolean permanentlyDelete(String id) {
        requireUnlocked();
        for (int i = 0; i < entries.size(); i++) {
            if (entries.get(i).id.equals(id)) {
                entries.remove(i);
                upsertTombstone(id, System.currentTimeMillis(), null);
                return true;
            }
        }
        return false;
    }

    /**
     * 撤销删除用：条目在回收站则恢复（清 deletedAt+墓碑）；
     * 不在库则原样放回为未删并清墓碑。恢复刷 updatedAt，
     * 免得合并时被删除墓碑再次判负。
     */
    public synchronized void restoreEntry(Entry e) {
        requireUnlocked();
        if (e == null) return;
        Entry existing = findById(e.id);
        if (existing != null) {
            if (existing.isDeleted()) restoreFromTrash(existing.id);
            return;
        }
        e.deletedAt = 0;
        e.updatedAt = System.currentTimeMillis();
        e.packageNames = Entry.sanitizePackageNames(e.packageNames);
        normalizeCategory(e);
        entries.add(e);
        removeTombstone(e.id);
    }

    /**
     * 清理超期回收站与墓碑（加载/保存时自动跑，也可手动调）。
     * 软删超 30 天：物理移除并留墓碑（墓碑时刻=原软删时刻）；
     * 墓碑超 365 天且无对应回收站条目：移除。
     * 恰好到界不清理（严格大于才超期）；未来时间戳不清理。
     * 返回清理掉的条目+墓碑总数。
     */
    public synchronized int purgeExpired(long now) {
        int removed = 0;
        Iterator<Entry> it = entries.iterator();
        while (it.hasNext()) {
            Entry e = it.next();
            if (e.isDeleted() && now - e.deletedAt > TRASH_RETENTION_MS) {
                upsertTombstone(e.id, e.deletedAt, null);
                it.remove();
                removed++;
            }
        }
        Iterator<Tombstone> tt = tombstones.iterator();
        while (tt.hasNext()) {
            Tombstone t = tt.next();
            if (now - t.deletedAt > TOMBSTONE_RETENTION_MS
                    && findById(t.id) == null) {
                tt.remove();
                removed++;
            }
        }
        return removed;
    }

    // ---------------- 墓碑 ----------------

    /** 全部墓碑（副本列表） */
    public synchronized List<Tombstone> tombstones() {
        requireUnlocked();
        List<Tombstone> out = new ArrayList<>();
        for (Tombstone t : tombstones) out.add(t.copy());
        return Collections.unmodifiableList(out);
    }

    /** 某 id 的墓碑（副本），没有返回 null */
    public synchronized Tombstone tombstoneFor(String id) {
        Tombstone t = tombstoneInternal(id);
        return t == null ? null : t.copy();
    }

    private Tombstone tombstoneInternal(String id) {
        if (id == null) return null;
        for (Tombstone t : tombstones) if (id.equals(t.id)) return t;
        return null;
    }

    /** 写/更新墓碑：同 id 取较新 deletedAt */
    private void upsertTombstone(String id, long deletedAt, byte[] unknownTail) {
        if (id == null || id.isEmpty() || deletedAt <= 0) return;
        Tombstone t = tombstoneInternal(id);
        if (t == null) {
            t = new Tombstone(id, deletedAt);
            if (unknownTail != null) t.unknownTail = unknownTail.clone();
            tombstones.add(t);
        } else if (deletedAt >= t.deletedAt) {
            // 等时刻也更新尾部（1.8.8 C线 BUG-2）：同 id 同
            // 删除时刻的新版墓碑尾部不能被旧尾部挡住丢掉
            t.deletedAt = deletedAt;
            if (unknownTail != null && unknownTail.length > 0) {
                t.unknownTail = unknownTail.clone();
            }
        }
    }

    private void removeTombstone(String id) {
        Iterator<Tombstone> it = tombstones.iterator();
        while (it.hasNext()) {
            if (it.next().id.equals(id)) it.remove();
        }
    }

    // ---------------- 分类 ----------------

    /** 全部分类定义（副本列表，库内顺序） */
    public synchronized List<Category> categories() {
        requireUnlocked();
        List<Category> out = new ArrayList<>();
        for (Category c : categories) out.add(c.copy());
        return Collections.unmodifiableList(out);
    }

    public synchronized Category categoryById(String id) {
        Category c = categoryByIdInternal(id);
        return c == null ? null : c.copy();
    }

    public synchronized Category categoryByNumber(int number) {
        Category c = categoryByNumberInternal(number);
        return c == null ? null : c.copy();
    }

    /** 按名找分类（忽略大小写、去首尾空格），没有返回 null */
    public synchronized Category categoryByName(String name) {
        Category c = categoryByNameInternal(name);
        return c == null ? null : c.copy();
    }

    private Category categoryByIdInternal(String id) {
        if (id == null || id.isEmpty()) return null;
        for (Category c : categories) if (id.equals(c.id)) return c;
        return null;
    }

    private Category categoryByNumberInternal(int number) {
        for (Category c : categories) if (c.number == number) return c;
        return null;
    }

    private Category categoryByNameInternal(String name) {
        if (name == null) return null;
        String clean = name.trim();
        if (clean.isEmpty()) return null;
        for (Category c : categories) {
            if (c.name != null && c.name.trim().equalsIgnoreCase(clean)) return c;
        }
        return null;
    }

    /** 内置四类定义缺了就补（名字用默认，不覆盖已有改名） */
    synchronized void ensureBuiltinCategories() {
        for (Category b : Category.builtins()) {
            if (categoryByIdInternal(b.id) == null) categories.add(b);
        }
    }

    /** 整体替换分类定义（同 id 取先到者），并重新对齐全部条目 */
    public synchronized void setCategories(List<Category> list) {
        requireUnlocked();
        categories.clear();
        if (list != null) {
            for (Category c : list) {
                if (c == null || c.id == null || c.id.isEmpty()) continue;
                if (categoryByIdInternal(c.id) != null) continue;
                categories.add(c.copy());
            }
        }
        ensureBuiltinCategories();
        for (Entry e : entries) normalizeCategory(e);
    }

    /**
     * 把本机 FieldStore（SP）的定义灌入/更新进库：同 id 以 SP 为准，
     * 库内独有定义保留不删。number 若与库内另一分类撞号，
     * 保留库内原号防串类。
     *
     * B-1：这只是迁移原语——老库（fmt&lt;3）分类定义只在 SP，
     * 首次保存前必须灌入；v3 库的事实源是库内定义，SP 只是缓存，
     * 调用方一律走 syncCategoriesFromStoreIfMigrating /
     * FieldStore.reconcileCategories，不许无条件灌入，否则 SP 旧名
     * 会盖掉库内新名、已删分类会被 SP 残留复活。
     */
    public synchronized void syncCategoriesFromStore(List<Category> storeDefs) {
        requireUnlocked();
        if (storeDefs != null) {
            for (Category def : storeDefs) {
                if (def == null || def.id == null || def.id.isEmpty()) continue;
                Category local = categoryByIdInternal(def.id);
                if (local == null) {
                    Category c = def.copy();
                    Category clash = categoryByNumberInternal(c.number);
                    if (clash != null && !clash.id.equals(c.id)) {
                        c.number = freshCategoryNumber();
                    }
                    categories.add(c);
                } else {
                    local.name = def.name == null ? local.name : def.name;
                    local.builtin = def.builtin;
                    Category clash = categoryByNumberInternal(def.number);
                    if (clash == null || clash.id.equals(local.id)) {
                        local.number = def.number;
                    }
                }
            }
        }
        ensureBuiltinCategories();
        for (Entry e : entries) normalizeCategory(e);
    }

    /**
     * B-1 门控版灌入：仅分类门控开着（打开老库且未覆盖替换、
     * 未首次落盘）才以 SP 为准灌入并返回 true；门控关时不灌、
     * 库内定义原样保留，返回 false（调用方此时应反向把库内
     * 定义刷回 SP 缓存）。判定只看分类门控标志，不看磁盘
     * 迁移标志（B-3R 双标志拆分）。
     */
    public synchronized boolean syncCategoriesFromStoreIfMigrating(
            List<Category> storeDefs) {
        if (!categoryImportPending) return false;
        syncCategoriesFromStore(storeDefs);
        return true;
    }

    /**
     * 显示层分类名（建议 3）：categoryId 优先——查到定义用定义名；
     * categoryId 非空但查不到（未知/已删定义）显示「未分类」，
     * 绝不按 type 撞到本地另一个分类；categoryId 为空才按 type 反查。
     */
    public synchronized String categoryDisplayName(Entry e) {
        if (e == null) return "未分类";
        if (e.categoryId != null && !e.categoryId.isEmpty()) {
            Category c = categoryByIdInternal(e.categoryId);
            if (c != null && c.name != null && !c.name.isEmpty()) return c.name;
            String bn = Category.builtinDefaultName(e.categoryId);
            return bn.isEmpty() ? "未分类" : bn;
        }
        Category c = categoryByNumberInternal(e.type);
        if (c != null && c.name != null && !c.name.isEmpty()) return c.name;
        String bid = Category.builtinId(e.type);
        String bn = Category.builtinDefaultName(bid);
        return bn.isEmpty() ? "未分类" : bn;
    }

    /** 新增分类；重名（忽略大小写）返回已有分类；名字为空返回 null */
    public synchronized Category addCategory(String name) {
        requireUnlocked();
        String clean = name == null ? "" : name.trim();
        if (clean.isEmpty()) return null;
        Category existing = categoryByNameInternal(clean);
        if (existing != null) return existing.copy();
        Category c = new Category(freshCategoryId("f"), clean, false, freshCategoryNumber());
        categories.add(c);
        return c.copy();
    }

    /** 改名；名字为空或与其它分类重名返回 false */
    public synchronized boolean renameCategory(String id, String newName) {
        requireUnlocked();
        String clean = newName == null ? "" : newName.trim();
        Category c = categoryByIdInternal(id);
        if (c == null || clean.isEmpty()) return false;
        Category clash = categoryByNameInternal(clean);
        if (clash != null && !clash.id.equals(c.id)) return false;
        c.name = clean;
        return true;
    }

    /**
     * 删除分类：内置拒绝；该类条目回退到「登录」类
     * （不刷条目 updatedAt，免得一次删分类在合并时赢过对方的真实编辑）。
     */
    public synchronized boolean removeCategory(String id) {
        requireUnlocked();
        Category c = categoryByIdInternal(id);
        if (c == null || c.builtin || c.isBuiltinId()) return false;
        categories.remove(c);
        for (Entry e : entries) {
            boolean inCat = id.equals(e.categoryId)
                    || ((e.categoryId == null || e.categoryId.isEmpty()) && e.type == c.number);
            if (inCat) {
                e.categoryId = Category.ID_LOGIN;
                e.type = Entry.TYPE_LOGIN;
            }
        }
        return true;
    }

    /**
     * 条目分类双键对齐：categoryId 能找到定义 → type=定义.number；
     * categoryId 为空 → 按 type 反查补 categoryId；
     * 未知 categoryId 保留 id、type 归登录（显示「未分类」，不串类）；
     * 孤儿编号（无定义）原样保留，不串类、不丢条目。
     */
    synchronized void normalizeCategory(Entry e) {
        if (e == null) return;
        if (e.categoryId != null && !e.categoryId.isEmpty()) {
            Category c = categoryByIdInternal(e.categoryId);
            if (c != null) {
                e.type = c.number;
                return;
            }
            int bn = Category.builtinNumber(e.categoryId);
            // 未知 categoryId（定义不在本库）：保留 id 待定义日后导入
            // 时重挂，type 归登录，免得 type 恰撞本地分类编号时
            // 显示/筛选串到别的分类（建议 3）。
            e.type = bn >= 0 ? bn : Entry.TYPE_LOGIN;
            return;
        }
        String bid = Category.builtinId(e.type);
        if (!bid.isEmpty()) {
            e.categoryId = bid;
            return;
        }
        Category c = categoryByNumberInternal(e.type);
        if (c != null) e.categoryId = c.id;
        else e.categoryId = "";
    }

    /** 新分类 number：>=1000 的最小未用号，不与现有分类/条目 type 冲突 */
    private int freshCategoryNumber() {
        java.util.Set<Integer> used = new java.util.HashSet<>();
        for (Category c : categories) used.add(c.number);
        for (Entry e : entries) used.add(e.type);
        int n = 1000;
        while (used.contains(n)) n++;
        return n;
    }

    private String freshCategoryId(String prefix) {
        String id;
        do {
            id = prefix + "_" + System.currentTimeMillis() + "_"
                    + java.util.UUID.randomUUID().toString().substring(0, 8);
        } while (categoryByIdInternal(id) != null);
        return id;
    }

    /** 冲突另存名：「X（导入）」，已有同名再加序号「X（导入2）」… */
    private String uniqueImportedName(String base) {
        String clean = base == null || base.trim().isEmpty() ? "未命名分类" : base.trim();
        String candidate = clean + "（导入）";
        if (categoryByNameInternal(candidate) == null) return candidate;
        for (int i = 2; ; i++) {
            candidate = clean + "（导入" + i + "）";
            if (categoryByNameInternal(candidate) == null) return candidate;
        }
    }

    /**
     * 单个导入分类定义落位（合并规则见 V3-DESIGN §3.3），
     * 返回条目应重映射到的本地分类。QR 导入与整库合并共用。
     */
    public synchronized Category importCategory(Category def) {
        requireUnlocked();
        if (def == null || def.id == null || def.id.isEmpty()) return null;
        MergeResult counter = new MergeResult(0, 0, 0);
        Category local = mergeOneCategory(def, counter);
        if (local != null) rehangExistingCategory(def.id, local);
        return local == null ? null : local.copy();
    }

    /** 批量导入分类定义，返回 导入id -> 本地分类 映射 */
    public synchronized Map<String, Category> mergeCategories(List<Category> defs) {
        requireUnlocked();
        Map<String, Category> map = new HashMap<>();
        if (defs == null) return map;
        MergeResult counter = new MergeResult(0, 0, 0);
        for (Category def : defs) {
            if (def == null || def.id == null || def.id.isEmpty()) continue;
            Category local = mergeOneCategory(def, counter);
            if (local != null) {
                rehangExistingCategory(def.id, local);
                map.put(def.id, local.copy());
            }
        }
        return map;
    }

    /**
     * 定义导入后，把库里原本挂着未知 categoryId 的条目重挂到落位
     * 后的本地分类（同 id 直接对齐；冲突另存则改挂新 id），
     * 其余条目顺带重新对齐双键。
     */
    private void rehangExistingCategory(String incomingId, Category local) {
        for (Entry e : entries) {
            if (incomingId != null && incomingId.equals(e.categoryId)) {
                e.categoryId = local.id;
                e.type = local.number;
            } else {
                normalizeCategory(e);
            }
        }
    }

    /**
     * 分类合并单步：
     * 同 id 同定义（含内置 id 恒同类）→ 合并到本地，不覆盖本地名；
     * 同 id 定义不同 / 不同 id 同名 → 另存「（导入）」新分类；
     * 全新 → 直接加入，number 撞号自动换新号防串类。
     */
    private Category mergeOneCategory(Category def, MergeResult counter) {
        Category byId = categoryByIdInternal(def.id);
        if (byId != null) {
            if (byId.isBuiltinId() || def.isBuiltinId() || byId.sameDefinition(def)) {
                // 同 id 同定义也更新未知尾部（1.8.8 C线 BUG-2）：
                // 新版在分类记录尾部加的字段不能合并时静默丢
                if (def.unknownTail != null && def.unknownTail.length > 0) {
                    byId.unknownTail = def.unknownTail.clone();
                }
                return byId;
            }
            return addImportedCopy(def, counter);
        }
        if (categoryByNameInternal(def.name) != null) {
            return addImportedCopy(def, counter);
        }
        Category c = def.copy();
        if (c.isBuiltinId()) {
            c.number = Category.builtinNumber(c.id);
            c.builtin = true;
        } else if (c.number < 1000 || categoryByNumberInternal(c.number) != null) {
            c.number = freshCategoryNumber();
        }
        categories.add(c);
        counter.categoriesAdded++;
        return c;
    }

    private Category addImportedCopy(Category def, MergeResult counter) {
        Category c = new Category(
                freshCategoryId(def.id + "_imp"),
                uniqueImportedName(def.name),
                false,
                freshCategoryNumber());
        c.unknownTail = def.unknownTail == null ? new byte[0] : def.unknownTail.clone();
        categories.add(c);
        counter.categoriesAdded++;
        counter.categoriesRemapped++;
        return c;
    }

    // ---------------- 合并 / 覆盖导入 ----------------

    /**
     * 合并导入条目列表（旧签名保留）：本地墓碑判定生效，
     * 但导入方的分类定义/墓碑进不来——整库合并请用 mergeVault。
     */
    public synchronized MergeResult merge(List<Entry> incoming) {
        return mergeInternal(incoming, null, null, null);
    }

    /** 合并导入整库数据：分类（冲突重映射）+ 墓碑 + 条目一起合并 */
    public synchronized MergeResult mergeData(VaultData data) {
        if (data == null) return new MergeResult(0, 0, 0);
        return mergeInternal(data.entries, data.categories,
                data.tombstones, data.unknownTail);
    }

    /** 合并导入另一个已打开的库（备份合并导入的正确入口） */
    public synchronized MergeResult mergeVault(Vault other) {
        requireUnlocked();
        if (other == null) return new MergeResult(0, 0, 0);
        return mergeData(other.dataSnapshot());
    }

    private synchronized MergeResult mergeInternal(List<Entry> incoming,
                                                   List<Category> incomingCats,
                                                   List<Tombstone> incomingTombs,
                                                   byte[] incomingTail) {
        requireUnlocked();
        MergeResult result = new MergeResult(0, 0, 0);
        if (incoming == null) incoming = Collections.emptyList();

        // 1) 分类先落位，拿到重映射表
        Map<String, Category> byIncomingId = new HashMap<>();
        Map<Integer, Category> byIncomingNumber = new HashMap<>();
        if (incomingCats != null) {
            for (Category def : incomingCats) {
                if (def == null || def.id == null || def.id.isEmpty()) continue;
                Category local = mergeOneCategory(def, result);
                if (local == null) continue;
                byIncomingId.put(def.id, local);
                if (!byIncomingNumber.containsKey(def.number)) {
                    byIncomingNumber.put(def.number, local);
                }
                // 库里挂未知 categoryId 的老条目，定义这次进来了就重挂
                rehangExistingCategory(def.id, local);
            }
        }

        // 本地索引（P14：合并 O(n)）
        Map<String, Integer> index = new HashMap<>();
        for (int i = 0; i < entries.size(); i++) index.put(entries.get(i).id, i);

        // 2) 导入墓碑先判定：删除赢则本地条目进回收站；条目更新则墓碑不成立
        if (incomingTombs != null) {
            Map<String, Tombstone> dedup = new HashMap<>();
            for (Tombstone t : incomingTombs) {
                if (t == null || t.id == null || t.id.isEmpty() || t.deletedAt <= 0) continue;
                Tombstone prev = dedup.get(t.id);
                if (prev == null || t.deletedAt > prev.deletedAt) dedup.put(t.id, t);
            }
            for (Tombstone t : dedup.values()) {
                Integer idx = index.get(t.id);
                Entry local = idx == null ? null : entries.get(idx);
                if (local != null && !local.isDeleted() && local.updatedAt > t.deletedAt) {
                    // 本地条目比删除新：条目赢，不收这块墓碑
                    Tombstone mine = tombstoneInternal(t.id);
                    if (mine != null && mine.deletedAt < local.updatedAt) {
                        removeTombstone(t.id);
                    }
                    continue;
                }
                if (local != null && !local.isDeleted() && t.deletedAt >= local.updatedAt) {
                    local.deletedAt = t.deletedAt;
                    local.updatedAt = Math.max(local.updatedAt, t.deletedAt);
                    result.deleted++;
                } else if (local != null && local.isDeleted()) {
                    local.deletedAt = Math.max(local.deletedAt, t.deletedAt);
                    local.updatedAt = Math.max(local.updatedAt, local.deletedAt);
                }
                upsertTombstone(t.id, t.deletedAt, t.unknownTail);
            }
        }

        // 3) 导入条目逐条判定
        for (Entry rawIn : incoming) {
            if (rawIn == null || rawIn.id == null || rawIn.id.isEmpty()) continue;
            Entry in = rawIn.copy();
            in.packageNames = Entry.sanitizePackageNames(in.packageNames);
            remapIncomingCategory(in, byIncomingId, byIncomingNumber);

            Integer idxBox = index.get(in.id);
            Entry local = idxBox == null ? null : entries.get(idxBox);
            Tombstone tomb = tombstoneInternal(in.id);

            if (in.isDeleted()) {
                mergeSoftDeleted(in, local, idxBox, index, tomb, result);
                continue;
            }

            // 未删条目 vs 墓碑：墓碑 deletedAt >= updatedAt 删除赢，不复活
            if (tomb != null && tomb.deletedAt >= in.updatedAt) {
                result.skipped++;
                result.skippedTitles.add(titleOrUnnamed(in));
                continue;
            }
            if (tomb != null) removeTombstone(in.id); // 条目更新，条目赢

            if (local == null) {
                index.put(in.id, entries.size());
                entries.add(in);
                result.added++;
            } else if (local.isDeleted()) {
                if (in.updatedAt > local.deletedAt && in.updatedAt > local.updatedAt) {
                    preservePasswordHistory(local, in);
                    entries.set(idxBox, in);
                    removeTombstone(in.id);
                    result.updated++;
                } else {
                    result.skipped++;
                    result.skippedTitles.add(titleOrUnnamed(in));
                }
            } else if (in.updatedAt > local.updatedAt) {
                preservePasswordHistory(local, in);
                entries.set(idxBox, in);
                result.updated++;
            } else {
                result.skipped++;
                result.skippedTitles.add(titleOrUnnamed(in));
            }
        }

        // 4) 库级未知尾部（1.8.8 C线 BUG-2）：本地为空采纳
        // 导入方的；两边都有且不同时未知格式没法拼接，保留
        // 本地并在结果里标注，不静默丢弃任何一边不吭声。
        if (incomingTail != null && incomingTail.length > 0) {
            if (unknownTail == null || unknownTail.length == 0) {
                unknownTail = incomingTail.clone();
            } else if (!java.util.Arrays.equals(unknownTail, incomingTail)) {
                result.unknownTailKeptLocal = true;
            }
        }
        return result;
    }

    /** 导入的软删条目：比本地新则本地进回收站（无本地则作为回收站条目加入），旧则忽略 */
    private void mergeSoftDeleted(Entry in, Entry local, Integer idxBox,
                                  Map<String, Integer> index,
                                  Tombstone tomb, MergeResult result) {
        if (local == null) {
            if (tomb != null && tomb.deletedAt > in.deletedAt) {
                in.deletedAt = tomb.deletedAt;
                in.updatedAt = Math.max(in.updatedAt, in.deletedAt);
            }
            index.put(in.id, entries.size());
            entries.add(in);
            upsertTombstone(in.id, in.deletedAt, null);
            result.trashImported++;
            return;
        }
        boolean localWasActive = !local.isDeleted();
        if (in.deletedAt >= local.updatedAt
                || (local.isDeleted() && in.deletedAt > local.deletedAt)) {
            if (in.updatedAt > local.updatedAt) {
                preservePasswordHistory(local, in);
                entries.set(idxBox, in);
            } else {
                local.deletedAt = Math.max(local.deletedAt, in.deletedAt);
                local.updatedAt = Math.max(local.updatedAt, local.deletedAt);
            }
            upsertTombstone(in.id, Math.max(in.deletedAt,
                    entries.get(idxBox).deletedAt), null);
            if (localWasActive) result.deleted++;
            else result.trashImported++;
        } else {
            // 本地条目比这次删除新：忽略软删，本地保持未删，不留墓碑
            result.skipped++;
            result.skippedTitles.add(titleOrUnnamed(in));
            if (!local.isDeleted()) {
                Tombstone mine = tombstoneInternal(in.id);
                if (mine != null && mine.deletedAt <= local.updatedAt) {
                    removeTombstone(in.id);
                }
            }
        }
    }

    /** 导入条目分类重映射：先按 categoryId，再按导入 number，最后本地对齐 */
    private void remapIncomingCategory(Entry in,
                                       Map<String, Category> byIncomingId,
                                       Map<Integer, Category> byIncomingNumber) {
        Category mapped = null;
        if (in.categoryId != null && !in.categoryId.isEmpty()) {
            mapped = byIncomingId.get(in.categoryId);
        }
        if (mapped == null && (in.categoryId == null || in.categoryId.isEmpty())) {
            mapped = byIncomingNumber.get(in.type);
        }
        if (mapped != null) {
            in.categoryId = mapped.id;
            in.type = mapped.number;
            return;
        }
        normalizeCategory(in);
    }

    /** F4：合并覆盖前旧密码进历史，不让它直接消失 */
    private static void preservePasswordHistory(Entry existing, Entry in) {
        if (existing.password != null && !existing.password.isEmpty()
                && !existing.password.equals(in.password)) {
            in.history.add(0, new Entry.PasswordHistory(
                    existing.password, existing.updatedAt));
            while (in.history.size() > 20) in.history.remove(in.history.size() - 1);
        }
    }

    private static String titleOrUnnamed(Entry e) {
        return e.title == null || e.title.isEmpty() ? "（无标题）" : e.title;
    }

    /**
     * 覆盖导入整库数据：条目+分类+墓碑+未知尾部整表替换，
     * 保留各条原 updatedAt（F8，不刷时间戳）。备份覆盖导入的正确入口。
     *
     * B-2：incoming 为旧格式（formatVersion&lt;3，文件里根本没有
     * 分类段）时，旧格式是「不知道分类」不是「分类为空」——保留
     * 本地分类定义并入替换后的库，条目按 type 编号重新挂上，
     * 本地自定义分类名不因覆盖旧备份而丢。incoming 为 v3 时
     * 分类照常整表替换。调用方须先把本地 SP 定义 reconcile 进
     * 当前库（分类门控开时），本地定义才齐全可保留。
     * 替换关分类门控、不动磁盘迁移标志（B-3R）。
     *
     * 1.8.8 C线 BUG-1：本地墓碑不随覆盖清掉。覆盖导入删除前
     * 导出的旧备份时，本地已彻底删除的条目靠保留的墓碑判负
     * 不复活（与合并导入同口径）；导入条目比本地删除时刻新
     * 的，条目赢、本地墓碑不保留。
     */
    public synchronized void replaceWithData(VaultData data) {
        requireUnlocked();
        boolean oldFormat = data != null
                && data.formatVersion < VaultData.FORMAT_VERSION;
        List<Category> localCats = new ArrayList<>();
        if (oldFormat) {
            for (Category c : categories) localCats.add(c.copy());
        }
        List<Tombstone> localTombs = new ArrayList<>();
        for (Tombstone t : tombstones) localTombs.add(t.copy());
        entries.clear();
        categories.clear();
        tombstones.clear();
        unknownTail = new byte[0];
        if (data == null) {
            tombstones.addAll(localTombs);
            ensureBuiltinCategories();
            loadedFormatVersion = VaultData.FORMAT_VERSION;
            // 替换后库内定义即事实源，关分类门控（B-1/B-2）；
            // 磁盘迁移标志不动——磁盘主库可能仍是旧格式（B-3R）
            categoryImportPending = false;
            return;
        }
        for (Entry e : VaultData.dedupeEntries(data.entries)) {
            entries.add(e.copy());
        }
        if (oldFormat) {
            categories.addAll(localCats);
        } else {
            for (Category c : data.categories) {
                if (c == null || c.id == null || c.id.isEmpty()) continue;
                if (categoryByIdInternal(c.id) != null) continue;
                categories.add(c.copy());
            }
        }
        for (Tombstone t : VaultData.dedupeTombstones(data.tombstones)) {
            tombstones.add(t.copy());
        }
        unknownTail = data.unknownTail == null ? new byte[0] : data.unknownTail.clone();
        applyLocalTombstones(localTombs);
        ensureBuiltinCategories();
        for (Entry e : entries) {
            e.packageNames = Entry.sanitizePackageNames(e.packageNames);
            if (oldFormat && e.categoryId != null && !e.categoryId.isEmpty()
                    && categoryByIdInternal(e.categoryId) == null) {
                // 旧条目靠 type 编号认分类：编号对上本地定义就挂过去，
                // 别让 normalize 把未知 id 的 type 归登录后丢了归属
                Category byNum = categoryByNumberInternal(e.type);
                if (byNum != null) e.categoryId = byNum.id;
            }
            normalizeCategory(e);
        }
        // 替换后库内分类即事实源（旧格式已并入本地定义），
        // 下次保存落 v3；SP 缓存无权再盖（B-1/B-2，关分类门控）。
        // 但替换只是内存态：磁盘主库/.bak 若仍是旧格式，
        // 磁盘迁移标志必须留着，首次 v3 落盘时刷新 .bak（B-3R）
        loadedFormatVersion = VaultData.FORMAT_VERSION;
        categoryImportPending = false;
    }

    /** 覆盖导入另一个已打开的库 */
    public synchronized void replaceWithVault(Vault other) {
        requireUnlocked();
        if (other == null) return;
        replaceWithData(other.dataSnapshot());
    }

    /**
     * 覆盖导入条目列表（旧签名保留）：只换条目，墓碑按软删条目重建，
     * 分类保留本地。整库覆盖请用 replaceWithVault，否则导入库的
     * 分类/墓碑会丢。
     */
    public synchronized void replaceAll(List<Entry> incoming) {
        requireUnlocked();
        List<Tombstone> localTombs = new ArrayList<>();
        for (Tombstone t : tombstones) localTombs.add(t.copy());
        entries.clear();
        tombstones.clear();
        if (incoming != null) {
            for (Entry raw : incoming) {
                if (raw == null) continue;
                Entry e = raw.copy();
                e.packageNames = Entry.sanitizePackageNames(e.packageNames);
                normalizeCategory(e);
                entries.add(e);
                if (e.isDeleted()) upsertTombstone(e.id, e.deletedAt, null);
            }
        }
        applyLocalTombstones(localTombs);
    }

    /**
     * 覆盖后把本地墓碑并回来（1.8.8 C线 BUG-1）：导入条目
     * 未删且不比本地删除新 -> 条目判负移除、墓碑保留；
     * 导入条目已软删 -> 删除时刻取较新、墓碑保留；导入条目
     * 比删除新 -> 条目赢，本地墓碑不保留；导入里没有这条
     * -> 墓碑保留，防以后再导入旧备份复活。
     */
    private void applyLocalTombstones(List<Tombstone> localTombs) {
        for (Tombstone t : localTombs) {
            if (t == null || t.id == null || t.id.isEmpty()
                    || t.deletedAt <= 0) continue;
            Entry e = null;
            for (Entry x : entries) {
                if (t.id.equals(x.id)) { e = x; break; }
            }
            if (e != null && !e.isDeleted() && e.updatedAt > t.deletedAt) {
                continue; // 条目比删除新，条目赢
            }
            if (e != null && !e.isDeleted()) {
                entries.remove(e); // 已彻底删除，不复活
            } else if (e != null) {
                e.deletedAt = Math.max(e.deletedAt, t.deletedAt);
                e.updatedAt = Math.max(e.updatedAt, e.deletedAt);
            }
            upsertTombstone(t.id, t.deletedAt, t.unknownTail);
        }
    }

    public static final class MergeResult {
        public int added, updated, skipped;
        /** 本次合并被墓碑/软删判负、进回收站的本地条目数 */
        public int deleted;
        /** 导入进回收站的软删条目数（本地原本没有或已在回收站） */
        public int trashImported;
        /** 导入新增的分类数（含冲突另存） */
        public int categoriesAdded;
        /** 因冲突另存为「（导入）」并重映射条目的分类数 */
        public int categoriesRemapped;
        /** 库级未知尾部两边都有且不同、保留了本地那份（结果里明说） */
        public boolean unknownTailKeptLocal;
        /** 被跳过（本机更新/墓碑判负）的条目标题，导入结果里给用户看（F8） */
        public final java.util.List<String> skippedTitles;

        public MergeResult(int added, int updated, int skipped) {
            this(added, updated, skipped, new ArrayList<String>());
        }

        public MergeResult(int added, int updated, int skipped, java.util.List<String> skippedTitles) {
            this.added = added;
            this.updated = updated;
            this.skipped = skipped;
            this.skippedTitles = skippedTitles == null ? new ArrayList<String>() : skippedTitles;
        }

        public String describe() {
            StringBuilder sb = new StringBuilder();
            sb.append("新增 ").append(added).append(" 条，更新 ").append(updated)
                    .append(" 条，跳过 ").append(skipped).append(" 条");
            if (deleted > 0) sb.append("，删除 ").append(deleted).append(" 条（进回收站）");
            if (trashImported > 0) sb.append("，回收站导入 ").append(trashImported).append(" 条");
            if (categoriesAdded > 0) sb.append("，新增分类 ").append(categoriesAdded).append(" 个");
            if (categoriesRemapped > 0) {
                sb.append("（其中 ").append(categoriesRemapped).append(" 个与本地冲突，另存为「（导入）」）");
            }
            if (unknownTailKeptLocal) {
                sb.append("。导入文件带本版不认识的库级数据，与本机已有的不一致，已保留本机那份");
            }
            return sb.toString();
        }
    }
}
