package cn.vos.plevel.listener;

import io.papermc.paper.event.player.AsyncChatEvent;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 活跃度追踪，用于挂机判定。
 *
 * 移动事件每秒会触发几十次，所以按 500ms 节流，并且只在坐标或朝向真的变了
 * 才刷新时间戳 —— 单纯被水流推着走或者视角抖动不会算作活跃。
 */
public final class ActivityListener implements Listener {

    private static final long MOVE_THROTTLE_MS = 500L;

    private final Map<UUID, Long> lastActive = new ConcurrentHashMap<>();
    private final Map<UUID, Long> lastMoveCheck = new ConcurrentHashMap<>();

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onMove(PlayerMoveEvent event) {
        Player player = event.getPlayer();
        UUID id = player.getUniqueId();
        long now = System.currentTimeMillis();
        Long lastCheck = lastMoveCheck.get(id);
        if (lastCheck != null && now - lastCheck < MOVE_THROTTLE_MS) {
            return;
        }
        lastMoveCheck.put(id, now);

        Location from = event.getFrom();
        Location to = event.getTo();
        if (to == null) {
            return;
        }
        boolean moved = from.getBlockX() != to.getBlockX()
                || from.getBlockY() != to.getBlockY()
                || from.getBlockZ() != to.getBlockZ();
        boolean looked = Math.abs(from.getYaw() - to.getYaw()) > 2.0
                || Math.abs(from.getPitch() - to.getPitch()) > 2.0;

        if (moved || looked) {
            lastActive.put(id, now);
        }
    }

    /**
     * 用 Paper 的 AsyncChatEvent 而不是已弃用的 AsyncPlayerChatEvent。
     * 服务端开启原生聊天事件后，旧事件不再触发，聊天就漏记活跃度了。
     */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onChat(AsyncChatEvent event) {
        lastActive.put(event.getPlayer().getUniqueId(), System.currentTimeMillis());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onCommand(PlayerCommandPreprocessEvent event) {
        lastActive.put(event.getPlayer().getUniqueId(), System.currentTimeMillis());
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        UUID id = event.getPlayer().getUniqueId();
        lastActive.remove(id);
        lastMoveCheck.remove(id);
    }

    public void touch(Player player) {
        lastActive.put(player.getUniqueId(), System.currentTimeMillis());
    }

    /** 静默秒数。从未记录过（刚进服）视为 0。 */
    public long idleSeconds(Player player) {
        Long last = lastActive.get(player.getUniqueId());
        if (last == null) {
            return 0L;
        }
        return (System.currentTimeMillis() - last) / 1000L;
    }
}
