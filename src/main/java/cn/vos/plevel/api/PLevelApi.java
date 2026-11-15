package cn.vos.plevel.api;

import cn.vos.plevel.PLevelPlugin;
import cn.vos.plevel.data.PlayerData;
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;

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

    public static int level(OfflinePlayer player) {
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

    public static boolean addXp(Player player, long amount, String source) {
        if (!ready() || player == null) {
            return false;
        }
        return plugin.levelManager().addXp(player, amount, source);
    }

    public static void setLevel(Player player, int level) {
        if (ready() && player != null) {
            plugin.levelManager().setLevel(player, level);
        }
    }
}
