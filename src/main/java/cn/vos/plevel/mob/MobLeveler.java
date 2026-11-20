package cn.vos.plevel.mob;

import cn.vos.plevel.config.MobLevelSettings;
import cn.vos.plevel.config.Settings;
import cn.vos.plevel.level.LevelManager;
import cn.vos.plevel.world.WorldLevelManager;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextReplacementConfig;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Bukkit;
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
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntitySpawnEvent;
import org.bukkit.event.world.ChunkLoadEvent;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.Plugin;
import org.bukkit.scheduler.BukkitTask;

import java.util.Locale;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.logging.Logger;

/**
 * 怪物定级：按世界等级给怪物一个等级，并把属性、命名牌一起定下来。
 *
 * 三条入口，覆盖「漏网」的怪（后两条移植自 LevelledMobs 的
 * EntitySpawnListener 与 ChunkLoadListener）：
 * <ol>
 *   <li>生成事件 —— 新刷出来的怪，主力路径</li>
 *   <li>区块加载 —— 服务器重启、玩家走过去时被加载的旧怪</li>
 *   <li>被攻击 —— 前两条都漏掉时的最后兜底</li>
 * </ol>
 * 三条路都靠 PDC 里的等级标记去重，因此一只怪只会被定级一次。
 *
 * 等级写进 PDC 而不是每次现算，是为了让同一只怪在任何玩家眼里强度一致，
 * 也不会因为区块反复加载而让属性越叠越高。
 *
 * 属性用 {@code getDefaultValue()} 取实体类型的原版基础值再乘算。
 * 不能用 {@code getBaseValue()}：那可能已被其他插件改过，拿来当基数会越乘越离谱；
 * 也不能用 {@code Attribute.getDefaultValue()}：那是玩家默认值，套到怪身上会把它削成玩家水平。
 */
public final class MobLeveler implements Listener {

    private static final MiniMessage MM = MiniMessage.miniMessage();
    private static final PlainTextComponentSerializer PLAIN = PlainTextComponentSerializer.plainText();

    /** 区块加载补定级的待办队列上限，防止传送时把内存撑爆。 */
    private static final int PENDING_LIMIT = 4096;

    private final Plugin plugin;
    private final LevelManager levels;
    private final WorldLevelManager world;
    private final Logger log;
    private final NamespacedKey keyLevel;
    private final Queue<LivingEntity> pendingChunk = new ConcurrentLinkedQueue<>();
    private BukkitTask drainTask;

    public MobLeveler(Plugin plugin, LevelManager levels, WorldLevelManager world, Logger log) {
        this.plugin = plugin;
        this.levels = levels;
        this.world = world;
        this.log = log;
        this.keyLevel = new NamespacedKey(plugin, "mob-level");
    }

    public NamespacedKey levelKey() {
        return keyLevel;
    }

    /** 启动每 tick 一次的补定级消费任务。 */
    public void start() {
        stop();
        drainTask = Bukkit.getScheduler().runTaskTimer(plugin, this::drainChunkQueue, 1L, 1L);
    }

    public void stop() {
        if (drainTask != null) {
            drainTask.cancel();
            drainTask = null;
        }
        pendingChunk.clear();
    }

    // ---------------- 入口一：生成 ----------------

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onSpawn(EntitySpawnEvent event) {
        MobLevelSettings cfg = levels.settings().mobLevel;
        if (!cfg.enabled) {
            return;
        }
        if (!(event.getEntity() instanceof LivingEntity entity)) {
            return;
        }

        CreatureSpawnEvent.SpawnReason reason = event instanceof CreatureSpawnEvent cse
                ? cse.getSpawnReason()
                : CreatureSpawnEvent.SpawnReason.CUSTOM;

        if (hasLevel(entity) || !eligible(entity, reason, cfg)) {
            return;
        }
        apply(entity, cfg.rollLevel(world.level()), cfg, reason, true);
    }

    // ---------------- 入口二：区块加载 ----------------

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onChunkLoad(ChunkLoadEvent event) {
        MobLevelSettings cfg = levels.settings().mobLevel;
        if (!cfg.enabled || !cfg.levelOnChunkLoad) {
            return;
        }
        // 新生成的地形里实体还没刷出来，交给生成事件
        if (event.isNewChunk()) {
            return;
        }
        if (pendingChunk.size() >= PENDING_LIMIT) {
            return;
        }
        for (Entity entity : event.getChunk().getEntities()) {
            if (entity instanceof LivingEntity living && !hasLevel(living)) {
                pendingChunk.offer(living);
            }
        }
    }

    /**
     * 每 tick 只处理固定数量，避免玩家传送进密集区域时一次性遍历上千实体。
     * 队列里已经定过级、或已经不存在的实体会被直接丢弃。
     */
    private void drainChunkQueue() {
        if (pendingChunk.isEmpty()) {
            return;
        }
        MobLevelSettings cfg = levels.settings().mobLevel;
        if (!cfg.enabled) {
            pendingChunk.clear();
            return;
        }
        int limit = cfg.chunkLoadBatch;
        for (int i = 0; i < limit; i++) {
            LivingEntity entity = pendingChunk.poll();
            if (entity == null) {
                return;
            }
            if (!entity.isValid() || hasLevel(entity)) {
                continue;
            }
            if (!eligible(entity, CreatureSpawnEvent.SpawnReason.CUSTOM, cfg)) {
                continue;
            }
            apply(entity, cfg.rollLevel(world.level()), cfg,
                    CreatureSpawnEvent.SpawnReason.CUSTOM, false);
        }
    }

    // ---------------- 入口三：被攻击 ----------------

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onDamage(EntityDamageByEntityEvent event) {
        MobLevelSettings cfg = levels.settings().mobLevel;
        if (!cfg.enabled || !cfg.levelOnDamage) {
            return;
        }
        if (!(event.getEntity() instanceof LivingEntity victim)) {
            return;
        }
        // 这一下已经把它打死了，别再给尸体加等级和血量
        if (victim.isDead() || !victim.isValid()) {
            return;
        }
        if (hasLevel(victim) || !eligible(victim, CreatureSpawnEvent.SpawnReason.CUSTOM, cfg)) {
            return;
        }
        apply(victim, cfg.rollLevel(world.level()), cfg,
                CreatureSpawnEvent.SpawnReason.CUSTOM, false);
    }

    // ---------------- 判定与写入 ----------------

    private boolean hasLevel(Entity entity) {
        return entity.getPersistentDataContainer().has(keyLevel, PersistentDataType.INTEGER);
    }

    /**
     * 判断这只实体该不该有等级。
     *
     * 村民与流浪商人不参与战斗，给它们挂等级只会让交易界面莫名其妙；
     * 已驯服的宠物属于玩家资产，改属性等于偷改玩家的东西。
     */
    private boolean eligible(LivingEntity entity, CreatureSpawnEvent.SpawnReason reason,
                             MobLevelSettings cfg) {
        if (entity instanceof Player || entity instanceof ArmorStand) {
            return false;
        }
        if (entity instanceof Villager || entity instanceof WanderingTrader) {
            debug(cfg, "skip " + entity.getType() + "：村民/商人");
            return false;
        }
        if (entity instanceof Tameable tameable && tameable.isTamed()) {
            debug(cfg, "skip " + entity.getType() + "：已驯服");
            return false;
        }
        if (!cfg.skipSpawnReasons.isEmpty() && cfg.skipSpawnReasons.contains(reason)) {
            debug(cfg, "skip " + entity.getType() + "：spawnReason=" + reason + " 在跳过表里");
            return false;
        }
        // 已有自定义名的通常是 MythicMobs / CraftEngine / 副本 Boss / 血条插件。
        // 默认不跳过，否则一旦有插件给每只怪设名字，整套功能就等于关闭；
        // 装了自带属性体系的插件时再把它打开。
        if (cfg.skipCustomNamed && entity.customName() != null) {
            debug(cfg, "skip " + entity.getType() + "：已有自定义名 \""
                    + PLAIN.serialize(entity.customName()) + "\"");
            return false;
        }
        return true;
    }

    /**
     * @param heal true 表示把当前血量补满（新生成的怪），
     *             false 表示只抬高上限、保留当前血量（区块补定级与被攻击兜底）。
     *             后者很重要：把打了一半的怪瞬间补满，玩家会以为遇到回血挂。
     */
    private void apply(LivingEntity entity, int level, MobLevelSettings cfg,
                       CreatureSpawnEvent.SpawnReason reason, boolean heal) {
        entity.getPersistentDataContainer().set(keyLevel, PersistentDataType.INTEGER, level);

        double hp = scaleAttribute(entity, Attribute.MAX_HEALTH, level, cfg.maxHealth);
        double atk = scaleAttribute(entity, Attribute.ATTACK_DAMAGE, level, cfg.attackDamage);
        double armor = scaleAttribute(entity, Attribute.ARMOR, level, cfg.armor);

        AttributeInstance hpInst = entity.getAttribute(Attribute.MAX_HEALTH);
        if (hpInst != null) {
            double max = hpInst.getValue();
            try {
                if (heal) {
                    entity.setHealth(max);
                } else if (entity.getHealth() > max) {
                    entity.setHealth(max);
                }
            } catch (IllegalArgumentException ignored) {
                // 属性被服务端钳制时 setHealth 会拒绝，下次受伤会自愈
            }
        }

        if (cfg.nametagEnabled) {
            entity.customName(buildName(entity, level, cfg));
            entity.setCustomNameVisible(cfg.nametagAlwaysShow);
        }

        debug(cfg, "level " + entity.getType() + " reason=" + reason
                + " world=" + world.level() + " -> Lv." + level
                + " | max-health=" + fmt(hp) + " attack=" + fmt(atk) + " armor=" + fmt(armor)
                + " | heal=" + heal + " | nametag=" + (cfg.nametagEnabled ? "on" : "off"));
    }

    /** 缩放一条属性，返回缩放后的值；没这条属性或规则关闭时返回 -1。 */
    private double scaleAttribute(LivingEntity entity, Attribute attribute, int level,
                                  MobLevelSettings.Scaling cfg) {
        if (cfg == null || !cfg.active()) {
            return -1;
        }
        AttributeInstance inst = entity.getAttribute(attribute);
        if (inst == null) {
            return -1;
        }
        double scaled = MobLevelSettings.scale(defaultOf(inst), level, cfg);
        inst.setBaseValue(scaled);
        return scaled;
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

    /** 给诊断命令用：把这只怪的关键状态拼成一行。 */
    public String describe(Entity entity) {
        Integer stored = entity.getPersistentDataContainer().get(keyLevel, PersistentDataType.INTEGER);
        Component name = entity.customName();
        String health = "?";
        if (entity instanceof LivingEntity living) {
            AttributeInstance hp = living.getAttribute(Attribute.MAX_HEALTH);
            if (hp != null) {
                health = fmt(hp.getValue());
            }
        }
        return "type=" + entity.getType()
                + " level=" + (stored == null ? "未定级" : stored)
                + " max-health=" + health
                + " nametag=" + (name == null ? "无" : "\"" + PLAIN.serialize(name) + "\"")
                + " pending=" + pendingChunk.size();
    }

    private void debug(MobLevelSettings cfg, String message) {
        if (cfg.debug) {
            log.info("[mob-level] " + message);
        }
    }

    private static String fmt(double value) {
        if (value < 0) {
            return "off";
        }
        return String.format(Locale.ROOT, "%.1f", value);
    }
}
