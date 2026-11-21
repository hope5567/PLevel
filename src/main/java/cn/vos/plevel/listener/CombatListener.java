package cn.vos.plevel.listener;

import cn.vos.plevel.auth.AuthGate;
import cn.vos.plevel.config.Settings;
import cn.vos.plevel.level.AntiFarmGuard;
import cn.vos.plevel.level.LevelManager;
import cn.vos.plevel.mob.MobLeveler;
import cn.vos.plevel.mob.MobXpResolver;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDeathEvent;

/**
 * 击杀经验。只在 MONITOR 阶段读数据，不改掉落，避免和其他插件抢事件。
 *
 * 怪物的等级在生成时已经算好并写进 PDC，这里只读出来做一次经验放大。
 * 没定过级的实体（村民、被跳过的自定义怪）等级为 0，按原配置发。
 */
public final class CombatListener implements Listener {

    private final LevelManager levels;
    private final MobXpResolver resolver;
    private final AntiFarmGuard guard;
    private final AuthGate authGate;
    private final ActivityListener activity;
    private final MobLeveler leveler;

    public CombatListener(LevelManager levels, MobXpResolver resolver,
                          AntiFarmGuard guard, AuthGate authGate, ActivityListener activity,
                          MobLeveler leveler) {
        this.levels = levels;
        this.resolver = resolver;
        this.guard = guard;
        this.authGate = authGate;
        this.activity = activity;
        this.leveler = leveler;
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

        String basis = settings.killXpBasis;
        int mobLevel = leveler.levelOf(victim);
        long xp;

        if ("mob-level-table".equalsIgnoreCase(basis)) {
            // 按怪物等级查表。没定过级的怪（村民、被跳过的自定义怪）不给经验，
            // 否则会出现「打村民也升级」。表里已经含了等级差异，不再乘等级倍率。
            if (mobLevel <= 0) {
                return;
            }
            var entry = settings.killXpMobTable.floorEntry(mobLevel);
            xp = entry == null ? 0L : entry.getValue();
        } else if ("curve".equalsIgnoreCase(basis)) {
            // 基准取「玩家本级升下一级所需」的固定比例，保证每级升级节奏一致
            int playerLevel = levels.levelOf(killer);
            long need = settings.curve.xpToNext(playerLevel, settings.maxLevel);
            xp = Math.round(need * settings.killXpPercent);
            if (xp > 0 && mobLevel > 0) {
                xp = Math.max(1L, Math.round(xp * settings.mobLevel.xpMultiplier(mobLevel)));
            }
        } else {
            xp = resolver.resolve(victim);
            if (xp > 0 && mobLevel > 0) {
                xp = Math.max(1L, Math.round(xp * settings.mobLevel.xpMultiplier(mobLevel)));
            }
        }

        if (xp <= 0) {
            return;
        }

        long granted = levels.addXp(killer, xp, "kill:" + victim.getType().name());
        if (granted > 0) {
            guard.commit(killer, victim, granted, now, settings);
        }
    }
}
