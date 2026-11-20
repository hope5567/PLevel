package cn.vos.plevel.config;

import org.bukkit.configuration.file.FileConfiguration;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.logging.Logger;

/**
 * 世界等级配置。
 *
 * 世界等级是「整个服务器一份」的难度刻度，对应原神里随冒险等阶提升的世界等级：
 * 玩家整体越强，世界等级越高，野外怪物的等级区间也越高。
 *
 * 等级映射用**阈值表**而不是除法。原神的表不是等距的，本服又改成每 10 级一档，
 * 两种都不能用「玩家等级 ÷ 每档级数」去算 —— 除法算不出「0 级也算第一档」，
 * 也处理不了第一档门槛与档距不一致的情况。
 *
 * 世界等级的编号从 {@code base} 起：base=1 时第一档叫 WL1，base=0 时叫 WL0。
 * 小宝的服按 1 编号，原神按 0 编号，靠这个开关切换，不用改代码。
 *
 * 它是单调的 —— 默认只升不降。玩家数量波动不该让已经打惯的怪突然变弱，
 * 那会让上次费力清掉的营地变得毫无意义。
 */
public final class WorldLevelSettings {

    public enum Mode { AUTO, MANUAL }

    public enum Source { MEDIAN, AVERAGE, MAX }

    /** 默认表：每 10 级一档，铺满 0~100。索引 0 对应 base 那一档。 */
    private static final List<Integer> DEFAULT_THRESHOLDS =
            List.of(0, 10, 20, 30, 40, 50, 60, 70, 80, 90);

    public final boolean enabled;
    public final Mode mode;
    public final int manualLevel;
    public final Source source;
    /** 世界等级起始编号：1 表示第一档叫 WL1，0 表示 WL0。 */
    public final int base;
    /** 每档的最低玩家等级门槛，索引 0 对应 base 那一档。 */
    public final List<Integer> thresholds;
    /** 世界等级上限，等于 base + 表长 - 1。 */
    public final int max;
    public final boolean allowDowngrade;
    public final int recalcSeconds;
    /** 在线玩家少于此数时不重算，避免一两个人上线就把刻度拉走。 */
    public final int minSamples;

    private WorldLevelSettings(boolean enabled, Mode mode, int manualLevel, Source source,
                               int base, List<Integer> thresholds, boolean allowDowngrade,
                               int recalcSeconds, int minSamples) {
        this.enabled = enabled;
        this.mode = mode;
        this.manualLevel = manualLevel;
        this.source = source;
        this.base = Math.max(0, base);
        this.thresholds = List.copyOf(thresholds);
        this.max = this.base + Math.max(0, thresholds.size() - 1);
        this.allowDowngrade = allowDowngrade;
        this.recalcSeconds = recalcSeconds;
        this.minSamples = minSamples;
    }

    public static WorldLevelSettings disabled() {
        return new WorldLevelSettings(false, Mode.AUTO, 1, Source.MEDIAN,
                1, DEFAULT_THRESHOLDS, false, 300, 1);
    }

    public static WorldLevelSettings load(FileConfiguration c, Logger log) {
        boolean enabled = c.getBoolean("world-level.enabled", true);
        Mode mode = parseMode(c.getString("world-level.mode", "auto"), log);
        Source source = parseSource(c.getString("world-level.source", "median"), log);

        int base = Math.max(0, c.getInt("world-level.base", 1));
        List<Integer> thresholds = readThresholds(c, log);

        int maxTier = base + thresholds.size() - 1;
        int manual = Math.max(base, c.getInt("world-level.manual-level", base));
        if (manual > maxTier) {
            log.warning("world-level.manual-level(" + manual + ") 超过阈值表上限(" + maxTier + ")，将按上限处理");
            manual = maxTier;
        }

        boolean downgrade = c.getBoolean("world-level.allow-downgrade", false);
        int recalc = Math.max(30, c.getInt("world-level.recalc-interval-seconds", 300));
        int minSamples = Math.max(1, c.getInt("world-level.min-samples", 1));

        return new WorldLevelSettings(enabled, mode, manual, source, base, thresholds,
                downgrade, recalc, minSamples);
    }

    /**
     * 读阈值表并做基本校验：必须从 0 起步、必须单调不减。
     * 配错了自动修正并给出提示，不让一个手滑把整套刻度算歪。
     */
    private static List<Integer> readThresholds(FileConfiguration c, Logger log) {
        List<Integer> raw = new ArrayList<>();
        for (int value : c.getIntegerList("world-level.thresholds")) {
            raw.add(Math.max(0, value));
        }
        if (raw.size() < 2) {
            if (!raw.isEmpty()) {
                log.warning("world-level.thresholds 至少要有两个档位，已改用默认表");
            }
            return DEFAULT_THRESHOLDS;
        }

        if (raw.get(0) != 0) {
            log.warning("world-level.thresholds 第一项应为 0（第一档无门槛），已修正");
            raw.set(0, 0);
        }
        for (int i = 1; i < raw.size(); i++) {
            if (raw.get(i) < raw.get(i - 1)) {
                log.warning("world-level.thresholds 第 " + i + " 项小于前一项，已按单调不减修正");
                raw.set(i, raw.get(i - 1));
            }
        }
        return raw;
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
     * 由玩家等级查表得到世界等级：取「门槛不超过该等级」的最高一档，再加上 base。
     *
     * 例（默认表、base=1）：0~9 级 → WL1，10~19 级 → WL2，20~29 级 → WL3。
     */
    public int tierOf(double playerLevel) {
        int index = 0;
        for (int i = 0; i < thresholds.size(); i++) {
            if (playerLevel >= thresholds.get(i)) {
                index = i;
            } else {
                break;
            }
        }
        return Math.min(base + index, max);
    }

    /**
     * 在给定的玩家等级上限下，实际能到达的最高世界等级。
     *
     * 用于启动时提醒：阈值表铺到 90 级、而玩家上限只有 30 时，
     * WL5 以上永远到不了，配了也是摆设。
     */
    public int reachableMax(int playerMaxLevel) {
        int index = 0;
        for (int i = 0; i < thresholds.size(); i++) {
            if (thresholds.get(i) <= playerMaxLevel) {
                index = i;
            }
        }
        return Math.min(base + index, max);
    }
}
