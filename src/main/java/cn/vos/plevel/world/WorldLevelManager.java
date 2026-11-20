package cn.vos.plevel.world;

import cn.vos.plevel.config.MobLevelSettings;
import cn.vos.plevel.config.WorldLevelSettings;
import cn.vos.plevel.data.DataStore;
import cn.vos.plevel.level.LevelManager;
import cn.vos.plevel.util.Msg;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.logging.Logger;

/**
 * 世界等级：整个服务器一份的难度刻度。
 *
 * 对应原神里随冒险等阶提升的世界等级 —— 玩家整体越强，世界等级越高，
 * 野外怪物的等级区间也越高。它不是某个玩家的属性，所以不进 plevel_players，
 * 而是落在 plevel_meta 里，键固定为 {@value #META_KEY}。
 *
 * 单调性是刻意的：默认只升不降。在线人数和等级分布随时在变，
 * 如果每次都跟着算出来的目标值上下浮动，玩家会看到同一片营地的怪忽强忽弱，
 * 之前费力清掉的地方又变得轻松，等级的意义就没了。
 *
 * 因此只有两种情况会改这个值：目标值高于当前值（自然提升），
 * 或管理员显式 set（强制覆盖，允许下调）。
 */
public final class WorldLevelManager {

    /** plevel_meta 里的键名。 */
    private static final String META_KEY = "world-level";

    private final DataStore store;
    private final LevelManager levels;
    private final Msg msg;
    private final Logger log;
    private volatile WorldLevelSettings settings;
    private volatile int level;

    public WorldLevelManager(DataStore store, LevelManager levels, Msg msg, Logger log,
                             WorldLevelSettings settings) {
        this.store = store;
        this.levels = levels;
        this.msg = msg;
        this.log = log;
        this.settings = settings;
        this.level = loadPersisted();
    }

    /** 从 meta 读回上次的世界等级。读到脏数据就退回起始档，不让一个坏值卡住整个系统。 */
    private int loadPersisted() {
        String raw = store.meta(META_KEY);
        if (raw == null || raw.isBlank()) {
            return clamp(settings.manualLevel);
        }
        try {
            int parsed = Integer.parseInt(raw.trim());
            if (parsed < settings.base) {
                // 旧存档可能是 WL0 起步的编号，按当前 base 抬回合法范围
                return settings.base;
            }
            if (parsed > settings.max) {
                log.warning("存档世界等级(" + parsed + ") 超过当前配置上限(" + settings.max + ")，已按上限处理");
                return settings.max;
            }
            return parsed;
        } catch (NumberFormatException e) {
            log.warning("存档世界等级不是整数（" + raw + "），按起始档处理");
            return settings.base;
        }
    }

    private int clamp(int value) {
        return Math.max(settings.base, Math.min(settings.max, value));
    }

    public void settings(WorldLevelSettings settings) {
        this.settings = settings;
    }

    public WorldLevelSettings settings() {
        return settings;
    }

    public int level() {
        return level;
    }

    /** 当前世界等级对应的怪物等级下限。 */
    public int mobMinLevel() {
        MobLevelSettings mob = levels.settings().mobLevel;
        return mob.minLevel(level);
    }

    /** 当前世界等级对应的怪物等级上限。 */
    public int mobMaxLevel() {
        MobLevelSettings mob = levels.settings().mobLevel;
        return mob.maxLevel(level);
    }

    /**
     * 按在线玩家等级统计重算世界等级。
     *
     * @return 是否发生了变化（提升或管理员允许的下降）
     */
    public boolean recalc() {
        WorldLevelSettings s = settings;
        if (!s.enabled || s.mode == WorldLevelSettings.Mode.MANUAL) {
            return false;
        }

        List<Player> online = new ArrayList<>(Bukkit.getOnlinePlayers());
        if (online.size() < s.minSamples) {
            // 人太少时统计没有代表性，保持原值
            return false;
        }

        double[] values = new double[online.size()];
        for (int i = 0; i < online.size(); i++) {
            values[i] = levels.levelOf(online.get(i));
        }

        double stat = switch (s.source) {
            case MEDIAN -> median(values);
            case AVERAGE -> average(values);
            case MAX -> Arrays.stream(values).max().orElse(0);
        };

        return apply(s.tierOf(stat), false);
    }

    /**
     * 管理员强制设置世界等级。
     *
     * 与 {@link #recalc()} 的区别：这里无视「只升不降」，因为管理员的意图
     * 就是要能把刻度调回去（换周目、赛季重置、误调后回滚）。
     */
    public int force(int target) {
        int clamped = Math.max(settings.base, Math.min(settings.max, target));
        apply(clamped, true);
        return level;
    }

    /** 提升到配置上限，用于开荒结束后一次性拉满。 */
    public void forceMax() {
        force(settings.max);
    }

    /**
     * 配置上限调低后把当前值压回上限内。
     * 重载时必须调用，否则会出现「世界等级 8、配置上限 4」这种越界状态。
     */
    public void clampToMax() {
        if (level > settings.max) {
            force(settings.max);
        }
    }

    /**
     * @param force true 表示允许下调（管理员路径），false 表示只升不降（自动路径）
     */
    private boolean apply(int target, boolean force) {
        int from = level;
        if (target == from) {
            return false;
        }
        if (target < from && !force && !settings.allowDowngrade) {
            return false;
        }

        level = target;
        store.meta(META_KEY, String.valueOf(target));

        if (target > from) {
            log.info("世界等级提升：" + from + " → " + target
                    + "（怪物等级 " + mobMinLevel() + "~" + mobMaxLevel() + "）");
            for (Player p : Bukkit.getOnlinePlayers()) {
                msg.sendKey(p, "world-level-up", "from", from, "to", target);
            }
        } else {
            log.info("世界等级下调：" + from + " → " + target
                    + "（怪物等级 " + mobMinLevel() + "~" + mobMaxLevel() + "）");
        }
        return true;
    }

    private static double median(double[] values) {
        double[] copy = values.clone();
        Arrays.sort(copy);
        int mid = copy.length / 2;
        if (copy.length % 2 == 1) {
            return copy[mid];
        }
        return (copy[mid - 1] + copy[mid]) / 2.0;
    }

    private static double average(double[] values) {
        double sum = 0;
        for (double v : values) {
            sum += v;
        }
        return sum / values.length;
    }
}
