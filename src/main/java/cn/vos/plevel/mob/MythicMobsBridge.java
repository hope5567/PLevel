package cn.vos.plevel.mob;

import org.bukkit.Bukkit;
import org.bukkit.entity.Entity;
import org.bukkit.plugin.Plugin;

import java.lang.reflect.Method;
import java.util.Optional;
import java.util.logging.Logger;

/**
 * MythicMobs 内部名桥。本服当前未安装，装了就自动生效，不装则完全跳过。
 */
public final class MythicMobsBridge {

    private final Logger log;
    private boolean active;
    private Method getMythicMobInstance;
    private Object mobManager;

    public MythicMobsBridge(Logger log) {
        this.log = log;
        this.active = init();
    }

    public boolean active() {
        return active;
    }

    private boolean init() {
        Plugin mm = Bukkit.getPluginManager().getPlugin("MythicMobs");
        if (mm == null) {
            return false;
        }
        try {
            ClassLoader cl = mm.getClass().getClassLoader();
            Class<?> bukkit = Class.forName("io.lumine.mythic.bukkit.MythicBukkit", true, cl);
            Object inst = bukkit.getMethod("inst").invoke(null);
            if (inst == null) {
                return false;
            }
            Object manager = inst.getClass().getMethod("getMobManager").invoke(inst);
            if (manager == null) {
                return false;
            }
            for (Method m : manager.getClass().getMethods()) {
                if ("getMythicMobInstance".equals(m.getName()) && m.getParameterCount() == 1) {
                    this.getMythicMobInstance = m;
                    break;
                }
            }
            if (getMythicMobInstance == null) {
                return false;
            }
            this.mobManager = manager;
            log.info("已接入 MythicMobs 实体识别");
            return true;
        } catch (Throwable t) {
            log.fine("接入 MythicMobs 识别失败，已跳过：" + t);
            return false;
        }
    }

    /** 返回内部名（如 SkeletonKing），失败返回 null。 */
    public String resolve(Entity entity) {
        if (!active) {
            return null;
        }
        try {
            Object activeMob = getMythicMobInstance.invoke(mobManager, entity);
            if (activeMob instanceof Optional<?> opt) {
                activeMob = opt.orElse(null);
            }
            if (activeMob == null) {
                return null;
            }
            Object type = activeMob.getClass().getMethod("getType").invoke(activeMob);
            if (type == null) {
                return null;
            }
            Object name = type.getClass().getMethod("getInternalName").invoke(type);
            return name == null ? null : name.toString();
        } catch (Throwable t) {
            return null;
        }
    }
}
