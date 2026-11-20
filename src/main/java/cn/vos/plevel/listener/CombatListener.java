package cn.vos.plevel.listener;

import cn.vos.plevel.auth.AuthGate;
import cn.vos.plevel.config.Settings;
import cn.vos.plevel.level.AntiFarmGuard;
import cn.vos.plevel.level.LevelManager;
import cn.vos.plevel.mob.MobXpResolver;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDeathEvent;

/**
 * 击杀经验。只在 MONITOR 阶段读数据，不改掉落，避免和其他插件抢事件。
 */
public final class CombatListener implements Listener {

    private final LevelManager levels;
    private final MobXpResolver resolver;
    private final AntiFarmGuard guard;
    private final AuthGate authGate;
    private final ActivityListener activity;

    public CombatListener(LevelManager levels, MobXpResolver resolver,
                          AntiFarmGuard guard, AuthGate authGate, ActivityListener activity) {
        this.levels = levels;
        this.resolver = resolver;
        this.guard = guard;
        this.authGate = authGate;
        this.activity = activity;
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onDeath(EntityDeathEvent event) {
        LivingEntity victim = event.getEntity();
        Player killer = victim.getKiller();
        if (killer == null || !killer.isOnline()) {
            return;
        }

        Settings settings = levels.settings();
        if (!settings.killXpEnabled) {
            return;
        }

        long now = System.currentTimeMillis();
        if (!guard.allow(killer, victim, settings, authGate, activity, now)) {
            return;
        }

        long xp = resolver.resolve(victim);
        if (xp <= 0) {
            return;
        }

        long granted = levels.addXp(killer, xp, "kill:" + victim.getType().name());
        if (granted > 0) {
            guard.commit(killer, victim, granted, now, settings);
        }
    }
}
