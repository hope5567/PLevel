package cn.vos.plevel.api;

import cn.vos.plevel.PLevelPlugin;
import cn.vos.plevel.data.PlayerData;
import cn.vos.plevel.mob.MobLeveler;
import cn.vos.plevel.world.WorldLevelManager;
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;

import java.util.UUID;

/**
 * 对外静态门面。给任务系统、活动脚本等直接调用，不必走命令。
 *
 * 注意：所有写操作都要求玩家在线（要发消息、要改属性）。
 * 离线补发不在本类职责内。
 */
public final class PLevelApi {

    private static PLevelPlugin plugin;

    private PLevelApi() {
    }

    public static void init(PLevelPlugin instance) {
        plugin = instance;
    }

    public static boolean ready() {
        return plugin != null && plugin.isEnabled();
    }

    /**
     * 只读缓存的等级。缓存未命中时直接返回初始等级，不做磁盘查询 ——
     * 适合 TAB、计分板这类高频调用。
     *
     * @deprecated 与 {@link #levelOf(OfflinePlayer)} 仅一字之差但语义相反，
     *             极易拿错。请改用 {@link #cachedLevel(OfflinePlayer)}。
     */
    @Deprecated
    public static int level(OfflinePlayer player) {
        return cachedLevel(player);
    }

    /** 只读缓存的等级，未命中返回初始等级。语义见方法名，不会碰磁盘。 */
    public static int cachedLevel(OfflinePlayer player) {
        if (!ready() || player == null) {
            return 0;
        }
        PlayerData data = plugin.levelManager().store().peek(player.getUniqueId());
        return data == null ? plugin.settings().startLevel : data.level();
    }

    public static long xp(OfflinePlayer player) {
        if (!ready() || player == null) {
            return 0L;
        }
        PlayerData data = plugin.levelManager().store().peek(player.getUniqueId());
        return data == null ? 0L : data.xp();
    }

    public static long totalXp(OfflinePlayer player) {
        if (!ready() || player == null) {
            return 0L;
        }
        PlayerData data = plugin.levelManager().store().peek(player.getUniqueId());
        return data == null ? 0L : data.totalXp();
    }

    /**
     * 给在线玩家加经验。玩家不在线返回 false —— 离线补发请用 {@link #addXpOffline}。
     */
    public static boolean addXp(Player player, long amount, String source) {
        if (!ready() || player == null) {
            return false;
        }
        return plugin.levelManager().addXp(player, amount, source) > 0L;
    }

    /**
     * 离线补发经验。玩家若恰好在线，会自动转到在线路径（照常触发事件、刷属性）。
     *
     * 离线时只落数据并发一行日志，不触发 {@code PLevelXpGainEvent} ——
     * 事件契约要求真实在线玩家，离线伪造对象会打崩订阅方。
     *
     * @return 实际发放的经验量，0 表示没发（满级或数量非法）
     */
    public static long addXpOffline(OfflinePlayer player, long amount, String source) {
        if (!ready() || player == null) {
            return 0L;
        }
        return plugin.levelManager().grantOffline(player.getUniqueId(), player.getName(), amount, source);
    }

    /** 按 UUID 离线补发，适合只有 UUID 没有 OfflinePlayer 的场景。 */
    public static long addXpOffline(UUID uuid, String name, long amount, String source) {
        if (!ready() || uuid == null) {
            return 0L;
        }
        return plugin.levelManager().grantOffline(uuid, name, amount, source);
    }

    /**
     * 查询等级，离线也准确。
     *
     * 与 {@link #level(OfflinePlayer)} 的区别：本方法在缓存未命中时会同步读一次盘，
     * 适合命令、后台任务；高频场景用 {@code level()}，它只读缓存。
     */
    public static int levelOf(OfflinePlayer player) {
        if (!ready() || player == null) {
            return 0;
        }
        return plugin.levelManager().loadLevelOffline(player.getUniqueId(), player.getName());
    }

    public static void setLevel(Player player, int level) {
        if (ready() && player != null) {
            plugin.levelManager().setLevel(player, level);
        }
    }

    /**
     * 当前世界等级。世界等级功能未开启时返回 0。
     *
     * 世界等级是整个服务器一份的刻度，与具体玩家无关，所以不带参数。
     */
    public static int worldLevel() {
        if (!ready()) {
            return 0;
        }
        WorldLevelManager world = plugin.worldLevel();
        return world == null ? 0 : world.level();
    }

    /** 当前世界等级下的怪物等级下限。 */
    public static int mobMinLevel() {
        if (!ready()) {
            return 0;
        }
        WorldLevelManager world = plugin.worldLevel();
        return world == null ? 0 : world.mobMinLevel();
    }

    /** 当前世界等级下的怪物等级上限。 */
    public static int mobMaxLevel() {
        if (!ready()) {
            return 0;
        }
        WorldLevelManager world = plugin.worldLevel();
        return world == null ? 0 : world.mobMaxLevel();
    }

    /**
     * 读实体身上的怪物等级。没定过级（村民、被跳过的自定义怪）返回 0。
     *
     * 等级在生成时写进实体 PDC，所以对已加载的实体随时可读，不需要额外查询。
     */
    public static int mobLevel(Entity entity) {
        if (!ready() || entity == null) {
            return 0;
        }
        MobLeveler leveler = plugin.mobLeveler();
        return leveler == null ? 0 : leveler.levelOf(entity);
    }
}
