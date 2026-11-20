package cn.vos.plevel.mob;

import cn.vos.plevel.config.Settings;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.LivingEntity;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.Plugin;

import java.util.Locale;
import java.util.logging.Logger;

/**
 * 击杀经验定价。
 *
 * 解析顺序（命中即返回）：
 *   1. PDC plevel:xp        直接指定经验，优先级最高
 *   2. PDC plevel:mob-id    自定义怪 id，查 kill-xp.custom 表
 *   3. CraftEngine 实体 id  查同一张表
 *   4. MythicMobs 内部名     查同一张表
 *   5. 自定义名精确匹配      默认关闭
 *   6. EntityType 表        原版生物兜底
 *
 * 主推 PDC：写标签不依赖任何插件 API，副本、命令方块、自定义怪生成器都能用。
 */
public final class MobXpResolver {

    private final Plugin plugin;
    private final Logger log;
    private final CraftEngineBridge craftEngine;
    private final MythicMobsBridge mythicMobs;

    private volatile Settings settings;
    private String cachedXpKeyName;
    private NamespacedKey cachedXpKey;
    private String cachedMobIdKeyName;
    private NamespacedKey cachedMobIdKey;

    public MobXpResolver(Plugin plugin, Settings settings, Logger log) {
        this.plugin = plugin;
        this.log = log;
        this.settings = settings;
        this.craftEngine = new CraftEngineBridge(log);
        this.mythicMobs = new MythicMobsBridge(log);
    }

    public void settings(Settings settings) {
        this.settings = settings;
    }

    public CraftEngineBridge craftEngineBridge() {
        return craftEngine;
    }

    public MythicMobsBridge mythicMobsBridge() {
        return mythicMobs;
    }

    private NamespacedKey xpKey() {
        String name = settings.pdcXpKey;
        if (!name.equals(cachedXpKeyName)) {
            cachedXpKey = new NamespacedKey(plugin, name.toLowerCase(Locale.ROOT));
            cachedXpKeyName = name;
        }
        return cachedXpKey;
    }

    private NamespacedKey mobIdKey() {
        String name = settings.pdcMobIdKey;
        if (!name.equals(cachedMobIdKeyName)) {
            cachedMobIdKey = new NamespacedKey(plugin, name.toLowerCase(Locale.ROOT));
            cachedMobIdKeyName = name;
        }
        return cachedMobIdKey;
    }

    /** 返回该生物应给的经验，0 表示不给。 */
    public long resolve(LivingEntity entity) {
        Settings s = settings;

        if (s.pdcEnabled) {
            Long direct = readPdcXp(entity);
            if (direct != null) {
                return Math.max(0L, direct);
            }
            String mobId = readPdcMobId(entity);
            if (mobId != null) {
                Long value = s.customXp.get(mobId.toLowerCase(Locale.ROOT));
                if (value != null) {
                    return value;
                }
                log.fine("自定义怪 id 未在 kill-xp.custom 中配置：" + mobId);
            }
        }

        if (s.craftEngineEnabled && craftEngine.active()) {
            String id = craftEngine.resolve(entity);
            if (id != null) {
                Long value = s.customXp.get(id.toLowerCase(Locale.ROOT));
                if (value != null) {
                    return value;
                }
            }
        }

        if (s.mythicMobsEnabled && mythicMobs.active()) {
            String id = mythicMobs.resolve(entity);
            if (id != null) {
                Long value = s.customXp.get((s.mythicMobsPrefix + id).toLowerCase(Locale.ROOT));
                if (value == null) {
                    value = s.customXp.get(id.toLowerCase(Locale.ROOT));
                }
                if (value != null) {
                    return value;
                }
            }
        }

        if (s.nameMatchEnabled) {
            // getCustomName() 与 ChatColor 在 26.3 已废弃，改读 Adventure 组件再取纯文本
            var custom = entity.customName();
            if (custom != null) {
                String plain = PlainTextComponentSerializer.plainText().serialize(custom);
                Long value = s.nameXp.get(plain);
                if (value != null) {
                    return value;
                }
            }
        }

        Long base = s.mobXp.get(entity.getType());
        return base != null ? base : s.defaultKillXp;
    }

    private Long readPdcXp(LivingEntity entity) {
        PersistentDataContainer pdc = entity.getPersistentDataContainer();
        NamespacedKey key = xpKey();
        try {
            if (pdc.has(key, PersistentDataType.INTEGER)) {
                Integer v = pdc.get(key, PersistentDataType.INTEGER);
                return v == null ? null : v.longValue();
            }
            if (pdc.has(key, PersistentDataType.STRING)) {
                String raw = pdc.get(key, PersistentDataType.STRING);
                return raw == null ? null : Long.parseLong(raw.trim());
            }
            if (pdc.has(key, PersistentDataType.LONG)) {
                return pdc.get(key, PersistentDataType.LONG);
            }
        } catch (RuntimeException e) {
            log.fine("读取 plevel:" + settings.pdcXpKey + " 失败：" + e);
        }
        return null;
    }

    private String readPdcMobId(LivingEntity entity) {
        PersistentDataContainer pdc = entity.getPersistentDataContainer();
        NamespacedKey key = mobIdKey();
        try {
            if (pdc.has(key, PersistentDataType.STRING)) {
                return pdc.get(key, PersistentDataType.STRING);
            }
        } catch (RuntimeException e) {
            log.fine("读取 plevel:" + settings.pdcMobIdKey + " 失败：" + e);
        }
        return null;
    }
}
