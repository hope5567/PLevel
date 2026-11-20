package cn.vos.plevel.level;

import cn.vos.plevel.api.event.PLevelLevelUpEvent;
import cn.vos.plevel.api.event.PLevelXpGainEvent;
import cn.vos.plevel.attr.AttributeManager;
import cn.vos.plevel.config.Settings;
import cn.vos.plevel.data.DataStore;
import cn.vos.plevel.data.PlayerData;
import cn.vos.plevel.feedback.XpFeedback;
import cn.vos.plevel.hud.LevelBar;
import cn.vos.plevel.util.Msg;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.Locale;
import java.util.UUID;

/**
 * 等级业务核心：加经验、连环升级、刷新属性。
 * 这里是等级与经验的唯一写入口，其他类只读。
 *
 * 分两层，目的是让同一个升级规则能同时服务在线与离线：
 * - 数据层 {@link #consumeLevelUps}：只改 level / xp，不碰 Player。
 * - 表现层 {@link #afterLevelUp}：事件、属性、播报。
 * 在线入口 {@link #addXp} 两层都走；离线入口 {@link #grantOffline} 只走数据层。
 */
public final class LevelManager {

    private final JavaPlugin plugin;
    private final DataStore store;
    private final AttributeManager attributes;
    private final Msg msg;
    private final XpFeedback feedback;
    private final LevelBar bar;
    private volatile Settings settings;

    public LevelManager(JavaPlugin plugin, DataStore store, AttributeManager attributes,
                        Msg msg, XpFeedback feedback, LevelBar bar, Settings settings) {
        this.plugin = plugin;
        this.store = store;
        this.attributes = attributes;
        this.msg = msg;
        this.feedback = feedback;
        this.bar = bar;
        this.settings = settings;
    }

    public void settings(Settings settings) {
        this.settings = settings;
    }

    public Settings settings() {
        return settings;
    }

    public DataStore store() {
        return store;
    }

    public PlayerData dataOf(Player player) {
        return loadAndNormalize(player.getUniqueId(), player.getName());
    }

    /** 按 UUID 取数据并做越界修正。在线与离线路径共用。 */
    private PlayerData loadAndNormalize(UUID uuid, String name) {
        PlayerData data = store.get(uuid, name);
        normalize(data, settings);
        return data;
    }

    /**
     * 配置里调低 max-level 后，存档里可能存在超过上限的等级。
     * 这里统一压回上限并把经验清零，避免出现「Lv.50/20」这种显示，
     * 也避免属性按旧等级一直算下去。只在越界时才改动并标脏。
     */
    private void normalize(PlayerData data, Settings s) {
        boolean changed = false;
        if (data.level() > s.maxLevel) {
            data.applyLevelStep(0L, s.maxLevel);
            changed = true;
        }
        if (data.level() < s.startLevel) {
            data.applyLevelStep(0L, s.startLevel);
            changed = true;
        }
        if (changed) {
            data.markDirty();
            plugin.getLogger().info("已将 " + data.name() + " 的等级修正到上限内：Lv." + data.level());
        }
    }

    public int levelOf(Player player) {
        return dataOf(player).level();
    }

    /** 当前等级升到下一级所需经验。满级返回 0。 */
    public long xpNeeded(PlayerData data) {
        return settings.curve.xpToNext(data.level(), settings.maxLevel);
    }

    /**
     * 在线加经验。返回本次实际发放的经验量，0 表示没发（满级、被事件取消、数量非法）。
     *
     * 返回值是「截断后」的真实数量，调用方可以直接拿它做统计或提示，
     * 不需要自己再和 max-xp-per-call 比一遍。
     */
    public long addXp(Player player, long amount, String source) {
        if (player == null || !player.isOnline() || amount <= 0) {
            return 0L;
        }
        Settings s = settings;
        if (s.maxXpPerCall > 0 && amount > s.maxXpPerCall) {
            amount = s.maxXpPerCall;
        }

        PLevelXpGainEvent gain = new PLevelXpGainEvent(player, amount, source);
        Bukkit.getPluginManager().callEvent(gain);
        if (gain.isCancelled() || gain.amount() <= 0) {
            return 0L;
        }
        amount = gain.amount();

        PlayerData data = dataOf(player);
        if (data.level() >= s.maxLevel) {
            if (s.keepXpAtMax) {
                data.addTotalXp(amount);
                store.saveAsync(data);
            }
            return 0L;
        }

        int from = data.level();
        data.gainXp(amount);
        if (consumeLevelUps(data, s)) {
            afterLevelUp(player, data, from, s);
        } else {
            // 升级播报已经够醒目，同一次发放不再叠一条经验提示
            feedback.gain(player, amount, source, s);
        }
        store.saveAsync(data);
        bar.update(player, data, s);
        return amount;
    }

    /**
     * 离线加经验。只改数据并在日志里留一行，不触发任何事件、不改属性。
     *
     * 之所以不走事件：{@link PLevelXpGainEvent} 与 {@link PLevelLevelUpEvent}
     * 的契约都要求一个真实在线玩家，塞 null 会直接打崩订阅方。离线发放属于
     * 运营侧补发，跳过事件比伪造一个坏对象更安全。
     *
     * 发放完立刻把缓存踢掉，避免离线玩家的数据长期驻留内存。
     */
    public long grantOffline(UUID uuid, String name, long amount, String source) {
        if (uuid == null || amount <= 0) {
            return 0L;
        }
        Player online = Bukkit.getPlayer(uuid);
        if (online != null && online.isOnline()) {
            // 玩家其实在线，走正常路径，避免踢掉正在使用的缓存
            return addXp(online, amount, source);
        }

        Settings s = settings;
        if (s.maxXpPerCall > 0 && amount > s.maxXpPerCall) {
            amount = s.maxXpPerCall;
        }

        PlayerData data = loadAndNormalize(uuid, name);
        if (data.level() >= s.maxLevel) {
            if (s.keepXpAtMax) {
                data.addTotalXp(amount);
            }
            // normalize 也可能把越界等级改脏，统一在这里落盘再踢缓存，
            // 否则玩家立刻上线会读回未修正的旧值
            if (data.dirty()) {
                store.saveSync(data);
            }
            store.evict(uuid);
            return 0L;
        }

        int from = data.level();
        data.gainXp(amount);
        boolean leveled = consumeLevelUps(data, s);
        store.saveSync(data);

        if (leveled) {
            plugin.getLogger().info("离线补发经验：" + data.name() + " +" + amount
                    + " → Lv." + data.level() + "（来源 " + source + "）");
        }
        store.evict(uuid);
        return amount;
    }

    /**
     * 离线读一次等级，读完不驻留缓存。
     *
     * 会同步读盘（SQLite 单键查询，通常毫秒级），只适合运营命令、
     * 后台线程这类低频调用，不要放进每 tick 的热路径。
     */
    public int loadLevelOffline(UUID uuid, String name) {
        if (uuid == null) {
            return settings.startLevel;
        }
        PlayerData cached = store.peek(uuid);
        if (cached != null) {
            return cached.level();
        }
        PlayerData data = loadAndNormalize(uuid, name);
        int level = data.level();
        if (data.dirty()) {
            // normalize 可能改动过（越界压回），落盘后再踢缓存
            store.saveSync(data);
        }
        store.evict(uuid);
        return level;
    }

    /**
     * 消耗经验连环升级，只改 level 与 xp，不产生任何表现。
     *
     * 表现层（事件、属性、播报）统一由 {@link #afterLevelUp} 处理，
     * 这样离线路径才能安全复用同一套升级规则。
     *
     * @return 是否至少升了一级
     */
    private boolean consumeLevelUps(PlayerData data, Settings s) {
        int from = data.level();
        while (data.level() < s.maxLevel) {
            long need = s.curve.xpToNext(data.level(), s.maxLevel);
            if (need <= 0 || data.xp() < need) {
                break;
            }
            // 扣经验与升等级必须同一把锁改完，否则快照可能落在两步之间
            long nextXp = s.carryOver ? data.xp() - need : 0L;
            data.applyLevelStep(nextXp, data.level() + 1);
        }
        return data.level() != from;
    }

    /**
     * 升级后的表现。逐级触发事件、刷新属性、发播报 ——
     * 一次加几百经验连跳数级时，玩家应该看到每一级的反馈，而不是只看到最后一级。
     */
    private void afterLevelUp(Player player, PlayerData data, int from, Settings s) {
        for (int level = from + 1; level <= data.level(); level++) {
            double delta = s.healthBonus(level) - s.healthBonus(level - 1);
            Bukkit.getPluginManager().callEvent(new PLevelLevelUpEvent(player, level - 1, level));
            attributes.apply(player, level, s, Math.max(0.0, delta));
            announceLevelUp(player, level, s);
        }
    }

    private void announceLevelUp(Player player, int level, Settings s) {
        msg.sendKey(player, "level-up",
                "level", level,
                "health", trim(s.healthBonus(level)),
                "attack", trim(s.attackBonus(level)));
    }

    /** 直接设置等级。经验清零，属性重算。 */
    public void setLevel(Player player, int level) {
        Settings s = settings;
        int clamped = Math.max(s.startLevel, Math.min(s.maxLevel, level));
        PlayerData data = dataOf(player);
        data.applyLevelStep(0L, clamped);
        attributes.apply(player, clamped, s);
        store.saveAsync(data);
        bar.update(player, data, s);
    }

    /**
     * 设置「当前等级内」的经验，等级不变；填超了自然往下升级。
     *
     * 与 setLevel 的区别：setLevel 直接改等级并把经验清零，
     * 这个方法改的是进度条。累计经验只随上调而增加，不会被清零或倒扣。
     */
    public void setXp(Player player, long xp) {
        Settings s = settings;
        PlayerData data = dataOf(player);
        if (data.level() >= s.maxLevel) {
            // 满级没有进度条可设，保持为 0
            data.applyLevelStep(0L, s.maxLevel);
            store.saveAsync(data);
            bar.update(player, data, s);
            return;
        }

        long target = Math.max(0L, xp);
        long before = data.xp();
        if (target > before) {
            data.addTotalXp(target - before);
        }
        int from = data.level();
        data.applyLevelStep(target, from);
        if (consumeLevelUps(data, s)) {
            afterLevelUp(player, data, from, s);
        }
        store.saveAsync(data);
        bar.update(player, data, s);
    }

    /** 重置为初始状态。 */
    public void reset(Player player) {
        Settings s = settings;
        PlayerData data = dataOf(player);
        data.applyLevelStep(0L, s.startLevel);
        data.totalXp(0L);
        attributes.apply(player, s.startLevel, s);
        store.saveAsync(data);
        bar.update(player, data, s);
    }

    /**
     * 配置重载后重算所有在线玩家。
     *
     * 走 dataOf 而不是 peek：调低 max-level 时要把越界存档压回上限，
     * 否则会出现「面板显示 Lv.20、属性还按 Lv.50 算」的错位。
     */
    public void reapplyAllOnline() {
        Settings s = settings;
        for (Player p : Bukkit.getOnlinePlayers()) {
            PlayerData d = dataOf(p);
            attributes.apply(p, d.level(), s);
            bar.show(p, d, s);
            if (d.dirty()) {
                store.saveAsync(d);
            }
        }
    }

    private static String trim(double value) {
        if (Math.abs(value - Math.rint(value)) < 0.0001) {
            return String.valueOf((long) Math.rint(value));
        }
        return String.format(Locale.ROOT, "%.1f", value);
    }
}
