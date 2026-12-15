package com.kemi.vault;

import com.kemi.vault.autofill.AutofillMatcher;
import com.kemi.vault.crypto.Crypto;
import com.kemi.vault.crypto.VaultFile;
import com.kemi.vault.data.Category;
import com.kemi.vault.data.Entry;
import com.kemi.vault.data.Tombstone;
import com.kemi.vault.data.Vault;
import com.kemi.vault.data.VaultData;
import com.kemi.vault.util.PasteParser;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * 条目格式 v3 合并版核心单测：置顶/回收站/分类随库/墓碑/包名，
 * 合并全场景、老库迁移、未知尾部往返、CSV 新列。假数据，不碰真实库。
 */
public class V3Test {
    static int passed = 0, failed = 0;
    static void check(String n, boolean c) {
        if (c) { passed++; System.out.println("  [通过] " + n); }
        else { failed++; System.out.println("  [失败] " + n); }
    }

    static final long DAY = 24L * 3600 * 1000;
    static final long NOW = System.currentTimeMillis();

    static Entry mk(String title, long updatedAt) {
        Entry e = new Entry();
        e.title = title;
        e.username = "user-" + title;
        e.password = "pw-" + title;
        e.createdAt = updatedAt - 1000;
        e.updatedAt = updatedAt;
        return e;
    }

    static Vault newVault() throws Exception {
        return Vault.create("v3测试主密码".toCharArray());
    }

    static Vault vaultWith(VaultData d) throws Exception {
        Vault v = newVault();
        v.replaceWithData(d);
        return v;
    }

    static VaultData dataOf(Entry... entries) {
        VaultData d = new VaultData();
        d.categories.addAll(Category.builtins());
        d.entries.addAll(Arrays.asList(entries));
        return d;
    }

    public static void main(String[] a) throws Exception {
        testPinnedSort();
        testTrash();
        testPurge();
        testCategoryCrud();
        testCategoryMerge();
        testMergeBasics();
        testTombstoneMerge();
        testPackagesAndAutofill();
        testV3RoundTrip();
        testOldFormatMigration();
        testUnknownTail();
        testCsv();
        testBackupMergeAcrossVersions();
        testBlockingCategorySync();
        testBlockingReplaceOldBackup();
        testUnknownCategoryAndDedupe();
        testBlockingDiskMigrationFlags();
        test182Edges();
        test188FuncFix();

        System.out.println();
        System.out.println("===== 通过 " + passed + " / 失败 " + failed + " =====");
        if (failed > 0) System.exit(1);
    }

    // ---------------- 置顶 ----------------

    static void testPinnedSort() throws Exception {
        System.out.println("== 置顶排序 ==");
        Entry b = mk("Bravo", NOW - 3000);
        Entry a1 = mk("Alpha", NOW - 2000);
        Entry c = mk("Charlie", NOW - 1000);
        c.pinned = true;
        Entry d = mk("Delta", NOW - 4000);
        d.pinned = true;
        Vault v = vaultWith(dataOf(b, a1, c, d));

        List<Entry> byTitle = v.entriesSorted(Vault.SORT_TITLE);
        check("标题档置顶组在前组内按标题",
                "Charlie".equals(byTitle.get(0).title)
                        && "Delta".equals(byTitle.get(1).title)
                        && "Alpha".equals(byTitle.get(2).title)
                        && "Bravo".equals(byTitle.get(3).title));
        List<Entry> byUpdated = v.entriesSorted(Vault.SORT_UPDATED);
        check("最近修改档置顶组在前组内按修改时间",
                "Charlie".equals(byUpdated.get(0).title)
                        && "Delta".equals(byUpdated.get(1).title)
                        && "Alpha".equals(byUpdated.get(2).title));
        List<Entry> byCreated = v.entriesSorted(Vault.SORT_CREATED);
        check("最近创建档置顶优先", byCreated.get(0).pinned && byCreated.get(1).pinned
                && !byCreated.get(2).pinned);
        check("默认排序置顶优先", v.entriesSorted().get(0).pinned);

        List<Entry> searched = v.searchEntries("user-", Vault.SORT_TITLE, null);
        check("搜索结果仍置顶优先", searched.size() == 4 && searched.get(0).pinned);

        check("togglePinned 生效", v.togglePinned(a1.id) && v.findById(a1.id).pinned);
        check("setPinned 取消", v.setPinned(a1.id, false) && !v.findById(a1.id).pinned);
        check("置顶不存在条目返回 false", !v.togglePinned("no-such"));
    }

    // ---------------- 回收站 ----------------

    static void testTrash() throws Exception {
        System.out.println("== 回收站 ==");
        Entry keep = mk("Keep", NOW - 1000);
        Entry gone = mk("Gone", NOW - 1000);
        gone.urls.add("https://gone.example.com");
        Vault v = vaultWith(dataOf(keep, gone));

        check("软删成功", v.delete(gone.id));
        check("主列表不含回收站", v.entries().size() == 1
                && v.findActiveById(gone.id) == null);
        check("回收站含软删条目", v.trashEntries().size() == 1
                && v.trashEntries().get(0).id.equals(gone.id));
        check("全部条目含回收站", v.allEntries().size() == 2);
        check("搜索不含回收站", v.searchEntries("Gone", Vault.SORT_TITLE, null).isEmpty());
        check("Autofill 不含回收站",
                AutofillMatcher.findCandidates(v.allEntries(), "gone.example.com", null).isEmpty());
        check("软删写墓碑", v.tombstoneFor(gone.id) != null
                && v.tombstoneFor(gone.id).deletedAt == v.findById(gone.id).deletedAt);
        check("重复软删返回 false", !v.delete(gone.id));

        check("恢复成功", v.restoreFromTrash(gone.id));
        check("恢复后回主列表", v.entries().size() == 2 && v.trashEntries().isEmpty());
        check("恢复清墓碑", v.tombstoneFor(gone.id) == null);

        // 删除撤销 = 同一机制
        v.delete(gone.id);
        v.restoreEntry(v.findById(gone.id));
        check("撤销删除恢复条目", v.entries().size() == 2 && v.tombstoneFor(gone.id) == null);

        // 彻底删除
        v.delete(gone.id);
        check("彻底删除成功", v.permanentlyDelete(gone.id));
        check("彻底删除后条目消失", v.findById(gone.id) == null && v.allEntries().size() == 1);
        check("彻底删除留墓碑", v.tombstoneFor(gone.id) != null);
        check("彻底删除不存在返回 false", !v.permanentlyDelete("no-such"));
    }

    static void testPurge() throws Exception {
        System.out.println("== 超期清理 ==");
        long now = NOW;
        Entry oldTrash = mk("OldTrash", now - 31 * DAY);
        oldTrash.deletedAt = now - 31 * DAY;
        Entry edgeTrash = mk("EdgeTrash", now - 30 * DAY);
        edgeTrash.deletedAt = now - 30 * DAY;
        Entry freshTrash = mk("FreshTrash", now - DAY);
        freshTrash.deletedAt = now - DAY;
        VaultData d = dataOf(oldTrash, edgeTrash, freshTrash);
        d.tombstones.add(new Tombstone(oldTrash.id, oldTrash.deletedAt));
        d.tombstones.add(new Tombstone("ancient-id", now - 366 * DAY));
        d.tombstones.add(new Tombstone("edge-tomb", now - 365 * DAY));
        Vault v = vaultWith(d);

        int removed = v.purgeExpired(now);
        check("超30天回收站清理", v.findById(oldTrash.id) == null);
        check("恰好30天不清理", v.findById(edgeTrash.id) != null);
        check("新鲜回收站保留", v.findById(freshTrash.id) != null);
        check("清理留墓碑且时刻为原软删时刻",
                v.tombstoneFor(oldTrash.id) != null
                        && v.tombstoneFor(oldTrash.id).deletedAt == now - 31 * DAY);
        check("超365天墓碑清理", v.tombstoneFor("ancient-id") == null);
        check("恰好365天墓碑保留", v.tombstoneFor("edge-tomb") != null);
        check("清理计数", removed == 2);
    }

    // ---------------- 分类 ----------------

    static void testCategoryCrud() throws Exception {
        System.out.println("== 分类增删改 ==");
        Vault v = newVault();
        Category api = v.addCategory("API");
        check("新增分类有 id/number", api != null && !api.id.isEmpty() && api.number >= 1000);
        check("重名新增返回已有", v.addCategory("api").id.equals(api.id));
        check("空名新增返回 null", v.addCategory("  ") == null);

        Entry e = mk("ApiEntry", NOW);
        e.categoryId = api.id;
        v.save(e);
        check("save 对齐 type=分类number", v.findById(e.id).type == api.number);

        check("改名成功", v.renameCategory(api.id, "接口"));
        check("改名后按名可查", v.categoryByName("接口") != null);
        Category work = v.addCategory("工作");
        check("改名重名拒绝", !v.renameCategory(work.id, "接口"));
        check("内置分类不可删", !v.removeCategory(Category.ID_LOGIN));

        check("删分类成功", v.removeCategory(api.id));
        Entry after = v.findById(e.id);
        check("删分类条目回退登录", Category.ID_LOGIN.equals(after.categoryId)
                && after.type == Entry.TYPE_LOGIN);
    }

    static void testCategoryMerge() throws Exception {
        System.out.println("== 分类合并规则 ==");
        // 本地：API(f_api,1000) 工作(f_work,1001) 登录改名「账号」
        VaultData local = dataOf();
        local.categories.clear();
        local.categories.add(new Category(Category.ID_LOGIN, "账号", true, 0));
        local.categories.add(new Category("f_api", "API", false, 1000));
        local.categories.add(new Category("f_work", "工作", false, 1001));
        Vault v = vaultWith(local);

        // 导入：同id同定义不同number(f_api/API/2000) 应合并重映射；
        // 同id不同名(f_work/上班) 另存；不同id同名(f_other/API) 另存；
        // 全新但number撞号(f_new/游戏/1000) 直接加入换号；内置同id不同名不覆盖
        Entry eApi = mk("ApiIn", NOW);
        eApi.categoryId = "f_api"; eApi.type = 2000;
        Entry eWork = mk("WorkIn", NOW);
        eWork.categoryId = "f_work"; eWork.type = 1001;
        Entry eOther = mk("OtherIn", NOW);
        eOther.categoryId = "f_other"; eOther.type = 2001;
        Entry eGame = mk("GameIn", NOW);
        eGame.categoryId = "f_new"; eGame.type = 1000;
        Entry eLogin = mk("LoginIn", NOW);
        eLogin.categoryId = Category.ID_LOGIN; eLogin.type = 0;

        VaultData in = dataOf(eApi, eWork, eOther, eGame, eLogin);
        in.categories.clear();
        in.categories.add(new Category(Category.ID_LOGIN, "登录", true, 0));
        in.categories.add(new Category("f_api", "API", false, 2000));
        in.categories.add(new Category("f_work", "上班", false, 1001));
        in.categories.add(new Category("f_other", "API", false, 2001));
        in.categories.add(new Category("f_new", "游戏", false, 1000));

        Vault.MergeResult mr = v.mergeData(in);
        check("同id同定义合并到本地number", v.findById(eApi.id).type == 1000
                && "f_api".equals(v.findById(eApi.id).categoryId));
        Category workImported = v.categoryByName("上班（导入）");
        check("同id不同名另存（导入）", workImported != null
                && workImported.id.equals(v.findById(eWork.id).categoryId)
                && v.findById(eWork.id).type == workImported.number);
        check("本地原分类不被覆盖", v.categoryByName("工作") != null
                && "f_work".equals(v.categoryByName("工作").id));
        Category apiImported = v.categoryByName("API（导入）");
        check("不同id同名另存（导入）", apiImported != null
                && apiImported.id.equals(v.findById(eOther.id).categoryId));
        Category game = v.categoryByName("游戏");
        check("全新分类直接加入且撞号换新号", game != null && game.number != 1000
                && v.findById(eGame.id).type == game.number);
        check("内置同id不覆盖本地名", "账号".equals(v.categoryById(Category.ID_LOGIN).name));
        check("合并结果分类计数", mr.categoriesAdded == 3 && mr.categoriesRemapped == 2);

        // 再导入一个同名冲突 -> （导入2）
        Entry eOther2 = mk("OtherIn2", NOW);
        eOther2.categoryId = "f_other2"; eOther2.type = 2002;
        VaultData in2 = dataOf(eOther2);
        in2.categories.clear();
        in2.categories.add(new Category("f_other2", "API", false, 2002));
        v.mergeData(in2);
        check("冲突名已有再加序号", v.categoryByName("API（导入2）") != null
                && v.categoryByName("API（导入2）").id.equals(v.findById(eOther2.id).categoryId));
    }

    // ---------------- 合并：条目新旧 ----------------

    static void testMergeBasics() throws Exception {
        System.out.println("== 合并条目新旧 ==");
        Entry local = mk("Same", NOW - 5000);
        local.password = "old-pw";
        Vault v = vaultWith(dataOf(local));

        Entry newer = mk("Same", NOW);
        newer.id = local.id;
        newer.password = "new-pw";
        Entry brandNew = mk("BrandNew", NOW);
        Vault.MergeResult mr = v.merge(Arrays.asList(newer, brandNew));
        check("新条目加入", mr.added == 1 && v.findById(brandNew.id) != null);
        check("较新覆盖", mr.updated == 1 && "new-pw".equals(v.findById(local.id).password));
        check("覆盖旧密码进历史", v.findById(local.id).history.size() == 1
                && "old-pw".equals(v.findById(local.id).history.get(0).password));

        Entry older = mk("SameOld", NOW - 9000);
        older.id = local.id;
        Entry equal = mk("SameEqual", NOW);
        equal.id = local.id;
        mr = v.merge(Arrays.asList(older, equal));
        check("较旧与等时跳过", mr.skipped == 2 && "Same".equals(v.findById(local.id).title));

        Entry pinnedIn = mk("PinnedIn", NOW);
        pinnedIn.pinned = true;
        pinnedIn.addPackage("com.example.app");
        v.merge(Arrays.asList(pinnedIn));
        check("置顶/包名随合并往返", v.findById(pinnedIn.id).pinned
                && v.findById(pinnedIn.id).matchesPackage("com.example.app"));
    }

    // ---------------- 合并：墓碑/软删 ----------------

    static void testTombstoneMerge() throws Exception {
        System.out.println("== 墓碑防复活双向判定 ==");
        // 本地已彻底删除（墓碑 NOW），旧备份条目 updatedAt 更旧 -> 不复活
        Entry dead = mk("Dead", NOW - 10 * DAY);
        VaultData local = dataOf();
        local.tombstones.add(new Tombstone(dead.id, NOW));
        Vault v = vaultWith(local);
        Vault.MergeResult mr = v.merge(Arrays.asList(dead.copy()));
        check("墓碑挡住旧备份复活", v.findById(dead.id) == null && mr.skipped == 1);

        // 条目比墓碑新 -> 条目赢，恢复并清墓碑
        Entry revived = dead.copy();
        revived.updatedAt = NOW + 1000;
        mr = v.merge(Arrays.asList(revived));
        check("条目比墓碑新则恢复", v.findActiveById(dead.id) != null && mr.added == 1);
        check("条目赢清墓碑", v.tombstoneFor(dead.id) == null);

        // 导入墓碑删本地较旧条目
        Entry victim = mk("Victim", NOW - 5000);
        Vault v2 = vaultWith(dataOf(victim));
        VaultData inTomb = dataOf();
        inTomb.tombstones.add(new Tombstone(victim.id, NOW));
        mr = v2.mergeData(inTomb);
        check("导入墓碑使本地进回收站", v2.findActiveById(victim.id) == null
                && v2.trashEntries().size() == 1 && mr.deleted == 1);
        check("导入墓碑保留", v2.tombstoneFor(victim.id) != null);

        // 导入墓碑比本地条目旧 -> 本地赢，不留墓碑
        Entry survivor = mk("Survivor", NOW);
        Vault v3 = vaultWith(dataOf(survivor));
        VaultData oldTomb = dataOf();
        oldTomb.tombstones.add(new Tombstone(survivor.id, NOW - 5000));
        v3.mergeData(oldTomb);
        check("本地条目比墓碑新则保留", v3.findActiveById(survivor.id) != null
                && v3.tombstoneFor(survivor.id) == null);

        // 导入软删条目比本地新 -> 本地进回收站
        Entry target = mk("Target", NOW - 5000);
        Vault v4 = vaultWith(dataOf(target));
        Entry softIn = target.copy();
        softIn.deletedAt = NOW;
        softIn.updatedAt = NOW;
        mr = v4.merge(Arrays.asList(softIn));
        check("导入软删使本地进回收站", v4.findActiveById(target.id) == null
                && v4.trashEntries().size() == 1 && mr.deleted == 1);
        check("软删导入写墓碑", v4.tombstoneFor(target.id) != null);

        // 导入软删比本地旧 -> 忽略
        Entry fresh = mk("Fresh", NOW);
        Vault v5 = vaultWith(dataOf(fresh));
        Entry staleSoft = fresh.copy();
        staleSoft.deletedAt = NOW - 5000;
        staleSoft.updatedAt = NOW - 5000;
        mr = v5.merge(Arrays.asList(staleSoft));
        check("旧软删导入被忽略", v5.findActiveById(fresh.id) != null && mr.skipped == 1
                && v5.tombstoneFor(fresh.id) == null);

        // 本地没有的软删条目 -> 进回收站
        Vault v6 = newVault();
        Entry orphanSoft = mk("OrphanSoft", NOW);
        orphanSoft.deletedAt = NOW;
        mr = v6.merge(Arrays.asList(orphanSoft));
        check("无本地的软删进回收站", v6.trashEntries().size() == 1 && mr.trashImported == 1);

        // 软删条目 + 同刻墓碑一起导入（整库备份常态）不被自己墓碑挡下
        Vault v7 = newVault();
        Entry both = mk("Both", NOW);
        both.deletedAt = NOW;
        VaultData bothData = dataOf(both);
        bothData.tombstones.add(new Tombstone(both.id, NOW));
        v7.mergeData(bothData);
        check("软删+墓碑同导入进回收站", v7.trashEntries().size() == 1
                && v7.tombstoneFor(both.id) != null);
    }

    // ---------------- 包名 / Autofill ----------------

    static void testPackagesAndAutofill() {
        System.out.println("== 包名校验与 Autofill 匹配 ==");
        check("合法包名", Entry.isValidPackageName("com.example.app")
                && Entry.isValidPackageName("com.tencent.mm")
                && Entry.isValidPackageName("a.b"));
        check("非法包名拒绝", !Entry.isValidPackageName("example")
                && !Entry.isValidPackageName("com..app")
                && !Entry.isValidPackageName("1com.example")
                && !Entry.isValidPackageName("com.example-app")
                && !Entry.isValidPackageName("")
                && !Entry.isValidPackageName(null)
                && !Entry.isValidPackageName("com.example."));

        Entry e = mk("BankApp", NOW);
        check("addPackage 合法", e.addPackage("com.bank.app"));
        check("addPackage 重复拒绝", !e.addPackage("com.bank.app"));
        check("addPackage 非法拒绝", !e.addPackage("not a package"));
        check("setPackageNames 非法整单拒绝",
                !e.setPackageNames(Arrays.asList("com.ok.app", "bad"))
                        && e.packageNames.size() == 1);
        check("removePackage", e.removePackage("com.bank.app") && e.packageNames.isEmpty());
        e.addPackage("com.bank.app");

        Entry web = mk("BankWeb", NOW);
        web.urls.add("https://bank.example.com/login");
        Entry card = mk("Card", NOW);
        card.type = Entry.TYPE_CARD;
        card.addPackage("com.bank.app");
        Entry pinnedPkg = mk("PinnedPkg", NOW - 9000);
        pinnedPkg.pinned = true;
        pinnedPkg.addPackage("com.bank.app");
        List<Entry> all = Arrays.asList(e, web, card, pinnedPkg);

        List<Entry> byPkg = AutofillMatcher.findCandidates(all, null, "com.bank.app");
        check("包名精确匹配命中", byPkg.size() == 2);
        check("置顶候选排前", byPkg.get(0).title.equals("PinnedPkg"));
        check("银行卡不进候选", !byPkg.contains(card));
        check("包名大小写敏感", AutofillMatcher
                .findCandidates(all, null, "COM.BANK.APP").isEmpty());
        check("包名前缀不放宽", AutofillMatcher
                .findCandidates(all, null, "com.bank").isEmpty());
        check("包名子串不放宽", AutofillMatcher
                .findCandidates(all, null, "bank.app").isEmpty());

        List<Entry> byDomain = AutofillMatcher.findCandidates(
                all, "login.bank.example.com", "com.bank.app");
        check("有域名只走域名路", byDomain.size() == 1 && byDomain.get(0) == web);
        check("钓鱼域名不命中", AutofillMatcher
                .findCandidates(all, "bank.example.com.evil.com", null).isEmpty());
        check("包名不与网址比对", AutofillMatcher
                .findCandidates(all, null, "com.example.bank").isEmpty());
        check("空查询无候选", AutofillMatcher.findCandidates(all, null, null).isEmpty());
    }

    // ---------------- v3 往返 ----------------

    static void testV3RoundTrip() throws Exception {
        System.out.println("== v3 整库往返 ==");
        Vault v = newVault();
        Category api = v.addCategory("API");
        Entry e = mk("RoundTrip", NOW);
        e.pinned = true;
        e.categoryId = api.id;
        e.addPackage("com.example.app");
        e.addPackage("com.example.tablet");
        e.urls.add("https://example.com");
        e.custom.put("备注字段", "值");
        v.save(e);
        Entry trashed = mk("Trashed", NOW);
        v.save(trashed);
        v.delete(trashed.id);
        Entry dead = mk("Dead", NOW);
        v.save(dead);
        v.permanentlyDelete(dead.id);

        byte[] bytes = v.toFileBytes();
        Vault back = Vault.open(bytes, "v3测试主密码".toCharArray());
        check("格式版本为3", back.loadedFormatVersion() == 3);
        Entry be = back.findById(e.id);
        check("置顶往返", be != null && be.pinned);
        check("包名往返", be != null && be.packageNames.size() == 2
                && be.matchesPackage("com.example.tablet"));
        check("分类定义往返", back.categoryById(api.id) != null
                && "API".equals(back.categoryById(api.id).name)
                && api.id.equals(be.categoryId) && be.type == api.number);
        check("回收站往返", back.trashEntries().size() == 1
                && back.findActiveById(trashed.id) == null);
        check("墓碑往返", back.tombstoneFor(dead.id) != null
                && back.findById(dead.id) == null);
        check("自定义字段往返", be != null && "值".equals(be.custom.get("备注字段")));
    }

    // ---------------- 老格式迁移 ----------------

    static void writeStr(DataOutputStream out, String s) throws Exception {
        byte[] b = s.getBytes(StandardCharsets.UTF_8);
        out.writeInt(b.length);
        out.write(b);
    }

    /** 手工造 fmt=2 明文（基线布局），验证老库迁移 */
    static byte[] v2Plain() throws Exception {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        DataOutputStream out = new DataOutputStream(bos);
        out.writeInt(2);
        out.writeInt(2);
        // 条目1：自定义分类 type=1000
        writeStr(out, "id-custom"); writeStr(out, "老自定义"); out.writeInt(1000);
        out.writeInt(1); writeStr(out, "https://api.example.com");
        writeStr(out, "u1"); writeStr(out, ""); writeStr(out, "");
        writeStr(out, "pw1"); writeStr(out, ""); writeStr(out, "SHA1");
        out.writeInt(6); out.writeInt(30);
        writeStr(out, "备注"); out.writeInt(0); out.writeInt(0);
        out.writeLong(NOW - 2000); out.writeLong(NOW - 1000);
        // 条目2：登录
        writeStr(out, "id-login"); writeStr(out, "老登录"); out.writeInt(0);
        out.writeInt(0);
        writeStr(out, "u2"); writeStr(out, "a@b.com"); writeStr(out, "");
        writeStr(out, "pw2"); writeStr(out, ""); writeStr(out, "SHA256");
        out.writeInt(8); out.writeInt(60);
        writeStr(out, ""); out.writeInt(1); writeStr(out, "k"); writeStr(out, "v");
        out.writeInt(1); writeStr(out, "oldpw"); out.writeLong(NOW - 3000);
        out.writeLong(NOW - 2000); out.writeLong(NOW - 1000);
        out.flush();
        return bos.toByteArray();
    }

    /** 手工造 fmt=1 明文（writeUTF 老库） */
    static byte[] v1Plain() throws Exception {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        DataOutputStream out = new DataOutputStream(bos);
        out.writeInt(1);
        out.writeInt(1);
        out.writeUTF("id-v1"); out.writeUTF("最老条目"); out.writeInt(3);
        out.writeInt(0);
        out.writeUTF("u"); out.writeUTF(""); out.writeUTF("");
        out.writeUTF("pw"); out.writeUTF("");
        out.writeUTF("注");
        out.writeInt(0); out.writeInt(0);
        out.writeLong(NOW - 2000); out.writeLong(NOW - 1000);
        out.flush();
        return bos.toByteArray();
    }

    static byte[] packPlain(byte[] plain, String pwd) throws Exception {
        byte[] salt = Crypto.randomBytes(Crypto.SALT_LEN);
        javax.crypto.SecretKey k = Crypto.deriveKey(
                pwd.toCharArray(), salt, Crypto.MIN_ITERATIONS);
        return VaultFile.pack(Crypto.MIN_ITERATIONS, salt, Crypto.encrypt(k, plain));
    }

    static void testOldFormatMigration() throws Exception {
        System.out.println("== 老库迁移不丢数据 ==");
        Vault v2 = Vault.open(packPlain(v2Plain(), "老密码"), "老密码".toCharArray());
        check("v2 读出两条", v2.entries().size() == 2 && v2.loadedFormatVersion() == 2);
        Entry custom = v2.findById("id-custom");
        check("v2 自定义type保留", custom != null && custom.type == 1000
                && !custom.pinned && custom.deletedAt == 0
                && custom.packageNames.isEmpty());
        Entry login = v2.findById("id-login");
        check("v2 TOTP参数保留", login != null && "SHA256".equals(login.totpAlgo)
                && login.totpDigits == 8 && login.totpPeriod == 60
                && login.history.size() == 1);
        check("v2 登录类categoryId补齐", login != null
                && Category.ID_LOGIN.equals(login.categoryId));

        // 模拟 FieldStore 同步：本机 SP 有 f_api/API/1000 定义
        v2.syncCategoriesFromStore(Arrays.asList(
                new Category("f_api", "API", false, 1000)));
        check("迁移后自定义条目挂上分类", "f_api".equals(v2.findById("id-custom").categoryId));

        Vault migrated = Vault.open(v2.toFileBytes(), "老密码".toCharArray());
        check("迁移保存后为v3", migrated.loadedFormatVersion() == 3);
        check("迁移后一条不丢", migrated.entries().size() == 2
                && migrated.categoryById("f_api") != null
                && "f_api".equals(migrated.findById("id-custom").categoryId));

        Vault v1 = Vault.open(packPlain(v1Plain(), "老密码"), "老密码".toCharArray());
        check("v1 老库可读", v1.entries().size() == 1
                && "最老条目".equals(v1.entries().get(0).title)
                && v1.entries().get(0).type == Entry.TYPE_IDENTITY);
        Vault v1m = Vault.open(v1.toFileBytes(), "老密码".toCharArray());
        check("v1 迁移到v3不丢", v1m.loadedFormatVersion() == 3
                && v1m.entries().size() == 1);
    }

    // ---------------- 未知尾部 ----------------

    static void testUnknownTail() throws Exception {
        System.out.println("== 未知字段往返保留 ==");
        Entry e = mk("Tail", NOW);
        e.unknownTail = new byte[]{9, 8, 7, 6};
        VaultData d = dataOf(e);
        d.categories.get(0).unknownTail = new byte[]{1, 2};
        d.tombstones.add(new Tombstone("t1", NOW));
        d.tombstones.get(0).unknownTail = new byte[]{3, 4, 5};
        byte[] plain = VaultData.serialize(d);
        // 库级尾部：未来版本在库尾追加的段
        byte[] withTail = Arrays.copyOf(plain, plain.length + 3);
        withTail[plain.length] = 42;
        withTail[plain.length + 1] = 43;
        withTail[plain.length + 2] = 44;

        VaultData back = VaultData.deserialize(withTail);
        check("条目级未知尾部保留", Arrays.equals(
                back.entries.get(0).unknownTail, new byte[]{9, 8, 7, 6}));
        check("分类级未知尾部保留", Arrays.equals(
                back.categories.get(0).unknownTail, new byte[]{1, 2}));
        check("墓碑级未知尾部保留", Arrays.equals(
                back.tombstones.get(0).unknownTail, new byte[]{3, 4, 5}));
        check("库级未知尾部保留", Arrays.equals(
                back.unknownTail, new byte[]{42, 43, 44}));
        byte[] again = VaultData.serialize(back);
        check("未知尾部二次往返不丢", Arrays.equals(again, withTail));

        boolean threw = false;
        try {
            VaultData.deserialize(new byte[]{0, 0, 0, 4, 0, 0, 0, 0});
        } catch (IllegalArgumentException ex) {
            threw = true;
        }
        check("未来格式版本明确报错不猜", threw);
    }

    // ---------------- CSV ----------------

    static void testCsv() throws Exception {
        System.out.println("== CSV 新列往返 ==");
        Vault v = newVault();
        Category api = v.addCategory("API");
        Entry e = mk("CsvEntry", NOW);
        e.categoryId = api.id;
        e.pinned = true;
        e.email = "csv@example.com";
        e.phone = "13800000000";
        e.custom.put("密保\t问题", "答案,一\n二\"三\\四");
        e.custom.put("普通键", "普通值");
        e.addPackage("com.example.app");
        e.urls.add("https://example.com");
        e.urls.add("https://m.example.com");
        v.save(e);
        Entry trashed = mk("CsvTrashed", NOW);
        v.save(trashed);
        v.delete(trashed.id);

        String csv = PasteParser.exportCsv(v);
        check("CSV带新列表头", csv.startsWith(
                "name,url,username,password,note,totp,category,pinned,package_names,email,phone,custom_fields"));
        check("回收站不导出", !csv.contains("CsvTrashed"));
        check("分类名导出", csv.contains("API"));
        check("包名导出", csv.contains("com.example.app"));

        List<String[]> rows = PasteParser.parseCsv(csv);
        check("CSV解析一行", rows.size() == 1 && rows.get(0).length == 12);
        check("CSV pinned列", "1".equals(rows.get(0)[7]));
        check("CSV分类列", "API".equals(rows.get(0)[6]));

        Vault v2 = newVault();
        Entry imported = PasteParser.csvRowToEntry(rows.get(0), v2);
        check("CSV导入置顶/包名", imported != null && imported.pinned
                && imported.matchesPackage("com.example.app"));
        check("CSV邮箱/手机往返不丢", imported != null
                && "csv@example.com".equals(imported.email)
                && "13800000000".equals(imported.phone));
        check("CSV自定义字段往返不丢（含特殊字符）", imported != null
                && "答案,一\n二\"三\\四".equals(imported.custom.get("密保\t问题"))
                && "普通值".equals(imported.custom.get("普通键")));
        check("CSV导入多网址", imported != null && imported.urls.size() == 2);
        check("CSV未知分类新建", v2.categoryByName("API") != null
                && imported.categoryId.equals(v2.categoryByName("API").id));
        Entry imported2 = PasteParser.csvRowToEntry(rows.get(0), v2);
        check("CSV已有分类复用不重复建", imported2.categoryId.equals(imported.categoryId)
                && v2.categories().size() == 5);

        List<String[]> bad = PasteParser.parseCsv(
                "name,url,username,password,category,pinned,package_names\n"
                        + "X,https://x.com,u,pw,游戏,是,com.ok.app;bad package;com.ok.app\n");
        Entry badImported = PasteParser.csvRowToEntry(bad.get(0), v2);
        check("CSV非法包名过滤合法保留", badImported.packageNames.size() == 1
                && badImported.matchesPackage("com.ok.app"));
        check("CSV中文置顶值认", badImported.pinned);

        // 未知 categoryId 导出写「未分类」不留空；导入保留名落登录不新建
        Vault ov = newVault();
        Entry orphan = mk("OrphanCsv", NOW);
        orphan.categoryId = "f_unknown_csv";
        ov.save(orphan);
        String ocsv = PasteParser.exportCsv(ov);
        List<String[]> orows = PasteParser.parseCsv(ocsv);
        check("CSV未知分类导出写未分类", orows.size() == 1
                && "未分类".equals(orows.get(0)[6]));
        Vault dv = newVault();
        Entry oimp = PasteParser.csvRowToEntry(orows.get(0), dv);
        check("CSV未分类导入落登录不新建分类", oimp != null
                && Category.ID_LOGIN.equals(oimp.categoryId)
                && dv.categoryByName("未分类") == null);
        // 库内真有「未分类」分类时按名落位，不被保留名误伤
        Category real = dv.addCategory("未分类");
        Entry oimp2 = PasteParser.csvRowToEntry(orows.get(0), dv);
        check("CSV真未分类分类按名落位", real.id.equals(oimp2.categoryId));
    }

    // ---------------- 跨版本备份合并 ----------------

    static void testBackupMergeAcrossVersions() throws Exception {
        System.out.println("== 跨版本备份合并 ==");
        // 旧格式备份导入新库
        Vault oldBackup = Vault.open(packPlain(v2Plain(), "老密码"), "老密码".toCharArray());
        Vault cur = newVault();
        Vault.MergeResult mr = cur.mergeVault(oldBackup);
        check("旧格式备份导入新库", mr.added == 2 && cur.entries().size() == 2);

        // 新格式备份往返合并到空库：分类/墓碑/回收站/置顶/包名全带
        Vault src = newVault();
        Category game = src.addCategory("游戏");
        Entry e = mk("GameEntry", NOW);
        e.categoryId = game.id;
        e.pinned = true;
        e.addPackage("com.game.app");
        src.save(e);
        Entry trashed = mk("SrcTrashed", NOW);
        src.save(trashed);
        src.delete(trashed.id);
        Entry dead = mk("SrcDead", NOW);
        src.save(dead);
        src.permanentlyDelete(dead.id);

        Vault dst = newVault();
        mr = dst.mergeVault(src);
        check("新格式备份分类往返", dst.categoryByName("游戏") != null
                && dst.findById(e.id).categoryId.equals(dst.categoryByName("游戏").id));
        check("新格式备份置顶/包名往返", dst.findById(e.id).pinned
                && dst.findById(e.id).matchesPackage("com.game.app"));
        check("新格式备份回收站往返", dst.trashEntries().size() == 1);
        check("新格式备份墓碑往返", dst.tombstoneFor(dead.id) != null);

        // 覆盖导入整库
        Vault dst2 = newVault();
        dst2.replaceWithVault(src);
        check("覆盖导入整库保留分类墓碑回收站",
                dst2.categoryByName("游戏") != null
                        && dst2.tombstoneFor(dead.id) != null
                        && dst2.trashEntries().size() == 1
                        && dst2.entries().size() == 1);
    }

    // ---------------- BLOCKING 补修回归 ----------------

    static void testBlockingCategorySync() throws Exception {
        System.out.println("== B-1 SP旧分类不盖库内新定义 ==");
        // v3 库：分类已改名（模拟别机改名后换入本机，SP 还是旧名）
        Vault v = newVault();
        Category api = v.addCategory("旧名");
        Entry e = mk("B1Entry", NOW);
        e.categoryId = api.id;
        v.save(e);
        v.renameCategory(api.id, "新名");
        Category gone = v.addCategory("已删分类");
        v.removeCategory(gone.id);

        java.util.List<Category> spOld = Arrays.asList(
                new Category(api.id, "旧名", false, api.number),
                new Category(gone.id, "已删分类", false, gone.number),
                new Category(Category.ID_LOGIN, "登录旧名", true, 0));
        check("B-1 v3库门控灌入被拒",
                !v.syncCategoriesFromStoreIfMigrating(spOld));
        check("B-1 保存/导出前新名不被SP旧名盖回",
                "新名".equals(v.categoryById(api.id).name));
        check("B-1 已删分类不被SP复活", v.categoryById(gone.id) == null);
        String csv = PasteParser.exportCsv(v);
        check("B-1 CSV导出用库内新名", csv.contains("新名") && !csv.contains("旧名"));
        Vault reopened = Vault.open(v.toFileBytes(), "v3测试主密码".toCharArray());
        check("B-1 落盘后仍是新名", "新名".equals(reopened.categoryById(api.id).name)
                && reopened.categoryById(gone.id) == null);

        // v2 迁移窗口：SP 分类仍正确灌入
        Vault v2 = Vault.open(packPlain(v2Plain(), "老密码"), "老密码".toCharArray());
        check("B-1 v2迁移门控灌入放行", v2.syncCategoriesFromStoreIfMigrating(
                Arrays.asList(new Category("f_api", "API", false, 1000))));
        check("B-1 v2迁移分类灌入且条目挂上",
                v2.categoryById("f_api") != null
                        && "f_api".equals(v2.findById("id-custom").categoryId));
        // 首次 v3 落盘后标记，同一会话内 SP 再无权盖
        v2.markPersistedAsV3();
        check("B-1 迁移落盘后门控关闭", !v2.isCategoryImportPending()
                && !v2.isDiskMigrationPending()
                && !v2.syncCategoriesFromStoreIfMigrating(Arrays.asList(
                        new Category("f_api", "SP旧名", false, 1000)))
                && "API".equals(v2.categoryById("f_api").name));
    }

    static void testBlockingReplaceOldBackup() throws Exception {
        System.out.println("== B-2 覆盖导入旧备份保留本地分类 ==");
        Vault cur = newVault();
        Category api = cur.addCategory("API"); // number=1000，与 v2 条目 type 对上
        Entry local = mk("LocalOnly", NOW);
        local.categoryId = api.id;
        cur.save(local);

        Vault oldBackup = Vault.open(packPlain(v2Plain(), "老密码"), "老密码".toCharArray());
        check("B-2 旧备份源格式为v2", oldBackup.loadedFormatVersion() == 2
                && oldBackup.dataSnapshot().formatVersion == 2);
        cur.replaceWithVault(oldBackup);
        check("B-2 覆盖旧备份本地自定义分类保留",
                cur.categoryById(api.id) != null
                        && "API".equals(cur.categoryById(api.id).name));
        Entry imported = cur.findById("id-custom");
        check("B-2 旧条目按type恢复分类名", imported != null
                && api.id.equals(imported.categoryId)
                && "API".equals(cur.categoryDisplayName(imported)));
        check("B-2 覆盖后条目以备份为准", cur.entries().size() == 2
                && cur.findById(local.id) == null);
        check("B-2 覆盖后SP旧名盖不回来",
                !cur.syncCategoriesFromStoreIfMigrating(Arrays.asList(
                        new Category(api.id, "SP旧名", false, api.number)))
                && "API".equals(cur.categoryById(api.id).name));

        // 覆盖 v3 备份：分类按备份整表替换
        Vault src = newVault();
        Category game = src.addCategory("游戏");
        Entry ge = mk("GameOnly", NOW);
        ge.categoryId = game.id;
        src.save(ge);
        cur.replaceWithVault(src);
        check("B-2 覆盖v3备份分类按备份走", cur.categoryByName("游戏") != null
                && cur.categoryById(api.id) == null
                && cur.entries().size() == 1);
    }

    static void testUnknownCategoryAndDedupe() throws Exception {
        System.out.println("== 建议3/8 未知categoryId与重复id ==");
        Vault v = newVault();
        Category api = v.addCategory("API"); // number=1000
        Entry e = mk("Orphan", NOW);
        e.categoryId = "f_unknown";
        e.type = api.number; // type 恰撞本地 API 编号
        v.save(e);
        Entry stored = v.findById(e.id);
        check("未知categoryId显示未分类不串类",
                "未分类".equals(v.categoryDisplayName(stored)));
        check("未知categoryId保留id且type归登录",
                "f_unknown".equals(stored.categoryId)
                        && stored.type == Entry.TYPE_LOGIN);
        check("未知categoryId不进API筛选",
                v.searchEntries("", Vault.SORT_TITLE, api.id).isEmpty());
        // 定义日后导入：条目重挂
        v.importCategory(new Category("f_unknown", "迟到分类", false, 1001));
        check("定义导入后未知条目重挂",
                "迟到分类".equals(v.categoryDisplayName(v.findById(e.id)))
                        && v.findById(e.id).type == 1001);

        // 重复 id 去重：保留较新一条
        Entry older = mk("DupOld", NOW - 5000);
        Entry newer = mk("DupNew", NOW);
        newer.id = older.id;
        VaultData d = dataOf(older, newer);
        d.categories.add(new Category(Category.ID_LOGIN, "重复登录", true, 0));
        d.tombstones.add(new Tombstone("t-dup", NOW - 1000));
        d.tombstones.add(new Tombstone("t-dup", NOW));
        VaultData back = VaultData.deserialize(VaultData.serialize(d));
        check("重复条目id保留较新一条", back.entries.size() == 1
                && "DupNew".equals(back.entries.get(0).title));
        check("重复分类id取先到者", back.categories.size() == 4
                && "登录".equals(back.categories.get(0).name));
        check("重复墓碑id取较新", back.tombstones.size() == 1
                && back.tombstones.get(0).deletedAt == NOW);
    }

    // B-3R：分类门控与磁盘迁移双标志拆分（落盘/.bak 真文件
    // 回归在 VaultStoreTest，这里验标志语义本身）
    static void testBlockingDiskMigrationFlags() throws Exception {
        System.out.println("== B-3R 双标志拆分 ==");
        // v2 cur 覆盖导入旧备份：门控关、磁盘标志留
        Vault cur = Vault.open(packPlain(v2Plain(), "老密码"), "老密码".toCharArray());
        check("B-3R v2打开双标志同开", cur.isCategoryImportPending()
                && cur.isDiskMigrationPending());
        cur.syncCategoriesFromStoreIfMigrating(Arrays.asList(
                new Category("f_api", "API", false, 1000)));
        Vault oldBackup = Vault.open(packPlain(v2Plain(), "老密码"),
                "老密码".toCharArray());
        cur.replaceWithVault(oldBackup);
        check("B-3R v2覆盖旧备份门控关磁盘标志留",
                !cur.isCategoryImportPending() && cur.isDiskMigrationPending()
                        && cur.loadedFormatVersion() == 3);
        check("B-3R 覆盖后SP旧名盖不回且本地分类保留",
                !cur.syncCategoriesFromStoreIfMigrating(Arrays.asList(
                        new Category("f_api", "SP旧名", false, 1000)))
                        && "API".equals(cur.categoryById("f_api").name));

        // v2 cur 覆盖导入 v3 备份：同上
        Vault cur2 = Vault.open(packPlain(v2Plain(), "老密码"), "老密码".toCharArray());
        Vault src = newVault();
        src.save(mk("SrcOnly", NOW));
        cur2.replaceWithVault(src);
        check("B-3R v2覆盖v3备份门控关磁盘标志留",
                !cur2.isCategoryImportPending() && cur2.isDiskMigrationPending());

        // 对照合并导入：双标志都不动
        Vault cur3 = Vault.open(packPlain(v2Plain(), "老密码"), "老密码".toCharArray());
        cur3.mergeVault(oldBackup);
        check("B-3R 合并导入双标志不动", cur3.isCategoryImportPending()
                && cur3.isDiskMigrationPending());

        // v3 cur 覆盖导入：双标志皆关，不误刷新 .bak
        Vault cur4 = newVault();
        cur4.replaceWithVault(src);
        check("B-3R v3覆盖导入双标志皆关", !cur4.isCategoryImportPending()
                && !cur4.isDiskMigrationPending());

        // replaceWithData(null) 同口径：关门控、不动磁盘标志
        Vault cur5 = Vault.open(packPlain(v2Plain(), "老密码"), "老密码".toCharArray());
        cur5.replaceWithData(null);
        check("B-3R 空替换关门控磁盘标志留", !cur5.isCategoryImportPending()
                && cur5.isDiskMigrationPending());

        // .bak 刷新失败：主库落盘只关门控，磁盘标志留待重试；
        // 刷新成功后才全清
        cur.markMainPersistedAsV3();
        check("B-3R 刷新失败磁盘标志留待重试", !cur.isCategoryImportPending()
                && cur.isDiskMigrationPending());
        cur.markPersistedAsV3();
        check("B-3R 刷新成功双标志全清", !cur.isCategoryImportPending()
                && !cur.isDiskMigrationPending());
    }

    // ---------------- 1.8.2 边角（星N22/N25/T9）----------------

    static void test182Edges() throws Exception {
        System.out.println("== 1.8.2 边角 ==");
        // 星N22：空 id 条目读入补 UUID，不成影子
        com.kemi.vault.data.VaultData d = new com.kemi.vault.data.VaultData();
        Entry noId = mk("无号条目", NOW);
        noId.id = "";
        d.entries.add(noId);
        com.kemi.vault.data.VaultData back =
                com.kemi.vault.data.VaultData.deserialize(com.kemi.vault.data.VaultData.serialize(d));
        check("N22 空id读入补号", back.entries.size() == 1
                && back.entries.get(0).id != null
                && !back.entries.get(0).id.isEmpty());
        // 星N25：搜索缓存可清、预拆词 AND
        Entry e = mk("GitHub 账号", NOW);
        e.username = "octocat";
        check("N25 预拆词命中", e.matchesWords(Entry.splitQuery("github octo")));
        check("N25 预拆词不命中", !e.matchesWords(Entry.splitQuery("github gitlab")));
        e.searchHaystack();
        e.clearSearchCache();
        check("N25 清缓存后仍可搜", e.matchesQuery("octocat"));
    }

    // ---------------- 1.8.8 功能修复批（C线）----------------

    static void test188FuncFix() throws Exception {
        System.out.println("== 1.8.8 覆盖墓碑/合并尾部/版本错误 ==");

        // 覆盖导入旧备份不复活已彻底删除条目
        Entry keep = mk("Keep188", NOW - 1000);
        Entry dead = mk("Dead188", NOW - 1000);
        Vault cur = vaultWith(dataOf(keep, dead));
        VaultData oldBackup = cur.dataSnapshot();
        cur.delete(dead.id);
        cur.permanentlyDelete(dead.id);
        check("188 彻底删除后条目不在", cur.findById(dead.id) == null
                && cur.tombstoneFor(dead.id) != null);
        cur.replaceWithData(oldBackup);
        check("188 覆盖旧备份已删不复活", cur.findById(dead.id) == null
                && cur.findById(keep.id) != null);
        check("188 覆盖后本地墓碑保留", cur.tombstoneFor(dead.id) != null);

        // 导入条目比本地删除新：条目赢
        Entry revived = mk("Dead188", NOW + 60_000);
        revived.id = dead.id;
        VaultData newer = dataOf(revived);
        cur.replaceWithData(newer);
        check("188 覆盖时更新条目赢墓碑", cur.findById(dead.id) != null);

        // 合并导入保留库级 unknownTail（目标为空）
        Vault dst = newVault();
        VaultData in = dataOf(mk("TailIn", NOW));
        in.unknownTail = new byte[]{7, 7, 7};
        dst.mergeData(in);
        check("188 合并保留库级未知尾部", Arrays.equals(
                dst.dataSnapshot().unknownTail, new byte[]{7, 7, 7}));
        // 两边都有且不同：保留本地并标注
        VaultData in2 = dataOf(mk("TailIn2", NOW));
        in2.unknownTail = new byte[]{8, 8};
        Vault.MergeResult mr = dst.mergeData(in2);
        check("188 合并尾部冲突保留本地并标注",
                Arrays.equals(dst.dataSnapshot().unknownTail,
                        new byte[]{7, 7, 7})
                        && mr.unknownTailKeptLocal
                        && mr.describe().contains("保留本机"));

        // 同 id 分类合并更新未知尾部
        Vault dst2 = newVault();
        Category cat = dst2.addCategory("尾部分类");
        VaultData in3 = new VaultData();
        Category sameCat = cat.copy();
        sameCat.unknownTail = new byte[]{5, 6};
        in3.categories.add(sameCat);
        dst2.mergeData(in3);
        check("188 同id分类合并更新尾部", Arrays.equals(
                dst2.categoryById(cat.id).unknownTail, new byte[]{5, 6}));

        // 墓碑等时刻合并更新尾部
        Vault dst3 = vaultWith(dataOf(mk("TombTail", NOW)));
        VaultData in4 = new VaultData();
        in4.categories.addAll(Category.builtins());
        Tombstone t1 = new Tombstone("tomb-x", NOW);
        t1.unknownTail = new byte[]{1};
        in4.tombstones.add(t1);
        dst3.mergeData(in4);
        VaultData in5 = new VaultData();
        in5.categories.addAll(Category.builtins());
        Tombstone t2 = new Tombstone("tomb-x", NOW);
        t2.unknownTail = new byte[]{2, 3};
        in5.tombstones.add(t2);
        dst3.mergeData(in5);
        check("188 墓碑等时刻更新尾部", Arrays.equals(
                dst3.tombstoneFor("tomb-x").unknownTail, new byte[]{2, 3}));

        // 版本太新错误可识别（UI 据此报请升级不吞成损坏）
        boolean versionRecognized = false;
        try {
            VaultData.deserialize(new byte[]{0, 0, 0, 4, 0, 0, 0, 0});
        } catch (IllegalArgumentException ex) {
            versionRecognized = VaultData.isUnsupportedVersion(ex)
                    && ex.getMessage().contains("请升级");
        }
        check("188 版本不支持错误可识别带请升级", versionRecognized);
        check("188 普通损坏不误判版本", !VaultData.isUnsupportedVersion(
                new IllegalArgumentException("文件可能损坏")));
    }
}
