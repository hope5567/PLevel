package cn.vos.plevel.config;

import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.event.entity.CreatureSpawnEvent;

import java.util.EnumSet;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ThreadLocalRandom;
import java.util.logging.Logger;
import java.util.random.RandomGenerator;

/**
 * 怪物等级配置。
 *
 * 等级区间用两条表达式描述，变量只有 world_level —— 怪物自己的等级还没算出来，
 * 让公式引用 level 没有意义。默认让世界等级 0 时出 1~8 级怪，
 * 世界等级 4（满级 20 级玩家、每 5 级一档）时出 17~48 级怪。
 *
 * 属性缩放沿用「线性放大 + 上限」：每升一级，在基础值上叠加 perLevel 倍，
 * 到 maxMultiplier 封顶。用 getDefaultValue 取原版基础值，
 * 因此不会被其他插件先改过的数值污染。
 */
public final class MobLevelSettings {

    /** 单条属性的缩放规则。 */
    public record Scaling(String path, double perLevel, double maxMultiplier) {
        public boolean active() {
            return perLevel > 0 && maxMultiplier > 1.0;
        }
    }

    public final boolean enabled;
    public final Expression minFormula;
    public final Expression maxFormula;
    public final boolean skipCustomNamed;
    public final Set<CreatureSpawnEvent.SpawnReason> skipSpawnReasons;
    public final boolean nametagEnabled;
    public final String nametagFormat;
    public final boolean nametagAlwaysShow;
    public final Scaling maxHealth;
    public final Scaling attackDamage;
    public final Scaling armor;
    public final boolean xpScaling;
    public final double xpPerLevel;
    public final double xpMaxMultiplier;
    /** 打开后每次生成都往控制台写一行判定过程，排查「为什么这只怪没等级」用。 */
    public final boolean debug;
    /** 区块加载时给还没定级的怪补一次（移植自 LevelledMobs 的 ChunkLoadListener）。 */
    public final boolean levelOnChunkLoad;
    /** 玩家攻击时兜底补定级，覆盖那些绕过生成事件的怪。 */
    public final boolean levelOnDamage;
    /** 区块加载补定级每 tick 最多处理几只，防止传送时一次涌入上千实体卡服。 */
    public final int chunkLoadBatch;

    private MobLevelSettings(boolean enabled, Expression minFormula, Expression maxFormula,
                             boolean skipCustomNamed, Set<CreatureSpawnEvent.SpawnReason> skipSpawnReasons,
                             boolean nametagEnabled, String nametagFormat, boolean nametagAlwaysShow,
                             Scaling maxHealth, Scaling attackDamage, Scaling armor,
                             boolean xpScaling, double xpPerLevel, double xpMaxMultiplier,
                             boolean debug, boolean levelOnChunkLoad, boolean levelOnDamage,
                             int chunkLoadBatch) {
        this.enabled = enabled;
        this.minFormula = minFormula;
        this.maxFormula = maxFormula;
        this.skipCustomNamed = skipCustomNamed;
        this.skipSpawnReasons = skipSpawnReasons;
        this.nametagEnabled = nametagEnabled;
        this.nametagFormat = nametagFormat;
        this.nametagAlwaysShow = nametagAlwaysShow;
        this.maxHealth = maxHealth;
        this.attackDamage = attackDamage;
        this.armor = armor;
        this.xpScaling = xpScaling;
        this.xpPerLevel = xpPerLevel;
        this.xpMaxMultiplier = xpMaxMultiplier;
        this.debug = debug;
        this.levelOnChunkLoad = levelOnChunkLoad;
        this.levelOnDamage = levelOnDamage;
        this.chunkLoadBatch = chunkLoadBatch;
    }

    public static MobLevelSettings disabled() {
        return new MobLevelSettings(false,
                safe("1 + 4 * world_level", "1"),
                safe("8 + 10 * world_level", "8"),
                true, Set.of(),
                false, "<gray>Lv.%level%</gray>", false,
                new Scaling("off", 0, 1), new Scaling("off", 0, 1), new Scaling("off", 0, 1),
                false, 0, 1, false, false, false, 32);
    }

    public static MobLevelSettings load(FileConfiguration c, Logger log) {
        boolean enabled = c.getBoolean("mob-level.enabled", true);

        Expression min = parseFormula(c.getString("mob-level.min-formula", "1 + 4 * world_level"),
                "1 + 4 * world_level", "mob-level.min-formula", log);
        Expression max = parseFormula(c.getString("mob-level.max-formula", "8 + 10 * world_level"),
                "8 + 10 * world_level", "mob-level.max-formula", log);

        // 默认 false：原版怪必须能定级。装了 MythicMobs / CraftEngine 这类
        // 自带命名与属性体系的插件时，建议在配置里改回 true
        boolean skipCustomNamed = c.getBoolean("mob-level.skip-custom-named", false);
        Set<CreatureSpawnEvent.SpawnReason> skipReasons = EnumSet.noneOf(CreatureSpawnEvent.SpawnReason.class);
        for (String raw : c.getStringList("mob-level.skip-spawn-reasons")) {
            try {
                skipReasons.add(CreatureSpawnEvent.SpawnReason.valueOf(raw.trim().toUpperCase(Locale.ROOT)));
            } catch (IllegalArgumentException e) {
                log.warning("mob-level.skip-spawn-reasons 中存在未知的生成原因，已忽略: " + raw);
            }
        }

        boolean nametag = c.getBoolean("mob-level.nametag.enabled", true);
        String format = c.getString("mob-level.nametag.format",
                "<dark_gray>[<yellow>Lv.%level%</yellow>]</dark_gray> <white>%name%</white>");
        boolean alwaysShow = c.getBoolean("mob-level.nametag.always-show", true);

        Scaling hp = loadScaling(c, "mob-level.attributes.max-health", 0.08, 8.0);
        Scaling atk = loadScaling(c, "mob-level.attributes.attack-damage", 0.06, 5.0);
        Scaling armor = loadScaling(c, "mob-level.attributes.armor", 0.03, 4.0);

        boolean xpScaling = c.getBoolean("mob-level.xp-scaling.enabled", true);
        double xpPerLevel = Math.max(0.0, c.getDouble("mob-level.xp-scaling.per-level", 0.10));
        double xpMax = Math.max(1.0, c.getDouble("mob-level.xp-scaling.max-multiplier", 5.0));

        boolean debug = c.getBoolean("mob-level.debug", false);
        boolean chunkLoad = c.getBoolean("mob-level.level-on-chunk-load", true);
        boolean onDamage = c.getBoolean("mob-level.level-on-damage", true);
        int batch = Math.max(1, Math.min(256, c.getInt("mob-level.chunk-load-batch", 32)));

        return new MobLevelSettings(enabled, min, max, skipCustomNamed, skipReasons,
                nametag, format, alwaysShow, hp, atk, armor, xpScaling, xpPerLevel, xpMax,
                debug, chunkLoad, onDamage, batch);
    }

    private static Scaling loadScaling(FileConfiguration c, String path, double defPerLevel, double defMax) {
        ConfigurationSection sec = c.getConfigurationSection(path);
        if (sec == null) {
            return new Scaling(path, defPerLevel, defMax);
        }
        double perLevel = Math.max(0.0, sec.getDouble("per-level", defPerLevel));
        double maxMul = Math.max(1.0, sec.getDouble("max-multiplier", defMax));
        return new Scaling(path, perLevel, maxMul);
    }

    private static Expression parseFormula(String raw, String fallback, String what, Logger log) {
        try {
            Expression expr = new Expression(raw == null || raw.isBlank() ? fallback : raw);
            expr.eval(0, 0);
            return expr;
        } catch (RuntimeException e) {
            log.warning(what + " 无效（" + raw + "），改用 " + fallback + "：" + e.getMessage());
            return safe(fallback, "1");
        }
    }

    private static Expression safe(String formula, String def) {
        try {
            return new Expression(formula);
        } catch (RuntimeException e) {
            return new Expression(def);
        }
    }

    /** 该世界等级下的最低怪物等级。 */
    public int minLevel(int worldLevel) {
        return bound(minFormula, worldLevel, 1);
    }

    /** 该世界等级下的最高怪物等级。 */
    public int maxLevel(int worldLevel) {
        int lo = minLevel(worldLevel);
        return Math.max(lo, bound(maxFormula, worldLevel, lo));
    }

    private static int bound(Expression expr, int worldLevel, int fallback) {
        try {
            double raw = expr.eval(0, worldLevel);
            if (Double.isNaN(raw) || Double.isInfinite(raw)) {
                return fallback;
            }
            return Math.max(1, (int) Math.round(raw));
        } catch (RuntimeException e) {
            return fallback;
        }
    }

    /** 在区间内随机取一个等级。 */
    public int rollLevel(int worldLevel) {
        return rollLevel(worldLevel, ThreadLocalRandom.current());
    }

    /** 可注入随机源的重载，便于离线验证与将来做确定化测试。 */
    public int rollLevel(int worldLevel, RandomGenerator random) {
        int lo = minLevel(worldLevel);
        int hi = maxLevel(worldLevel);
        if (hi <= lo) {
            return lo;
        }
        return lo + random.nextInt(hi - lo + 1);
    }

    /**
     * 按等级放大一条基础属性值。
     *
     * 公式是 base * min(1 + (level-1)*perLevel, maxMultiplier)，即线性叠加后封顶，
     * 和 LevelledMobs 的「满级达到指定倍率」思路一致，但换成每级增量更好调。
     */
    public static double scale(double base, int level, Scaling cfg) {
        if (base <= 0 || cfg == null || !cfg.active() || level <= 1) {
            return base;
        }
        double factor = Math.min(cfg.maxMultiplier(), 1.0 + (level - 1) * cfg.perLevel());
        return base * factor;
    }

    /** 击杀经验倍率。1.0 表示按原有配置发。 */
    public double xpMultiplier(int level) {
        if (!xpScaling || level <= 1) {
            return 1.0;
        }
        return Math.min(xpMaxMultiplier, 1.0 + (level - 1) * xpPerLevel);
    }
}
