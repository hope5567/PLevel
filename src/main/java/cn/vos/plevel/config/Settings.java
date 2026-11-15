package cn.vos.plevel.config;

import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.entity.EntityType;
import org.bukkit.event.entity.CreatureSpawnEvent;

import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.logging.Logger;

/**
 * config.yml 的不可变映射。所有数值都在这里解析并校验，
 * 业务代码只读字段，不再碰 FileConfiguration。
 */
public final class Settings {

    // settings
    public final int startLevel;
    public final int maxLevel;
    public final boolean carryOver;
    public final boolean keepXpAtMax;
    public final long maxXpPerCall;

    // 曲线
    public final XpCurve curve;

    // 属性
    public final boolean attrEnabled;
    public final boolean healOnLevelUp;
    public final double hpPerLevel;
    public final double atkPerLevel;
    public final Map<Integer, double[]> overrides;
    public final double clampHp;
    public final double clampAtk;

    // 解锁
    public final List<UnlockRule> unlocks;

    // 击杀经验
    public final boolean killXpEnabled;
    public final long defaultKillXp;
    public final Map<EntityType, Long> mobXp;
    public final Map<String, Long> customXp;
    public final boolean pdcEnabled;
    public final String pdcXpKey;
    public final String pdcMobIdKey;
    public final boolean craftEngineEnabled;
    public final String craftEnginePrefix;
    public final boolean mythicMobsEnabled;
    public final String mythicMobsPrefix;
    public final boolean nameMatchEnabled;
    public final Map<String, Long> nameXp;

    // 防刷
    public final Set<CreatureSpawnEvent.SpawnReason> ignoreSpawnReasons;
    public final int dedupeWindowSeconds;
    public final long maxXpPerMinute;
    public final int sameMobWindowSeconds;
    public final int sameMobMaxKills;
    public final int afkSeconds;
    public final boolean requireAuthenticated;

    // 存储
    public final String storageType;
    public final String sqliteFile;
    public final boolean fallbackToYaml;
    public final String yamlFolder;
    public final int flushIntervalSeconds;
    public final boolean saveOnQuit;

    public final Map<String, String> messages;

    private Settings(Builder b) {
        this.startLevel = b.startLevel;
        this.maxLevel = b.maxLevel;
        this.carryOver = b.carryOver;
        this.keepXpAtMax = b.keepXpAtMax;
        this.maxXpPerCall = b.maxXpPerCall;
        this.curve = b.curve;
        this.attrEnabled = b.attrEnabled;
        this.healOnLevelUp = b.healOnLevelUp;
        this.hpPerLevel = b.hpPerLevel;
        this.atkPerLevel = b.atkPerLevel;
        this.overrides = Collections.unmodifiableMap(b.overrides);
        this.clampHp = b.clampHp;
        this.clampAtk = b.clampAtk;
        this.unlocks = List.copyOf(b.unlocks);
        this.killXpEnabled = b.killXpEnabled;
        this.defaultKillXp = b.defaultKillXp;
        this.mobXp = Collections.unmodifiableMap(b.mobXp);
        this.customXp = Collections.unmodifiableMap(b.customXp);
        this.pdcEnabled = b.pdcEnabled;
        this.pdcXpKey = b.pdcXpKey;
        this.pdcMobIdKey = b.pdcMobIdKey;
        this.craftEngineEnabled = b.craftEngineEnabled;
        this.craftEnginePrefix = b.craftEnginePrefix;
        this.mythicMobsEnabled = b.mythicMobsEnabled;
        this.mythicMobsPrefix = b.mythicMobsPrefix;
        this.nameMatchEnabled = b.nameMatchEnabled;
        this.nameXp = Collections.unmodifiableMap(b.nameXp);
        this.ignoreSpawnReasons = Collections.unmodifiableSet(b.ignoreSpawnReasons);
        this.dedupeWindowSeconds = b.dedupeWindowSeconds;
        this.maxXpPerMinute = b.maxXpPerMinute;
        this.sameMobWindowSeconds = b.sameMobWindowSeconds;
        this.sameMobMaxKills = b.sameMobMaxKills;
        this.afkSeconds = b.afkSeconds;
        this.requireAuthenticated = b.requireAuthenticated;
        this.storageType = b.storageType;
        this.sqliteFile = b.sqliteFile;
        this.fallbackToYaml = b.fallbackToYaml;
        this.yamlFolder = b.yamlFolder;
        this.flushIntervalSeconds = b.flushIntervalSeconds;
        this.saveOnQuit = b.saveOnQuit;
        this.messages = Collections.unmodifiableMap(b.messages);
    }

    /** 某等级的生命加成总量（绝对值，不是增量）。 */
    public double healthBonus(int level) {
        return bonus(level, 0, hpPerLevel, clampHp);
    }

    /** 某等级的攻击加成总量。 */
    public double attackBonus(int level) {
        return bonus(level, 1, atkPerLevel, clampAtk);
    }

    private double bonus(int level, int idx, double perLevel, double clamp) {
        double[] ov = overrides.get(level);
        double raw = ov != null ? ov[idx] : perLevel * (level - startLevel);
        if (raw < 0) {
            return 0;
        }
        return Math.min(clamp, raw);
    }

    public String message(String key) {
        return messages.getOrDefault(key, "");
    }

    /** 从 FileConfiguration 构建。任何非法值都退回安全默认，不抛异常中断插件启用。 */
    public static Settings load(FileConfiguration c, Logger log) {
        Builder b = new Builder();

        int start = Math.max(0, c.getInt("settings.start-level", 1));
        int max = c.getInt("settings.max-level", 50);
        if (max <= start) {
            log.warning("settings.max-level(" + max + ") 不大于 start-level(" + start + ")，已修正为 start+1");
            max = start + 1;
        }
        b.startLevel = start;
        b.maxLevel = max;
        b.carryOver = c.getBoolean("settings.carry-over", true);
        b.keepXpAtMax = c.getBoolean("settings.keep-xp-at-max-level", true);
        b.maxXpPerCall = Math.max(0L, c.getLong("settings.max-xp-per-call", 100000L));

        b.curve = loadCurve(c, log);

        b.attrEnabled = c.getBoolean("attributes.enabled", true);
        b.healOnLevelUp = c.getBoolean("attributes.heal-on-levelup", true);
        b.hpPerLevel = c.getDouble("attributes.max-health.per-level", 2.0);
        b.atkPerLevel = c.getDouble("attributes.attack-damage.per-level", 0.5);
        b.clampHp = Math.max(1.0, c.getDouble("attributes.clamp.max-health", 1000.0));
        b.clampAtk = Math.max(1.0, c.getDouble("attributes.clamp.attack-damage", 2000.0));

        ConfigurationSection ovSec = c.getConfigurationSection("attributes.overrides");
        if (ovSec != null) {
            for (String key : ovSec.getKeys(false)) {
                Integer lv = parseInt(key, log, "attributes.overrides 键");
                if (lv == null) {
                    continue;
                }
                ConfigurationSection s = ovSec.getConfigurationSection(key);
                if (s == null) {
                    continue;
                }
                b.overrides.put(lv, new double[]{
                        s.getDouble("max-health", 0.0),
                        s.getDouble("attack-damage", 0.0)
                });
            }
        }

        b.unlocks.addAll(loadUnlocks(c, log));

        b.killXpEnabled = c.getBoolean("kill-xp.enabled", true);
        b.defaultKillXp = Math.max(0L, c.getLong("kill-xp.default-xp", 0L));
        loadMobTable(c, log, b);
        loadCustomTable(c, log, b);
        b.pdcEnabled = c.getBoolean("kill-xp.pdc.enabled", true);
        b.pdcXpKey = c.getString("kill-xp.pdc.xp-key", "xp");
        b.pdcMobIdKey = c.getString("kill-xp.pdc.mob-id-key", "mob-id");
        b.craftEngineEnabled = c.getBoolean("kill-xp.craftengine.enabled", true);
        b.craftEnginePrefix = c.getString("kill-xp.craftengine.prefix", "ce:");
        b.mythicMobsEnabled = c.getBoolean("kill-xp.mythicmobs.enabled", true);
        b.mythicMobsPrefix = c.getString("kill-xp.mythicmobs.prefix", "mm:");
        b.nameMatchEnabled = c.getBoolean("kill-xp.name-match.enabled", false);
        ConfigurationSection nameSec = c.getConfigurationSection("kill-xp.name-match.table");
        if (nameSec != null) {
            for (String key : nameSec.getKeys(false)) {
                b.nameXp.put(key, Math.max(0L, nameSec.getLong(key, 0L)));
            }
        }

        for (String raw : c.getStringList("anti-farm.ignore-spawn-reasons")) {
            try {
                b.ignoreSpawnReasons.add(CreatureSpawnEvent.SpawnReason.valueOf(raw.toUpperCase(Locale.ROOT)));
            } catch (IllegalArgumentException e) {
                log.warning("未知的生物生成原因，已忽略: " + raw);
            }
        }
        b.dedupeWindowSeconds = Math.max(0, c.getInt("anti-farm.dedupe-window-seconds", 120));
        b.maxXpPerMinute = Math.max(0L, c.getLong("anti-farm.max-xp-per-minute", 3000L));
        b.sameMobWindowSeconds = Math.max(0, c.getInt("anti-farm.same-mob-window-seconds", 60));
        b.sameMobMaxKills = Math.max(0, c.getInt("anti-farm.same-mob-max-kills", 40));
        b.afkSeconds = Math.max(0, c.getInt("anti-farm.afk-seconds", 180));
        b.requireAuthenticated = c.getBoolean("anti-farm.require-authenticated", true);

        String type = c.getString("storage.type", "sqlite");
        b.storageType = "yaml".equalsIgnoreCase(type) ? "yaml" : "sqlite";
        b.sqliteFile = c.getString("storage.sqlite.file", "plevel.db");
        b.fallbackToYaml = c.getBoolean("storage.sqlite.fallback-to-yaml", true);
        b.yamlFolder = c.getString("storage.yaml.folder", "data");
        b.flushIntervalSeconds = Math.max(5, c.getInt("storage.flush-interval-seconds", 30));
        b.saveOnQuit = c.getBoolean("storage.save-on-quit", true);

        ConfigurationSection msgSec = c.getConfigurationSection("messages");
        if (msgSec != null) {
            for (String key : msgSec.getKeys(false)) {
                b.messages.put(key, msgSec.getString(key, ""));
            }
        }

        return new Settings(b);
    }

    private static XpCurve.Mode parseMode(String raw, Logger log) {
        try {
            return XpCurve.Mode.valueOf(raw == null ? "FORMULA" : raw.toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            log.warning("未知的 xp-curve.mode: " + raw + "，回退到 formula");
            return XpCurve.Mode.FORMULA;
        }
    }

    private static XpCurve loadCurve(FileConfiguration c, Logger log) {
        XpCurve.Mode mode = parseMode(c.getString("xp-curve.mode", "formula"), log);

        String fallbackRaw = c.getString("xp-curve.fallback-formula",
                c.getString("xp-curve.formula", "60 * level"));
        Expression fallback;
        try {
            fallback = new Expression(fallbackRaw);
            fallback.eval(1);
        } catch (RuntimeException e) {
            log.warning("经验曲线兜底公式无效（" + fallbackRaw + "），改用 60 * level：" + e.getMessage());
            fallback = new Expression("60 * level");
        }

        Map<Integer, Long> table = new LinkedHashMap<>();
        ConfigurationSection tableSec = c.getConfigurationSection("xp-curve.table");
        if (tableSec != null) {
            for (String key : tableSec.getKeys(false)) {
                Integer lv = parseInt(key, log, "xp-curve.table 键");
                if (lv != null) {
                    table.put(lv, Math.max(1L, tableSec.getLong(key, 1L)));
                }
            }
        }

        List<XpCurve.Segment> segments = new ArrayList<>();
        List<Map<?, ?>> rawSegments = c.getMapList("xp-curve.segments");
        for (Map<?, ?> raw : rawSegments) {
            Object rangeObj = raw.get("range");
            Object formulaObj = raw.get("formula");
            if (rangeObj == null || formulaObj == null) {
                log.warning("xp-curve.segments 中存在缺少 range 或 formula 的条目，已跳过");
                continue;
            }
            String range = String.valueOf(rangeObj).trim();
            String[] parts = range.split("-");
            if (parts.length != 2) {
                log.warning("xp-curve.segments 的 range 格式应为 \"起始-结束\"，已跳过：" + range);
                continue;
            }
            try {
                int lo = Integer.parseInt(parts[0].trim());
                int hi = Integer.parseInt(parts[1].trim());
                Expression expr = new Expression(String.valueOf(formulaObj));
                expr.eval(lo);
                segments.add(new XpCurve.Segment(lo, hi, expr));
            } catch (RuntimeException e) {
                log.warning("xp-curve.segments 条目无效，已跳过：" + range + " / " + formulaObj + " -> " + e.getMessage());
            }
        }

        return new XpCurve(mode, fallback, table, segments);
    }

    private static List<UnlockRule> loadUnlocks(FileConfiguration c, Logger log) {
        List<UnlockRule> out = new ArrayList<>();
        ConfigurationSection sec = c.getConfigurationSection("unlocks");
        if (sec == null) {
            return out;
        }
        for (String key : sec.getKeys(false)) {
            Integer lv = parseInt(key, log, "unlocks 键");
            if (lv == null) {
                continue;
            }
            ConfigurationSection s = sec.getConfigurationSection(key);
            if (s == null) {
                continue;
            }
            out.add(new UnlockRule(
                    lv,
                    s.getBoolean("once", true),
                    s.getString("message", ""),
                    List.copyOf(s.getStringList("commands"))
            ));
        }
        out.sort((a, b) -> Integer.compare(a.level(), b.level()));
        return out;
    }

    private static void loadMobTable(FileConfiguration c, Logger log, Builder b) {
        ConfigurationSection sec = c.getConfigurationSection("kill-xp.mobs");
        if (sec == null) {
            return;
        }
        for (String key : sec.getKeys(false)) {
            try {
                EntityType type = EntityType.valueOf(key.toUpperCase(Locale.ROOT));
                b.mobXp.put(type, Math.max(0L, sec.getLong(key, 0L)));
            } catch (IllegalArgumentException e) {
                log.warning("kill-xp.mobs 中存在未知实体类型，已忽略: " + key);
            }
        }
    }

    private static void loadCustomTable(FileConfiguration c, Logger log, Builder b) {
        ConfigurationSection sec = c.getConfigurationSection("kill-xp.custom");
        if (sec == null) {
            return;
        }
        for (String key : sec.getKeys(false)) {
            b.customXp.put(key.toLowerCase(Locale.ROOT), Math.max(0L, sec.getLong(key, 0L)));
        }
    }

    private static Integer parseInt(String raw, Logger log, String what) {
        try {
            return Integer.parseInt(raw.trim());
        } catch (NumberFormatException e) {
            log.warning(what + " 不是整数，已跳过: " + raw);
            return null;
        }
    }

    private static final class Builder {
        int startLevel = 1;
        int maxLevel = 50;
        boolean carryOver = true;
        boolean keepXpAtMax = true;
        long maxXpPerCall = 100000L;
        XpCurve curve = new XpCurve(XpCurve.Mode.FORMULA, new Expression("60 * level"), Map.of(), List.of());
        boolean attrEnabled = true;
        boolean healOnLevelUp = true;
        double hpPerLevel = 2.0;
        double atkPerLevel = 0.5;
        final Map<Integer, double[]> overrides = new LinkedHashMap<>();
        double clampHp = 1000.0;
        double clampAtk = 2000.0;
        final List<UnlockRule> unlocks = new ArrayList<>();
        boolean killXpEnabled = true;
        long defaultKillXp = 0L;
        final Map<EntityType, Long> mobXp = new EnumMap<>(EntityType.class);
        final Map<String, Long> customXp = new LinkedHashMap<>();
        boolean pdcEnabled = true;
        String pdcXpKey = "xp";
        String pdcMobIdKey = "mob-id";
        boolean craftEngineEnabled = true;
        String craftEnginePrefix = "ce:";
        boolean mythicMobsEnabled = true;
        String mythicMobsPrefix = "mm:";
        boolean nameMatchEnabled = false;
        final Map<String, Long> nameXp = new LinkedHashMap<>();
        final Set<CreatureSpawnEvent.SpawnReason> ignoreSpawnReasons = EnumSet.noneOf(CreatureSpawnEvent.SpawnReason.class);
        int dedupeWindowSeconds = 120;
        long maxXpPerMinute = 3000L;
        int sameMobWindowSeconds = 60;
        int sameMobMaxKills = 40;
        int afkSeconds = 180;
        boolean requireAuthenticated = true;
        String storageType = "sqlite";
        String sqliteFile = "plevel.db";
        boolean fallbackToYaml = true;
        String yamlFolder = "data";
        int flushIntervalSeconds = 30;
        boolean saveOnQuit = true;
        final Map<String, String> messages = new LinkedHashMap<>();
    }
}
