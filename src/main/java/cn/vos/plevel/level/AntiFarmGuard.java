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
 *
 * 检查与记账分成两步：{@link #allow} 只读、不改状态；{@link #commit}
 * 在经验真正落到玩家身上之后才写时间戳与配额。这样「查表得到 0 经验」
 * 或「满级被吞掉」的击杀不会白白占掉当分钟的额度和同类型配额。
 */
public final class AntiFarmGuard {

    /** 实体去重表的清理间隔。不逐次清理，避免每次击杀都全表扫一遍。 */
    private static final long ENTITY_PRUNE_INTERVAL_MILLIS = 30_000L;

    private static final class MinuteWindow {
        long minuteStart;
        long total;
    }

    private final Map<UUID, Long> rewardedEntities = new ConcurrentHashMap<>();
    private final Map<UUID, MinuteWindow> perMinute = new ConcurrentHashMap<>();
    private final Map<String, Deque<Long>> recentByType = new ConcurrentHashMap<>();
    private volatile long lastEntityPrune;

    /**
     * 只做判定，不改任何状态。
     *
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

        if (settings.dedupeWindowSeconds > 0) {
            Long last = rewardedEntities.get(victim.getUniqueId());
            if (last != null && now - last < settings.dedupeWindowSeconds * 1000L) {
                return false;
            }
        }

        if (settings.afkSeconds > 0 && activity.idleSeconds(killer) > settings.afkSeconds) {
            return false;
        }

        if (settings.maxXpPerMinute > 0) {
            MinuteWindow window = perMinute.get(killer.getUniqueId());
            if (window != null) {
                synchronized (window) {
                    long minute = now / 60000L;
                    long used = window.minuteStart == minute ? window.total : 0L;
                    if (used >= settings.maxXpPerMinute) {
                        return false;
                    }
                }
            }
        }

        return withinSameMobQuota(killer, victim, settings, now);
    }

    /**
     * 经验发放成功后记账，供后续判定使用。
     *
     * @param granted 实际发放的经验量，0 表示没发，直接忽略
     */
    public void commit(Player killer, LivingEntity victim, long granted, long now, Settings settings) {
        if (granted <= 0) {
            return;
        }

        if (settings.dedupeWindowSeconds > 0) {
            rewardedEntities.put(victim.getUniqueId(), now);
            pruneEntities(now, settings);
        }

        MinuteWindow window = perMinute.computeIfAbsent(killer.getUniqueId(), k -> new MinuteWindow());
        synchronized (window) {
            long minute = now / 60000L;
            if (window.minuteStart != minute) {
                window.minuteStart = minute;
                window.total = 0;
            }
            window.total += granted;
        }

        if (settings.sameMobWindowSeconds > 0 && settings.sameMobMaxKills > 0) {
            Deque<Long> stamps = recentByType.computeIfAbsent(sameMobKey(killer, victim), k -> new ArrayDeque<>());
            synchronized (stamps) {
                long cutoff = now - settings.sameMobWindowSeconds * 1000L;
                while (!stamps.isEmpty() && stamps.peekFirst() < cutoff) {
                    stamps.pollFirst();
                }
                stamps.addLast(now);
            }
        }
    }

    private String sameMobKey(Player killer, LivingEntity victim) {
        return killer.getUniqueId() + ":" + victim.getType().name();
    }

    private boolean withinSameMobQuota(Player killer, LivingEntity victim, Settings settings, long now) {
        if (settings.sameMobWindowSeconds <= 0 || settings.sameMobMaxKills <= 0) {
            return true;
        }
        Deque<Long> stamps = recentByType.get(sameMobKey(killer, victim));
        if (stamps == null) {
            return true;
        }
        long cutoff = now - settings.sameMobWindowSeconds * 1000L;
        synchronized (stamps) {
            int live = 0;
            for (Long stamp : stamps) {
                if (stamp >= cutoff) {
                    live++;
                }
            }
            return live < settings.sameMobMaxKills;
        }
    }

    /**
     * 按时间节流清理去重表，内存里始终只留窗口内的实体。
     * 原来按「表大小超过 4096」触发，意味着日常规模下永不清扫，
     * 只有农场刷到阈值才一次性删一批，峰值与抖动都不好控制。
     */
    private void pruneEntities(long now, Settings settings) {
        if (now - lastEntityPrune < ENTITY_PRUNE_INTERVAL_MILLIS) {
            return;
        }
        lastEntityPrune = now;
        long window = Math.max(1, settings.dedupeWindowSeconds);
        long cutoff = now - window * 1000L;
        rewardedEntities.entrySet().removeIf(e -> e.getValue() < cutoff);
    }

    public void clearPlayer(UUID uuid) {
        perMinute.remove(uuid);
        recentByType.keySet().removeIf(k -> k.startsWith(uuid.toString()));
    }
}
