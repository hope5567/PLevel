package cn.vos.plevel.config;

import org.bukkit.configuration.file.FileConfiguration;

import java.util.Locale;
import java.util.logging.Logger;

/**
 * 世界等级配置。
 *
 * 世界等级是「整个服务器一份」的难度刻度，对应原神里随冒险等阶提升的世界等级：
 * 玩家整体越强，世界等级越高，野外怪物的等级区间也越高。
 *
 * 它是单调的 —— 默认只升不降。玩家数量波动不该让已经打惯的怪突然变弱，
 * 那会让上次费力清掉的营地变得毫无意义。
 */
public final class WorldLevelSettings {

    public enum Mode { AUTO, MANUAL }

    public enum Source { MEDIAN, AVERAGE, MAX }

    public final boolean enabled;
    public final Mode mode;
    public final int manualLevel;
    public final Source source;
    public final int max;
    /** 玩家等级每涨这么多级，世界等级提升一级。 */
    public final int levelsPerTier;
    public final boolean allowDowngrade;
    public final int recalcSeconds;
    /** 在线玩家少于此数时不重算，避免一两个人上线就把刻度拉走。 */
    public final int minSamples;

    private WorldLevelSettings(boolean enabled, Mode mode, int manualLevel, Source source, int max,
                               int levelsPerTier, boolean allowDowngrade, int recalcSeconds,
                               int minSamples) {
        this.enabled = enabled;
        this.mode = mode;
        this.manualLevel = manualLevel;
        this.source = source;
        this.max = max;
        this.levelsPerTier = levelsPerTier;
        this.allowDowngrade = allowDowngrade;
        this.recalcSeconds = recalcSeconds;
        this.minSamples = minSamples;
    }

    public static WorldLevelSettings disabled() {
        return new WorldLevelSettings(false, Mode.AUTO, 0, Source.MEDIAN, 4, 5, false, 300, 1);
    }

    public static WorldLevelSettings load(FileConfiguration c, Logger log) {
        boolean enabled = c.getBoolean("world-level.enabled", true);
        Mode mode = parseMode(c.getString("world-level.mode", "auto"), log);
        int manual = Math.max(0, c.getInt("world-level.manual-level", 0));
        Source source = parseSource(c.getString("world-level.source", "median"), log);

        int max = Math.max(0, c.getInt("world-level.max", 4));
        int perTier = Math.max(1, c.getInt("world-level.levels-per-tier", 5));
        boolean downgrade = c.getBoolean("world-level.allow-downgrade", false);
        int recalc = Math.max(30, c.getInt("world-level.recalc-interval-seconds", 300));
        int minSamples = Math.max(1, c.getInt("world-level.min-samples", 1));

        if (manual > max) {
            log.warning("world-level.manual-level(" + manual + ") 超过上限(" + max + ")，将按上限处理");
        }
        return new WorldLevelSettings(enabled, mode, Math.min(manual, max), source, max,
                perTier, downgrade, recalc, minSamples);
    }

    private static Mode parseMode(String raw, Logger log) {
        try {
            return Mode.valueOf(raw == null ? "AUTO" : raw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            log.warning("未知的 world-level.mode: " + raw + "，回退到 auto");
            return Mode.AUTO;
        }
    }

    private static Source parseSource(String raw, Logger log) {
        try {
            return Source.valueOf(raw == null ? "MEDIAN" : raw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            log.warning("未知的 world-level.source: " + raw + "，回退到 median");
            return Source.MEDIAN;
        }
    }

    /**
     * 由玩家等级统计值推导世界等级。
     *
     * 用除法而不是查表，是为了让「玩家等级上限」和「世界等级上限」两个数字
     * 各自独立可调 —— 改 max-level 时世界等级会自动跟着伸缩。
     */
    public int tierOf(double playerLevel) {
        int tier = (int) Math.floor(playerLevel / levelsPerTier);
        return Math.max(0, Math.min(max, tier));
    }
}
