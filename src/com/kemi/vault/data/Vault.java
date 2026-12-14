package com.kemi.vault.data;

import com.kemi.vault.crypto.Crypto;
import com.kemi.vault.crypto.VaultFile;

import javax.crypto.SecretKey;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

/**
 * 内存中的保险库。
 *
 * 生命周期：创建/打开 -> 拿在手里用 -> 锁定（清空）。
 * 锁定会丢掉密钥引用、清掉条目列表，并尽力擦掉可擦的字节副本。
 * 说句实话：String 和 SecretKey 对象内部的字节受 JVM 实现限制，
 * 没法保证彻底擦除——锁定是「不再持有、任其回收」，不是物理清零。
 */
public final class Vault {

    /** 库里的全部条目，保持插入顺序 + 按更新时间排序由 UI 处理 */
    private final List<Entry> entries = new ArrayList<>();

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
        return v;
    }

    /**
     * 打开已有库：先校验主密码能不能解开。
     *
     * 这里用"解密整库"来验证密码对不对——解不开就是密码错。
     * GCM 的认证标签保证了这个判断是可靠的，不会把错密码当成对密码放进去。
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

        Vault v = new Vault();
        v.salt = h.salt;
        v.iterations = h.iterations;
        v.key = k;
        v.unlocked = true;
        v.entries.clear();
        v.entries.addAll(Entry.deserializeAll(plain));
        Crypto.wipe(plain);
        return v;
    }

    /** 密码错误的专用异常，UI 据此显示"密码不对"而不是"文件损坏" */
    public static final class WrongPasswordException extends Exception {
        public WrongPasswordException() {
            super("主密码不正确");
        }
    }

    /** 导出成可写盘的库文件字节 */
    public byte[] toFileBytes() throws Exception {
        requireUnlocked();
        byte[] plain = Entry.serializeAll(entries);
        try {
            byte[] body = Crypto.encrypt(key, plain);
            return VaultFile.pack(iterations, salt, body);
        } finally {
            Crypto.wipe(plain);
        }
    }

    /**
     * 锁定：丢掉密钥和所有明文条目。
     * 注意 wipe(key.getEncoded()) 擦的是 getEncoded 返回的副本，
     * SecretKeySpec 内部那份擦不到——这是 Java 平台的通病，如实标注。
     */
    public void lock() {
        if (key != null) {
            try {
                Crypto.wipe(key.getEncoded());
            } catch (Exception ignored) {
            }
        }
        key = null;
        salt = null;
        entries.clear();
        unlocked = false;
    }

    /**
     * 修改主密码：换新盐、重新派生、整库重加密由下次保存完成。
     * 迭代次数取 max(现存, 当前默认)：老库若是低迭代建的，改密顺手升到
     * 当前下限；已经高于默认的不降级。迭代数本就写在库文件头里，
     * 升级不改变文件格式，旧版本照常能打开（它按文件头的值派生）。
     */
    public void changeMasterPassword(char[] newPassword) throws Exception {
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
    public MasterKeySnapshot snapshotMasterKey() {
        requireUnlocked();
        return new MasterKeySnapshot(key, salt, iterations);
    }

    /**
     * 把密钥/盐/迭代次数退回快照时的状态（改密落盘失败时调用）。
     * 迭代次数必须一起退：改密会把低迭代升到当前默认，若只退密钥和盐，
     * 下次保存会把「旧密钥 + 新迭代数」写进文件头，旧密码就再也打不开。
     */
    public void restoreMasterKey(MasterKeySnapshot snapshot) {
        if (snapshot == null) return;
        this.key = snapshot.key;
        this.salt = snapshot.salt;
        this.iterations = snapshot.iterations;
        this.unlocked = true;
    }

    private void requireUnlocked() {
        if (!unlocked || key == null) {
            throw new IllegalStateException("保险库已锁定");
        }
    }

    public boolean isUnlocked() {
        return unlocked;
    }

    /** 所有条目（只读视图） */
    public List<Entry> entries() {
        requireUnlocked();
        return Collections.unmodifiableList(entries);
    }

    /** 按标题排序的副本，给列表页用 */
    public List<Entry> entriesSorted() {
        requireUnlocked();
        List<Entry> copy = new ArrayList<>(entries);
        Collections.sort(copy, new Comparator<Entry>() {
            @Override
            public int compare(Entry a, Entry b) {
                String x = a.title == null ? "" : a.title;
                String y = b.title == null ? "" : b.title;
                return x.compareToIgnoreCase(y);
            }
        });
        return copy;
    }

    /** 按 id 找一条，找不到返回 null */
    public Entry findById(String id) {
        if (id == null) return null;
        for (Entry e : entries) {
            if (id.equals(e.id)) return e;
        }
        return null;
    }

    /** 新增或更新一条。已存在同 id 就替换，否则追加。 */
    public void save(Entry entry) {
        requireUnlocked();
        if (entry == null) return;
        entry.updatedAt = System.currentTimeMillis();
        for (int i = 0; i < entries.size(); i++) {
            if (entries.get(i).id.equals(entry.id)) {
                entries.set(i, entry);
                return;
            }
        }
        entries.add(entry);
    }

    /** 删除一条 */
    public boolean delete(String id) {
        requireUnlocked();
        for (int i = 0; i < entries.size(); i++) {
            if (entries.get(i).id.equals(id)) {
                entries.remove(i);
                return true;
            }
        }
        return false;
    }

    /** 合并导入：按 id 去重，同一 id 取更新时间较新的那条 */
    public MergeResult merge(List<Entry> incoming) {
        requireUnlocked();
        int added = 0, updated = 0, skipped = 0;
        for (Entry in : incoming) {
            Entry existing = findById(in.id);
            if (existing == null) {
                entries.add(in);
                added++;
            } else if (in.updatedAt > existing.updatedAt) {
                // 更新时间较新的覆盖旧的
                int idx = entries.indexOf(existing);
                entries.set(idx, in);
                updated++;
            } else {
                skipped++;
            }
        }
        return new MergeResult(added, updated, skipped);
    }

    public static final class MergeResult {
        public final int added, updated, skipped;

        public MergeResult(int added, int updated, int skipped) {
            this.added = added;
            this.updated = updated;
            this.skipped = skipped;
        }

        public String describe() {
            return "新增 " + added + " 条，更新 " + updated + " 条，跳过 " + skipped + " 条";
        }
    }

    public List<Entry> entriesRaw() {
        return entries;
    }
}
