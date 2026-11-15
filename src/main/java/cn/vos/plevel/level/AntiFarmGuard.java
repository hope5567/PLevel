package cn.vos.plevel.level;

import cn.vos.plevel.auth.AuthGate;
import cn.vos.plevel.config.Settings;
import cn.vos.plevel.listener.ActivityListener;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 击杀经验的防刷闸门。只判断「这一下该不该给经验」，不关心给多少。
 *
 * 四道防线：
 * 1. 未登录不给（AuthMe）
 * 2. 刷怪笼 / 刷怪蛋 / 插件生成的怪不给
 * 3. 同一只实体只结算一次（内存去重窗口）
 * 4. 每分钟总量 + 同类型高频击杀 + AFK 判定
 */
public final class AntiFarmGuard {

    private static final class MinuteWindow {
        long minuteStart;
        long total;
    }

    private final Map<UUID, Long> rewardedEntities = new ConcurrentHashMap<>();
    private final Map<UUID, MinuteWindow> perMinute = new ConcurrentHashMap<>();
    private final Map<String, Deque<Long>> recentByType = new ConcurrentHashMap<>();

    /**
     * @return 是否允许结算经验
     */
    public boolean allow(Player killer, LivingEntity victim, Settings settings,
                         AuthGate authGate, ActivityListener activity, long now) {
        if (settings.requireAuthenticated && !authGate.isAuthenticated(killer)) {
            return false;
        }

        if (!settings.ignoreSpawnReasons.isEmpty()) {
            var reason = victim.getEntitySpawnReason();
            if (reason != null && settings.ignoreSpawnReasons.contains(reason)) {
                return false;
            }
        }

        UUID entityId = victim.getUniqueId();
        if (settings.dedupeWindowSeconds > 0) {
            Long last = rewardedEntities.get(entityId);
            if (last != null && now - last < settings.dedupeWindowSeconds * 1000L) {
                return false;
            }
            rewardedEntities.put(entityId, now);
            pruneEntities(now, settings);
        }

        if (settings.afkSeconds > 0 && activity.idleSeconds(killer) > settings.afkSeconds) {
            return false;
        }

        if (settings.maxXpPerMinute > 0) {
            MinuteWindow window = perMinute.computeIfAbsent(killer.getUniqueId(), k -> new MinuteWindow());
            synchronized (window) {
                long minute = now / 60000L;
                if (window.minuteStart != minute) {
                    window.minuteStart = minute;
                    window.total = 0;
                }
                if (window.total >= settings.maxXpPerMinute) {
                    return false;
                }
            }
        }

        if (settings.sameMobWindowSeconds > 0 && settings.sameMobMaxKills > 0) {
            String key = killer.getUniqueId() + ":" + victim.getType().name();
            Deque<Long> stamps = recentByType.computeIfAbsent(key, k -> new ArrayDeque<>());
            synchronized (stamps) {
                long cutoff = now - settings.sameMobWindowSeconds * 1000L;
                while (!stamps.isEmpty() && stamps.peekFirst() < cutoff) {
                    stamps.pollFirst();
                }
                if (stamps.size() >= settings.sameMobMaxKills) {
                    return false;
                }
                stamps.addLast(now);
            }
        }

        return true;
    }

    /** 经验真正发放后记账，用于每分钟上限。 */
    public void recordXp(Player killer, long amount, long now) {
        if (amount <= 0) {
            return;
        }
        MinuteWindow window = perMinute.computeIfAbsent(killer.getUniqueId(), k -> new MinuteWindow());
        synchronized (window) {
            long minute = now / 60000L;
            if (window.minuteStart != minute) {
                window.minuteStart = minute;
                window.total = 0;
            }
            window.total += amount;
        }
    }

    private void pruneEntities(long now, Settings settings) {
        if (rewardedEntities.size() < 4096) {
            return;
        }
        long cutoff = now - settings.dedupeWindowSeconds * 1000L;
        rewardedEntities.entrySet().removeIf(e -> e.getValue() < cutoff);
    }

    public void clearPlayer(UUID uuid) {
        perMinute.remove(uuid);
        recentByType.keySet().removeIf(k -> k.startsWith(uuid.toString()));
    }
}
