package cn.vos.plevel.auth;

import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

import java.lang.reflect.Method;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Logger;

/**
 * AuthMe 登录门。
 *
 * 用反射而不是编译期依赖，这样 AuthMe 被移除或版本变动时插件不会因为
 * NoClassDefFoundError 起不来。任何异常都倾向于放行（返回 true），
 * 宁可少拦一次，也不要因为登录校验把正常玩家挡在经验之外。
 */
public final class AuthGate {

    private final boolean available;
    private final Logger log;
    private Object apiInstance;
    private Method isAuthenticated;
    private final Set<UUID> confirmed = ConcurrentHashMap.newKeySet();

    public AuthGate(Logger log) {
        this.log = log;
        this.available = init();
    }

    private boolean init() {
        Plugin authMe = Bukkit.getPluginManager().getPlugin("AuthMe");
        if (authMe == null) {
            log.info("未检测到 AuthMe，跳过登录校验");
            return false;
        }
        try {
            Class<?> api = Class.forName("fr.xephi.authme.api.v3.AuthMeApi", true, authMe.getClass().getClassLoader());
            this.apiInstance = api.getMethod("getInstance").invoke(null);
            if (apiInstance == null) {
                log.warning("AuthMe API 实例为空，跳过登录校验");
                return false;
            }
            this.isAuthenticated = api.getMethod("isAuthenticated", Player.class);
            log.info("已接入 AuthMe 登录校验");
            return true;
        } catch (Throwable t) {
            log.warning("接入 AuthMe API 失败，跳过登录校验：" + t);
            return false;
        }
    }

    public boolean available() {
        return available;
    }

    /** 收到 AuthMe 登录事件时标记，跳过后续反射开销。 */
    public void markAuthenticated(UUID uuid) {
        confirmed.add(uuid);
    }

    public void forget(UUID uuid) {
        confirmed.remove(uuid);
    }

    public boolean isAuthenticated(Player player) {
        if (!available) {
            return true;
        }
        if (confirmed.contains(player.getUniqueId())) {
            return true;
        }
        try {
            Object result = isAuthenticated.invoke(apiInstance, player);
            return result instanceof Boolean b ? b : true;
        } catch (Throwable t) {
            return true;
        }
    }

    public void clear() {
        confirmed.clear();
    }
}
