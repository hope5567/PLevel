package cn.vos.plevel.mob;

import cn.vos.plevel.config.MobLevelSettings;
import cn.vos.plevel.config.Settings;
import cn.vos.plevel.level.LevelManager;
import cn.vos.plevel.world.WorldLevelManager;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextReplacementConfig;
import net.kyori.adventure.text.minimessage.MiniMessage;
import org.bukkit.NamespacedKey;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Tameable;
import org.bukkit.entity.Villager;
import org.bukkit.entity.WanderingTrader;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.CreatureSpawnEvent;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.Plugin;

/**
 * 怪物定级：生成瞬间按世界等级给一个等级，并把属性、命名牌一起定下来。
 *
 * 定级只发生在 {@link CreatureSpawnEvent}，且等级写进 PDC。
 * 这样每只怪一生只定一次级 —— 不会像「玩家靠近时重新调级」那样，
 * 同一只怪在不同玩家眼里强度不同，也不会存档重载后属性莫名其妙地再叠一遍。
 *
 * 属性用 {@code getDefaultValue()} 取原版基础值再乘算，而不是读 {@code getBaseValue()}。
 * 后者可能已经被别的插件改过，拿它当基数会让倍率越叠越离谱。
 */
public final class MobLeveler implements Listener {

    private static final MiniMessage MM = MiniMessage.miniMessage();

    private final LevelManager levels;
    private final WorldLevelManager world;
    private final NamespacedKey keyLevel;

    public MobLeveler(Plugin plugin, LevelManager levels, WorldLevelManager world) {
        this.levels = levels;
        this.world = world;
        this.keyLevel = new NamespacedKey(plugin, "mob-level");
    }

    public NamespacedKey levelKey() {
        return keyLevel;
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onSpawn(CreatureSpawnEvent event) {
        Settings s = levels.settings();
        MobLevelSettings cfg = s.mobLevel;
        if (!cfg.enabled) {
            return;
        }

        LivingEntity entity = event.getEntity();
        if (!eligible(entity, event.getSpawnReason(), cfg)) {
            return;
        }
        // 已经定过级的实体不再处理（插件重载、区块反复加载等场景）
        if (entity.getPersistentDataContainer().has(keyLevel, PersistentDataType.INTEGER)) {
            return;
        }

        apply(entity, cfg.rollLevel(world.level()), cfg);
    }

    /**
     * 判断这只实体该不该有等级。
     *
     * 村民与流浪商人不参与战斗，给它们挂个等级只会让交易界面莫名其妙；
     * 已驯服的宠物属于玩家资产，改了属性等于偷改玩家的东西。
     */
    private boolean eligible(LivingEntity entity, CreatureSpawnEvent.SpawnReason reason,
                             MobLevelSettings cfg) {
        if (entity instanceof Player || entity instanceof ArmorStand) {
            return false;
        }
        if (entity instanceof Villager || entity instanceof WanderingTrader) {
            return false;
        }
        if (entity instanceof Tameable tameable && tameable.isTamed()) {
            return false;
        }
        if (!cfg.skipSpawnReasons.isEmpty() && cfg.skipSpawnReasons.contains(reason)) {
            return false;
        }
        // 已有自定义名的通常是 MythicMobs / CraftEngine / 副本 Boss，
        // 它们的属性与名字由各自系统管理，核心不去覆盖
        return !(cfg.skipCustomNamed && entity.customName() != null);
    }

    private void apply(LivingEntity entity, int level, MobLevelSettings cfg) {
        entity.getPersistentDataContainer().set(keyLevel, PersistentDataType.INTEGER, level);

        scale(entity, Attribute.MAX_HEALTH, level, cfg.maxHealth);
        scale(entity, Attribute.ATTACK_DAMAGE, level, cfg.attackDamage);
        scale(entity, Attribute.ARMOR, level, cfg.armor);

        // 血量上限抬高了，当前血量也要跟上，否则新怪只有基础血量，
        // 玩家看到 95/95 的条却是按 20 血生成的状态
        AttributeInstance hp = entity.getAttribute(Attribute.MAX_HEALTH);
        if (hp != null) {
            try {
                entity.setHealth(hp.getValue());
            } catch (IllegalArgumentException ignored) {
                // 属性被服务端钳制时 setHealth 会拒绝，下次受伤会自愈
            }
        }

        if (cfg.nametagEnabled) {
            entity.customName(buildName(entity, level, cfg));
            entity.setCustomNameVisible(cfg.nametagAlwaysShow);
        }
    }

    private void scale(LivingEntity entity, Attribute attribute, int level, MobLevelSettings.Scaling cfg) {
        if (cfg == null || !cfg.active()) {
            return;
        }
        AttributeInstance inst = entity.getAttribute(attribute);
        if (inst == null) {
            return;
        }
        inst.setBaseValue(MobLevelSettings.scale(defaultOf(inst), level, cfg));
    }

    /**
     * 取该实体类型的原版默认属性值。
     *
     * 只能用 AttributeInstance 的这个重载：Attribute.getDefaultValue() 给的是
     * 玩家默认值（攻击 1.0），套到僵尸身上会把它削成玩家水平；getBaseValue()
     * 又可能已经被前序插件改过。它在 26.3 被标记废弃，但仍是唯一能拿到
     * 「实体类型默认值」的入口，官方尚未给出替代，因此单独隔离在这里。
     */
    @SuppressWarnings("deprecation")
    private static double defaultOf(AttributeInstance inst) {
        return inst.getDefaultValue();
    }

    /**
     * 渲染命名牌。
     *
     * %name% 用文本替换而不是字符串拼接，这样 format 里包在它外面的颜色标签
     * 仍然生效，同时原版生物名还能保持客户端语言翻译。
     */
    private Component buildName(LivingEntity entity, int level, MobLevelSettings cfg) {
        Component template;
        try {
            template = MM.deserialize(cfg.nametagFormat.replace("%level%", String.valueOf(level)));
        } catch (RuntimeException e) {
            template = Component.text("Lv." + level);
        }
        if (cfg.nametagFormat.contains("%name%")) {
            template = template.replaceText(TextReplacementConfig.builder()
                    .matchLiteral("%name%")
                    .replacement(originalName(entity))
                    .build());
        }
        return template;
    }

    /** 自定义名优先，否则用实体类型的翻译键，客户端会显示成玩家的语言。 */
    private Component originalName(LivingEntity entity) {
        Component custom = entity.customName();
        if (custom != null) {
            return custom;
        }
        return Component.translatable(entity.getType().translationKey());
    }

    /**
     * 读实体身上的等级。没定过级返回 0 —— 调用方据此决定是否按原配置发经验。
     */
    public int levelOf(Entity entity) {
        if (entity == null) {
            return 0;
        }
        Integer value = entity.getPersistentDataContainer().get(keyLevel, PersistentDataType.INTEGER);
        return value == null ? 0 : value;
    }
}
