package cn.vos.plevel.listener;

import cn.vos.plevel.auth.AuthGate;
import cn.vos.plevel.config.Settings;
import cn.vos.plevel.level.LevelManager;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.entity.Item;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.player.PlayerFishEvent;
import org.bukkit.event.world.WorldUnloadEvent;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 采集类经验：挖矿与钓鱼。
 *
 * 挖矿的防刷不做「同坐标时间窗」，而是记住玩家自己放下的方块：
 * 自然生成的方块照常给经验，玩家放回去再挖的一概不给。这样不会误伤
 * 正常采矿（同一条矿脉本来就不会重复挖），也不存在窗口过期后又能刷的漏洞。
 *
 * 放置记录有有效期（placed-block-window-seconds）。超过有效期后记录被清理，
 * 那块地方再被挖就会重新给经验 —— 这是配置语义，不是漏洞：生存服里
 * 一块自己放的石头留存半小时以上，早已和自然方块无从区分。
 *
 * 只认配置里列出的方块与物品，未列出的一律走 default-xp（默认 0 = 不给）。
 */
public final class GatherListener implements Listener {

    /** 过期清理的最小间隔。放置事件本身很频繁，不能每条都全表扫一遍。 */
    private static final long PRUNE_INTERVAL_MILLIS = 30_000L;

    /** 玩家放置的方块 → 放置时间戳。仅用于识别「放下去再挖回来」。 */
    private final Map<String, Long> placedBlocks = new ConcurrentHashMap<>();

    private final LevelManager levels;
    private final AuthGate authGate;
    private volatile long lastPrune;

    public GatherListener(LevelManager levels, AuthGate authGate) {
        this.levels = levels;
        this.authGate = authGate;
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPlace(BlockPlaceEvent event) {
        Settings s = levels.settings();
        if (!s.miningXpEnabled) {
            return;
        }
        long now = System.currentTimeMillis();
        placedBlocks.put(key(event.getBlock()), now);
        if (now - lastPrune >= PRUNE_INTERVAL_MILLIS) {
            lastPrune = now;
            prune(now, s);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBreak(BlockBreakEvent event) {
        Settings s = levels.settings();
        if (!s.miningXpEnabled) {
            return;
        }
        Player player = event.getPlayer();
        if (player.getGameMode() == GameMode.CREATIVE) {
            return;
        }

        Block block = event.getBlock();
        if (placedBlocks.remove(key(block)) != null) {
            // 玩家自己放下的方块，挖掉不给经验
            return;
        }

        Long table = s.miningXp.get(block.getType());
        long amount = table == null ? s.miningDefaultXp : table;
        if (amount <= 0) {
            return;
        }
        if (s.requireAuthenticated && !authGate.isAuthenticated(player)) {
            return;
        }
        levels.addXp(player, amount, "mining:" + block.getType().name());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onFish(PlayerFishEvent event) {
        if (event.getState() != PlayerFishEvent.State.CAUGHT_FISH) {
            return;
        }
        Settings s = levels.settings();
        if (!s.fishingXpEnabled) {
            return;
        }
        Player player = event.getPlayer();
        if (s.requireAuthenticated && !authGate.isAuthenticated(player)) {
            return;
        }

        long amount = s.fishingBaseXp;
        if (event.getCaught() instanceof Item item) {
            Material type = item.getItemStack().getType();
            Long bonus = s.fishingItemXp.get(type);
            if (bonus != null) {
                amount += bonus;
            }
        }
        if (amount <= 0) {
            return;
        }
        levels.addXp(player, amount, "fishing");
    }

    /**
     * 世界卸载时清掉该世界的全部放置记录。
     * 否则临时世界反复创建会留下一堆永远挖不到的坐标，只能等过期兜底。
     */
    @EventHandler
    public void onWorldUnload(WorldUnloadEvent event) {
        String prefix = event.getWorld().getName() + ':';
        placedBlocks.keySet().removeIf(k -> k.startsWith(prefix));
    }

    private static String key(Block block) {
        Location l = block.getLocation();
        return l.getWorld().getName() + ':' + l.getBlockX() + ',' + l.getBlockY() + ',' + l.getBlockZ();
    }

    /** 按有效期清掉过期记录。方块被炸掉、被活塞推走的情况也由这里兜住。 */
    private void prune(long now, Settings settings) {
        long window = Math.max(60, settings.miningDedupeSeconds) * 1000L;
        long cutoff = now - window;
        placedBlocks.entrySet().removeIf(e -> e.getValue() < cutoff);
    }
}
