package com.kemi.vault.data;

/**
 * 删除墓碑，格式 v3 起随加密库一起存。
 *
 * 记「这个 id 在 deletedAt 时刻被删了」。合并导入时靠它挡住
 * 旧备份把已删条目复活（F8）：
 *   墓碑 deletedAt >= 条目 updatedAt → 删除赢，条目不复活
 *   条目 updatedAt >  墓碑 deletedAt → 条目赢，清墓碑
 * 墓碑保留 365 天后可在保存/加载时清理（Vault.purgeExpired）；
 * 清理之后极旧备份（删除前导出）再导入，条目可能复活，README 已注明。
 */
public final class Tombstone {

    public String id = "";
    /** 删除时刻（毫秒） */
    public long deletedAt;
    /** v3 记录尾部未知字节，原样往返保留 */
    public byte[] unknownTail = new byte[0];

    public Tombstone() {
    }

    public Tombstone(String id, long deletedAt) {
        this.id = id == null ? "" : id;
        this.deletedAt = deletedAt;
    }

    public Tombstone copy() {
        Tombstone t = new Tombstone(id, deletedAt);
        t.unknownTail = unknownTail == null ? new byte[0] : unknownTail.clone();
        return t;
    }
}
