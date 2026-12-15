package com.kemi.vault.crypto;

/**
 * 密码生成器。
 *
 * 宝宝的核心痛点是"密码太多记不住"，真正解法不是记，是让每个站一条
 * 独立随机、永不重复的密码，由程序生成、程序记住。
 */
public final class PasswordGenerator {

    public static final String LOWER = "abcdefghijklmnopqrstuvwxyz";
    public static final String UPPER = "ABCDEFGHIJKLMNOPQRSTUVWXYZ";
    public static final String DIGITS = "0123456789";
    /** 排除掉容易看错的字符（0O1lI），手抄时不容易出错 */
    public static final String SYMBOLS = "!@#$%^&*()-_=+[]{};:,.<>?";

    // 用于拒绝采样的偏移表，避免取模偏差
    private static final class RejectionSampler {
        private final java.security.SecureRandom rng = new java.security.SecureRandom();

        /** 从 [0, n) 均匀取一个整数，无取模偏差 */
        int nextInt(int n) {
            if (n <= 0) throw new IllegalArgumentException("n 必须为正");
            int bits, val;
            do {
                bits = rng.nextInt() >>> 1;
                val = bits % n;
            } while (bits - val + (n - 1) < 0);
            return val;
        }

        int nextIntInclusive(int boundInclusive) {
            return nextInt(boundInclusive + 1);
        }
    }

    private PasswordGenerator() {
    }

    /**
     * 生成密码。
     *
     * @param length     长度
     * @param useLower   含小写
     * @param useUpper   含大写
     * @param useDigits  含数字
     * @param useSymbols 含符号
     * @param avoidAmbiguous 排除容易看错的字符 0O1lI|`
     */
    public static String generate(int length, boolean useLower, boolean useUpper,
                                  boolean useDigits, boolean useSymbols,
                                  boolean avoidAmbiguous) {
        if (length < 4) length = 4;
        if (length > 256) length = 256;

        StringBuilder pool = new StringBuilder();
        if (useLower) pool.append(LOWER);
        if (useUpper) pool.append(UPPER);
        if (useDigits) pool.append(DIGITS);
        if (useSymbols) pool.append(SYMBOLS);
        if (pool.length() == 0) pool.append(LOWER).append(DIGITS);

        String charset = pool.toString();
        if (avoidAmbiguous) {
            String bad = "0O1lI|`";
            StringBuilder cleaned = new StringBuilder();
            for (int i = 0; i < charset.length(); i++) {
                char c = charset.charAt(i);
                if (bad.indexOf(c) < 0) cleaned.append(c);
            }
            if (cleaned.length() > 0) charset = cleaned.toString();
        }

        RejectionSampler rs = new RejectionSampler();
        char[] out = new char[length];

        // 先保证每一类被选中的字符至少出现一次，避免"勾了符号却一个符号都没有"
        int idx = 0;
        String[] required = new String[]{
            useLower ? filter(LOWER, avoidAmbiguous) : null,
            useUpper ? filter(UPPER, avoidAmbiguous) : null,
            useDigits ? filter(DIGITS, avoidAmbiguous) : null,
            useSymbols ? filter(SYMBOLS, avoidAmbiguous) : null,
        };
        for (String req : required) {
            if (req != null && req.length() > 0 && idx < length) {
                out[idx++] = req.charAt(rs.nextInt(req.length()));
            }
        }
        // 剩下的位置从全字符池里取
        while (idx < length) {
            out[idx++] = charset.charAt(rs.nextInt(charset.length()));
        }
        // 打乱顺序，不然"每类字符至少一个"会体现成开头的固定模式
        shuffle(out, rs);
        return new String(out);
    }

    private static String filter(String src, boolean avoidAmbiguous) {
        if (!avoidAmbiguous) return src;
        String bad = "0O1lI|`";
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < src.length(); i++) {
            char c = src.charAt(i);
            if (bad.indexOf(c) < 0) sb.append(c);
        }
        return sb.toString();
    }

    /** Fisher-Yates 洗牌 */
    private static void shuffle(char[] arr, RejectionSampler rs) {
        for (int i = arr.length - 1; i > 0; i--) {
            int j = rs.nextIntInclusive(i);
            char t = arr[i];
            arr[i] = arr[j];
            arr[j] = t;
        }
    }

    /**
     * 短语词表（512 词，1.8.9 扩充；原 48 词全保留）。
     * 每词真实熵 = log2(512) = 9 bit。默认 6 词约 54 bit
     * （不含偶尔追加的数字后缀），5 词 45 bit、7 词 63 bit。
     * 体积：整表存一根空格分隔字符串（约 3.6KB 字符），
     * 类加载时 split 一次；不用 512 个字符串常量，dex
     * 字符串池只多一根长串。词形全小写字母、3–10 字母，
     * 无重复（GenTest 断言唯一性/词形/数量）。
     */
    private static final String PASSPHRASE_WORDS_JOINED =
            "otter panda tiger zebra koala moose beaver camel "
            + "donkey eagle gecko heron iguana jaguar kiwi lemur "
            + "marmot narwhal ocelot puffin quokka raccoon serval tapir "
            + "urchin wombat alpaca bobcat cheetah dolphin elephant flamingo "
            + "gorilla hedgehog impala jackal kangaroo llama meerkat octopus "
            + "penguin quail rhino sparrow turtle vulture walrus badger "
            + "buffalo cobra coyote cricket cuckoo finch frog giraffe "
            + "goat hamster hare hippo horse hyena ibex jellyfish "
            + "acorn almond apricot aspen aster azalea bamboo banana "
            + "barley basil beech beet berry birch blackberry blueberry "
            + "bonsai buckeye buttercup cactus camellia carnation carrot cashew "
            + "cedar celery cherry chestnut cilantro cinnamon citrus clover "
            + "cocoa coconut coffee coriander corn cranberry crocus cucumber "
            + "currant cypress dahlia dandelion dill dogwood elder fennel "
            + "fern fig flax foxglove freesia gardenia garlic ginger "
            + "ginseng grape guava hawthorn hazel heather hibiscus hickory "
            + "amber bison cobalt daisy ember falcon glacier harbor "
            + "ivory jasper kettle lantern meadow nectar orbit pebble "
            + "quartz raven saffron thistle umber velvet walnut yonder "
            + "zephyr basalt cinder drifter echo fjord granite hollow "
            + "indigo juniper kestrel lumen marble nimbus opal prism "
            + "quiver rivet summit tundra uplift vortex willow xenon "
            + "canyon cavern cliff crater delta desert dune estuary "
            + "forest gorge island lagoon marsh oasis plateau prairie "
            + "anchor anvil apron arrow atlas basket beacon belt "
            + "blanket bookcase bottle bowl bracelet broom brush bucket "
            + "button cabinet cable cage calendar camera candle canoe "
            + "canvas carpet cart castle ladder latch leather lens "
            + "lever locket luggage magnet mallet map mask mast "
            + "medal mirror mitten mosaic needle notebook paddle panel "
            + "parcel pencil pendant pillow pitcher platter pocket quilt "
            + "ribbon saddle satchel scale scarf scissors scoop shovel "
            + "abbey alcove alley arcade arena atrium bakery balcony "
            + "barn basilica bazaar boulevard bridge bungalow cabin cafe "
            + "campus canal chapel citadel city cloister cottage courtyard "
            + "cove depot district dock dome dungeon embassy estate "
            + "factory farm ferry fortress fountain gallery garden gate "
            + "gazebo granary haven highway hostel hotel house hut "
            + "inn jetty kiosk kitchen laboratory library lighthouse lodge "
            + "mansion market mill monastery monument motel office palace "
            + "agate alabaster alloy aluminum amethyst aquamarine ash asphalt "
            + "azurite bauxite beeswax beryl bitumen bone brass brick "
            + "bronze burlap calcite carbon cardboard cashmere cement ceramic "
            + "chalk charcoal chenille chiffon chrome clay cloth concrete "
            + "copper coral cork cotton crystal damask denim diamond "
            + "ebony emerald enamel felt flannel flint foam garnet "
            + "glass gold graphite gravel gypsum hemp horn iron "
            + "jade jet jute lace lacquer lapis latex lead "
            + "aurora blizzard breeze cirrus cloud comet corona cyclone "
            + "dawn daylight drizzle dusk eclipse equinox fog frost "
            + "galaxy gale glimmer hail halo haze horizon hurricane "
            + "lightning meteor mist monsoon moon moonbeam nebula noon "
            + "nova overcast planet polaris quasar rainbow ray shower "
            + "sky snow solstice star starlight storm stratus summer "
            + "sun sunbeam sunrise sunset tempest thunder twilight typhoon "
            + "umbra vapor waterspout weather whirlwind wind winter zenith "
            + "actor agent archer artist astronaut author banker beekeeper "
            + "botanist broker cadet carpenter caterer chemist coach collector "
            + "composer cook curator dancer deputy diplomat diver drummer "
            + "farmer fisherman foreman governor guard herder hunter inventor "
            + "judge knight lawyer machinist mayor messenger miner monarch "
            + "notary officer pastor pianist plumber porter professor ranger "
            + "reporter salesman sculptor sheriff smith soprano surgeon tailor "
            + "technician translator tutor vicar warden weaver yeoman zookeeper";
    private static final String[] PASSPHRASE_WORDS =
            PASSPHRASE_WORDS_JOINED.split(" ");
    private static final java.util.Set<String> PASSPHRASE_WORD_SET =
            new java.util.HashSet<>(java.util.Arrays.asList(PASSPHRASE_WORDS));

    /** 生成器短语默认词数：6 词 × 9 bit ≈ 54 bit（已存选项优先） */
    public static final int DEFAULT_PASSPHRASE_WORDS = 6;

    /** 短语词表大小（单测/强度估算共用一处事实源） */
    public static int passphraseWordCount() {
        return PASSPHRASE_WORDS.length;
    }

    /** 词表副本（单测验唯一性/词形；调用方改副本不污染原表） */
    public static String[] passphraseWords() {
        return PASSPHRASE_WORDS.clone();
    }

    /** 每词真实熵 bit = log2(词表大小) */
    public static double passphraseBitsPerWord() {
        return Math.log(PASSPHRASE_WORDS.length) / Math.log(2);
    }

    /** 生成密码短语：几个随机单词拼起来，好记但依然随机 */
    public static String generatePassphrase(int words, String separator) {
        String[] list = PASSPHRASE_WORDS;
        if (words < 2) words = 2;
        if (words > 32) words = 32;
        RejectionSampler rs = new RejectionSampler();
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < words; i++) {
            if (i > 0) sb.append(separator == null ? "" : separator);
            sb.append(list[rs.nextInt(list.length)]);
            // 每个词后面偶尔带个数字，增加熵
            if (rs.nextInt(3) == 0) sb.append(rs.nextInt(100));
        }
        return sb.toString();
    }

    /**
     * 粗估密码强度，返回 0~100。
     * 不是严格的熵计算，是给人看的参考值。
     */
    public static int strength(String password) {
        if (password == null || password.isEmpty()) return 0;
        int len = password.length();
        boolean hasLower = false, hasUpper = false, hasDigit = false, hasSymbol = false;
        for (int i = 0; i < len; i++) {
            char c = password.charAt(i);
            if (Character.isLowerCase(c)) hasLower = true;
            else if (Character.isUpperCase(c)) hasUpper = true;
            else if (Character.isDigit(c)) hasDigit = true;
            else hasSymbol = true;
        }
        int classes = 0;
        if (hasLower) classes++;
        if (hasUpper) classes++;
        if (hasDigit) classes++;
        if (hasSymbol) classes++;

        // 有效字符空间
        int space = 0;
        if (hasLower) space += 26;
        if (hasUpper) space += 26;
        if (hasDigit) space += 10;
        if (hasSymbol) space += 32;
        if (space == 0) return 0;

        double bits = len * (Math.log(space) / Math.log(2));
        // 星N23：重复/序列不能刷满。有效熵按「去重后字符数」与
        // 模式惩罚折算：aaaa…、abcabc…、1234…、qwerty… 这类
        // 长度再长也可预测，旧算法给满分会误导主密码把关。
        bits = Math.min(bits, effectiveBits(password, space));
        // 位数映射到 0~100，80 位就算很强
        int score = (int) Math.min(100, Math.round(bits / 80.0 * 100));

        // 明显弱点直接压低。短语例外：空格分隔的短语只有
        // 小写一类、词数少时总长也短，按字符口径压分会把
        // 54 bit 的 6 词短语压到 30 分，与真实熵不符；
        // 短语分已由 effectiveBits 按词表口径算过。
        if (!isPassphraseLike(password)) {
            if (len < 8) score = Math.min(score, 25);
            if (len < 12) score = Math.min(score, 60);
            if (classes == 1) score = Math.min(score, 30);
        }
        if (isCommonWeak(password)) score = Math.min(score, 10);
        return Math.max(0, Math.min(100, score));
    }

    /** 是否形如多词短语（3+ 字母词、分隔符 - _ 空格 .） */
    static boolean isPassphraseLike(String p) {
        if (p == null) return false;
        String[] words = p.split("[-_ .]+");
        if (words.length < 3) return false;
        for (String w : words) {
            if (!w.matches("[A-Za-z]{3,}[0-9]{0,2}")) return false;
        }
        return true;
    }

    /**
     * 有效熵估算（星N23）：基础熵扣掉重复字符、连续序列、
     * 键盘序列、整串周期重复的折扣。短语（多词）按词数估：
     * 表内词按词表真实熵 log2(512)=9 bit
     * （1.8.8 先按 48 词表真实熵纠虚高，1.8.9 扩到 512 词）；词尾 1-2 位数字是生成器
     * 追加的 0-99，按 log2(100) 计。分隔符固定不计熵。
     * 不按字符空间虚高、也不因只有小写被压死。
     */
    static double effectiveBits(String p, int space) {
        int len = p.length();
        double perChar = Math.log(Math.max(2, space)) / Math.log(2);
        // 短语：3 个以上字母词（分隔符 - _ 空格 .），词尾可带
        // 生成器追加的 1-2 位数字（amber42-falcon-…）。带数字
        // 的旧版落回字符熵估算同样虚高，一并按词表口径算。
        String[] words = p.split("[-_ .]+");
        int alphaWords = 0;
        int digitGroups = 0;
        for (String w : words) {
            if (w.matches("[A-Za-z]{3,}")) alphaWords++;
            else if (w.matches("[A-Za-z]{3,}[0-9]{1,2}")) {
                alphaWords++;
                digitGroups++;
            }
        }
        if (alphaWords >= 3 && alphaWords == words.length) {
            // 诚实口径（1.8.9）：只有真在 512 词表里的词才按
            // 每词 9 bit 计（生成器抽词的真实熵）；表外词是
            // 人自己想的词、分布远非均匀，保守按 4 bit/词，
            // 不拿词表熵给任意英文短语贴金。重复词打三五折。
            java.util.Set<String> seen = new java.util.HashSet<>();
            double bits = 0;
            double perWord = passphraseBitsPerWord();
            for (String w : words) {
                String base = w.replaceAll("[0-9]+$", "")
                        .toLowerCase(java.util.Locale.ROOT);
                double wordBits = PASSPHRASE_WORD_SET.contains(base)
                        ? perWord : 4.0;
                bits += seen.add(base) ? wordBits : wordBits * 0.35;
            }
            return bits + digitGroups * (Math.log(100) / Math.log(2));
        }
        java.util.Set<Character> uniq = new java.util.HashSet<>();
        for (int i = 0; i < len; i++) uniq.add(p.charAt(i));
        double bits = len * perChar;
        // 去重折扣：不同字符越少，每位信息越少
        double uniqRatio = uniq.size() / (double) Math.min(len, space);
        bits *= 0.35 + 0.65 * Math.min(1.0, uniqRatio * 1.6);
        // 同字符连排
        int run = 1;
        for (int i = 1; i < len; i++) {
            if (p.charAt(i) == p.charAt(i - 1)) { run++; bits -= perChar * 0.8; }
            else run = 1;
        }
        // 升/降序列与键盘行序列
        String low = p.toLowerCase(java.util.Locale.ROOT);
        String[] rows = {"0123456789", "abcdefghijklmnopqrstuvwxyz",
                "qwertyuiop", "asdfghjkl", "zxcvbnm"};
        for (int i = 0; i + 2 < len; i++) {
            String tri = low.substring(i, i + 3);
            for (String row : rows) {
                if (row.contains(tri)
                        || row.contains(new StringBuilder(tri).reverse().toString())) {
                    bits -= perChar * 1.2;
                    break;
                }
            }
        }
        // 整串小周期重复（abcabcabc / ababab）
        for (int period = 1; period <= len / 2; period++) {
            boolean rep = true;
            for (int i = period; i < len; i++) {
                if (p.charAt(i) != p.charAt(i - period)) { rep = false; break; }
            }
            if (rep) {
                bits = Math.min(bits, period * perChar + 4);
                break;
            }
        }
        return Math.max(0, bits);
    }

    /** 体检用：是否命中常见弱口令（只暴露判定，不暴露词表） */
    public static boolean isCommonWeakPassword(String p) {
        return p != null && isCommonWeak(p);
    }

    /** 极度常用的弱密码，命中就判死 */
    private static boolean isCommonWeak(String p) {
        String low = p.toLowerCase(java.util.Locale.ROOT);
        String[] bad = {
            "123456", "password", "12345678", "qwerty", "abc123", "111111",
            "123456789", "1234567890", "admin", "letmein", "welcome", "monkey",
            "888888", "666666", "000000", "1qaz2wsx", "qwe123", "aaa111",
            "123123", "11111111", "password1", "qwerty123", "abc1234",
            "iloveyou", "sunshine", "football", "baseball", "dragon",
            "master", "shadow", "superman", "trustno1", "starwars",
        };
        for (String b : bad) {
            if (low.equals(b) || low.startsWith(b)) return true;
        }
        return false;
    }

    // ---- 生成器滑条映射（纯函数，1.8.2 BLOCKING 补修）----
    // 长度 8-52 ↔ 滑条 0-44；词数 4-8 ↔ 滑条 0-44。
    // 已存长度必须往返不丢：initLen -> progress -> len == initLen
    // （钳制范围内），模式切换切回字符按已存长度恢复滑条。

    public static int clampGenLength(int len) {
        return Math.max(8, Math.min(52, len));
    }

    public static int genProgressForLength(int len) {
        return clampGenLength(len) - 8;
    }

    public static int genLengthForProgress(int progress) {
        return 8 + Math.max(0, Math.min(44, progress));
    }

    public static int clampGenWords(int words) {
        return Math.max(4, Math.min(8, words));
    }

    public static int genProgressForWords(int words) {
        return (clampGenWords(words) - 4) * 44 / 4;
    }

    public static int genWordsForProgress(int progress) {
        return 4 + Math.min(4, Math.max(0, progress) * 5 / 45);
    }
}
