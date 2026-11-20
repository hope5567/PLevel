package cn.vos.plevel.listener;

import cn.vos.plevel.attr.AttributeManager;
import cn.vos.plevel.config.Settings;
import cn.vos.plevel.data.DataStore;
import cn.vos.plevel.data.PlayerData;
import cn.vos.plevel.hud.LevelBar;
import cn.vos.plevel.level.AntiFarmGuard;
import cn.vos.plevel.level.LevelManager;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.plugin.java.JavaPlugin;

/**
 * 连接与位置事件。
 *
 * 所有属性应用都延迟执行：进服要等 AuthMe 与分世界背包插件处理完，
 * 切世界要等对方先写完血量，否则会被它们在同一刻覆写掉。
 */
public final class ConnectionListener implements Listener {

    private final JavaPlugin plugin;
    private final LevelManager levels;
    private final AttributeManager attributes;
    private final DataStore store;
    private final AntiFarmGuard guard;
    private final LevelBar bar;

    public ConnectionListener(JavaPlugin plugin, LevelManager levels, AttributeManager attributes,
                              DataStore store, AntiFarmGuard guard, LevelBar bar) {
        this.plugin = plugin;
        this.levels = levels;
        this.attributes = attributes;
        this.store = store;
        this.guard = guard;
        this.bar = bar;
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onJoin(PlayerJoinEvent event) {
        Player player = event.getPlayer();
        // 触发一次加载，让后续事件能直接命中缓存
        PlayerData data = levels.dataOf(player);
        int level = data.level();
        plugin.getServer().getScheduler().runTaskLater(plugin, () -> {
            if (!player.isOnline()) {
                return;
            }
            Settings settings = levels.settings();
            attributes.apply(player, level, settings);
            PlayerData current = store.peek(player.getUniqueId());
            if (current != null) {
                bar.show(player, current, settings);
            }
        }, 2L);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onQuit(PlayerQuitEvent event) {
        Player player = event.getPlayer();
        bar.hide(player);
        store.evict(player.getUniqueId());
        guard.clearPlayer(player.getUniqueId());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onRespawn(PlayerRespawnEvent event) {
        Player player = event.getPlayer();
        plugin.getServer().getScheduler().runTaskLater(plugin, () -> {
            if (!player.isOnline()) {
                return;
            }
            PlayerData data = store.peek(player.getUniqueId());
            if (data != null) {
                attributes.apply(player, data.level(), levels.settings());
            }
        }, 1L);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onChangedWorld(PlayerChangedWorldEvent event) {
        Player player = event.getPlayer();
        // 分世界背包插件会在这里重设血量，晚 2 tick 再套我们的 modifiery
        plugin.getServer().getScheduler().runTaskLater(plugin, () -> {
            if (!player.isOnline()) {
                return;
            }
            PlayerData data = store.peek(player.getUniqueId());
            if (data != null) {
                attributes.apply(player, data.level(), levels.settings());
            }
        }, 2L);
    }
}
