package cn.vos.plevel.mob;

import org.bukkit.Bukkit;
import org.bukkit.entity.Entity;
import org.bukkit.plugin.Plugin;

import java.lang.reflect.Method;
import java.util.Optional;
import java.util.logging.Logger;

/**
 * CraftEngine 实体 id 桥。
 *
 * CE 是 Paper 插件，类加载器隔离，编译期拿不到它的类，只能反射。
 * 任何一步失败都静默降级 —— 本服 CE 当前没有自定义实体内容，
 * 这条链路只是「装了就自动识别」的增益，不能成为主路径。
 */
public final class CraftEngineBridge {

    private final Logger log;
    private boolean active;
    private Method adaptMethod;
    private Object entityManager;
    private Method getEntityId;

    public CraftEngineBridge(Logger log) {
        this.log = log;
        this.active = init();
    }

    public boolean active() {
        return active;
    }

    private boolean init() {
        Plugin ce = Bukkit.getPluginManager().getPlugin("CraftEngine");
        if (ce == null) {
            return false;
        }
        try {
            ClassLoader cl = ce.getClass().getClassLoader();

            Class<?> adaptor = Class.forName("net.momirealms.craftengine.bukkit.api.BukkitAdaptor", true, cl);
            for (Method m : adaptor.getMethods()) {
                if ("adapt".equals(m.getName()) && m.getParameterCount() == 1
                        && m.getParameterTypes()[0].equals(Entity.class)) {
                    this.adaptMethod = m;
                    break;
                }
            }
            if (adaptMethod == null) {
                return false;
            }

            Class<?> cePlugin = Class.forName("net.momirealms.craftengine.bukkit.plugin.BukkitCraftEngine", true, cl);
            Object instance = cePlugin.getMethod("instance").invoke(null);
            if (instance == null) {
                return false;
            }
            Object manager = instance.getClass().getMethod("entityManager").invoke(instance);
            if (manager == null) {
                return false;
            }
            for (Method m : manager.getClass().getMethods()) {
                if ("getEntityId".equals(m.getName()) && m.getParameterCount() == 1) {
                    this.getEntityId = m;
                    break;
                }
            }
            if (getEntityId == null) {
                return false;
            }
            this.entityManager = manager;
            log.info("已接入 CraftEngine 实体识别");
            return true;
        } catch (Throwable t) {
            // CE 版本差异很常见，这里只记一句 debug 级别信息，不刷屏
            log.fine("接入 CraftEngine 实体识别失败，已跳过：" + t);
            return false;
        }
    }

    /** 返回形如 shadow_knight 或 namespace:path 的 id，失败返回 null。 */
    public String resolve(Entity entity) {
        if (!active) {
            return null;
        }
        try {
            Object adapted = adaptMethod.invoke(null, entity);
            if (adapted == null) {
                return null;
            }
            Object key = getEntityId.invoke(entityManager, adapted);
            if (key == null) {
                return null;
            }
            Object unwrapped = key instanceof Optional<?> opt ? opt.orElse(null) : key;
            return unwrapped == null ? null : unwrapped.toString();
        } catch (Throwable t) {
            return null;
        }
    }
}
