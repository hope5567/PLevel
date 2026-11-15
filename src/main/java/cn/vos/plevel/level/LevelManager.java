package cn.vos.plevel.level;

import cn.vos.plevel.api.event.PLevelLevelUpEvent;
import cn.vos.plevel.api.event.PLevelXpGainEvent;
import cn.vos.plevel.attr.AttributeManager;
import cn.vos.plevel.config.Settings;
import cn.vos.plevel.config.UnlockRule;
import cn.vos.plevel.data.DataStore;
import cn.vos.plevel.data.PlayerData;
import cn.vos.plevel.util.Msg;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.Locale;

/**
 * 等级业务核心：加经验、连环升级、触发解锁、刷新属性。
 * 这里是等级与经验的唯一写入口，其他类只读。
 */
public final class LevelManager {

    private final JavaPlugin plugin;
    private final DataStore store;
    private final AttributeManager attributes;
    private final Msg msg;
    private volatile Settings settings;

    public LevelManager(JavaPlugin plugin, DataStore store, AttributeManager attributes, Msg msg, Settings settings) {
        this.plugin = plugin;
        this.store = store;
        this.attributes = attributes;
        this.msg = msg;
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
        return store.get(player.getUniqueId(), player.getName());
    }

    public int levelOf(Player player) {
        return dataOf(player).level();
    }

    /** 当前等级升到下一级所需经验。满级返回 0。 */
    public long xpNeeded(PlayerData data) {
        return settings.curve.xpToNext(data.level(), settings.maxLevel);
    }

    /**
     * 加经验。返回是否真的加上了（满级、被事件取消、数量非法都返回 false）。
     */
    public boolean addXp(Player player, long amount, String source) {
        if (player == null || !player.isOnline() || amount <= 0) {
            return false;
        }
        Settings s = settings;
        if (s.maxXpPerCall > 0 && amount > s.maxXpPerCall) {
            amount = s.maxXpPerCall;
        }

        PLevelXpGainEvent gain = new PLevelXpGainEvent(player, amount, source);
        Bukkit.getPluginManager().callEvent(gain);
        if (gain.isCancelled() || gain.amount() <= 0) {
            return false;
        }
        amount = gain.amount();

        PlayerData data = dataOf(player);
        if (data.level() >= s.maxLevel) {
            if (s.keepXpAtMax) {
                data.addTotalXp(amount);
                store.saveAsync(data);
            }
            return false;
        }

        data.addTotalXp(amount);
        data.xp(data.xp() + amount);
        levelUpIfNeeded(player, data, s);
        store.saveAsync(data);
        return true;
    }

    private void levelUpIfNeeded(Player player, PlayerData data, Settings s) {
        int before = data.level();
        double healDelta = 0.0;

        while (data.level() < s.maxLevel) {
            long need = s.curve.xpToNext(data.level(), s.maxLevel);
            if (need <= 0 || data.xp() < need) {
                break;
            }
            data.xp(s.carryOver ? data.xp() - need : 0L);

            int prev = data.level();
            data.level(prev + 1);
            double delta = s.healthBonus(data.level()) - s.healthBonus(prev);
            if (delta > 0) {
                healDelta += delta;
            }

            Bukkit.getPluginManager().callEvent(new PLevelLevelUpEvent(player, prev, data.level()));
        }

        if (data.level() != before) {
            attributes.apply(player, data.level(), s, healDelta);
            announceLevelUp(player, data.level(), s);
            runUnlocks(player, data, s);
        }
    }

    private void announceLevelUp(Player player, int level, Settings s) {
        String raw = s.message("level-up");
        if (raw.isEmpty()) {
            return;
        }
        msg.send(player, raw,
                "level", level,
                "health", trim(s.healthBonus(level)),
                "attack", trim(s.attackBonus(level)));
    }

    private void runUnlocks(Player player, PlayerData data, Settings s) {
        for (UnlockRule rule : s.unlocks) {
            String key = "level:" + rule.level();
            if (rule.once()) {
                if (data.level() < rule.level() || data.hasUnlock(key)) {
                    continue;
                }
                data.addUnlock(key);
            } else if (data.level() != rule.level()) {
                continue;
            }

            if (rule.message() != null && !rule.message().isEmpty()) {
                msg.send(player, rule.message(), "level", data.level());
            }
            for (String cmd : rule.commands()) {
                String parsed = cmd
                        .replace("%player%", player.getName())
                        .replace("%level%", String.valueOf(data.level()))
                        .replace("%uuid%", player.getUniqueId().toString());
                try {
                    Bukkit.dispatchCommand(Bukkit.getConsoleSender(), parsed);
                } catch (RuntimeException e) {
                    plugin.getLogger().warning("执行等级解锁命令失败（" + key + "）：" + parsed + " -> " + e.getMessage());
                }
            }
        }
    }

    /** 直接设置等级。经验清零，属性重算。 */
    public void setLevel(Player player, int level) {
        Settings s = settings;
        int clamped = Math.max(s.startLevel, Math.min(s.maxLevel, level));
        PlayerData data = dataOf(player);
        data.level(clamped);
        data.xp(0L);
        attributes.apply(player, clamped, s);
        store.saveAsync(data);
    }

    /** 设置当前等级内的经验，超出则自动升级。 */
    public void setXp(Player player, long xp) {
        Settings s = settings;
        PlayerData data = dataOf(player);
        data.level(s.startLevel);
        data.xp(0L);
        data.addTotalXp(Math.max(0L, xp));
        data.xp(Math.max(0L, xp));
        levelUpIfNeeded(player, data, s);
        store.saveAsync(data);
    }

    /** 重置为初始状态。 */
    public void reset(Player player) {
        Settings s = settings;
        PlayerData data = dataOf(player);
        data.level(s.startLevel);
        data.xp(0L);
        data.totalXp(0L);
        data.unlocks().clear();
        data.markDirty();
        attributes.apply(player, s.startLevel, s);
        store.saveAsync(data);
    }

    /** 配置重载后重算所有在线玩家。 */
    public void reapplyAllOnline() {
        Settings s = settings;
        for (Player p : Bukkit.getOnlinePlayers()) {
            PlayerData d = store.peek(p.getUniqueId());
            if (d != null) {
                attributes.apply(p, d.level(), s);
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
