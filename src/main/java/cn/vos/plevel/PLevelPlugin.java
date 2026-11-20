package cn.vos.plevel;

import cn.vos.plevel.api.PLevelApi;
import cn.vos.plevel.attr.AttributeManager;
import cn.vos.plevel.auth.AuthGate;
import cn.vos.plevel.command.PLevelCommand;
import cn.vos.plevel.config.Settings;
import cn.vos.plevel.config.Texts;
import cn.vos.plevel.data.DataStore;
import cn.vos.plevel.data.SqliteStorage;
import cn.vos.plevel.data.Storage;
import cn.vos.plevel.data.YamlStorage;
import cn.vos.plevel.feedback.XpFeedback;
import cn.vos.plevel.hud.LevelBar;
import cn.vos.plevel.level.AntiFarmGuard;
import cn.vos.plevel.level.LevelManager;
import cn.vos.plevel.listener.ActivityListener;
import cn.vos.plevel.listener.CombatListener;
import cn.vos.plevel.listener.ConnectionListener;
import cn.vos.plevel.listener.GatherListener;
import cn.vos.plevel.mob.MobXpResolver;
import cn.vos.plevel.papi.PLevelExpansion;
import cn.vos.plevel.util.Msg;
import org.bukkit.Bukkit;
import org.bukkit.command.PluginCommand;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;

import java.io.File;
import java.util.logging.Level;

/**
 * PLevel 主类。
 *
 * 装配顺序：配置 → 存储 → 缓存 → 属性 → 等级业务 → 监听器 → 命令 → PAPI。
 * 关服时先摘属性 modifier，再冲刷数据，保证血量存档里不残留本插件的加成。
 */
public final class PLevelPlugin extends JavaPlugin {

    private Settings settings;
    private Msg msg;
    private XpFeedback feedback;
    private LevelBar bar;
    private Storage storage;
    private DataStore store;
    private AttributeManager attributes;
    private LevelManager levels;
    private MobXpResolver resolver;
    private AuthGate authGate;
    private ActivityListener activity;
    private AntiFarmGuard guard;
    private PLevelExpansion expansion;
    private BukkitTask flushTask;

    @Override
    public void onEnable() {
        saveDefaultConfig();

        settings = Settings.load(getConfig(), getLogger());
        msg = new Msg(loadTexts());
        feedback = new XpFeedback(msg);
        bar = new LevelBar(msg);
        attributes = new AttributeManager(this);

        storage = createStorage();
        if (storage == null) {
            getLogger().severe("存储初始化失败且未启用 YAML 兜底，插件将被禁用");
            getServer().getPluginManager().disablePlugin(this);
            return;
        }

        store = new DataStore(storage, settings.startLevel, getLogger());
        levels = new LevelManager(this, store, attributes, msg, feedback, bar, settings);
        authGate = new AuthGate(getLogger());
        activity = new ActivityListener();
        guard = new AntiFarmGuard();
        resolver = new MobXpResolver(this, settings, getLogger());

        getServer().getPluginManager().registerEvents(activity, this);
        getServer().getPluginManager().registerEvents(
                new GatherListener(levels, authGate), this);
        getServer().getPluginManager().registerEvents(
                new ConnectionListener(this, levels, attributes, store, guard, bar), this);
        getServer().getPluginManager().registerEvents(
                new CombatListener(levels, resolver, guard, authGate, activity), this);

        PluginCommand command = getCommand("plevel");
        if (command != null) {
            PLevelCommand executor = new PLevelCommand(this, levels, msg);
            command.setExecutor(executor);
            command.setTabCompleter(executor);
        }

        registerPlaceholderExpansion();

        long interval = Math.max(5, settings.flushIntervalSeconds) * 20L;
        flushTask = getServer().getScheduler().runTaskTimer(this, () -> store.flushAll(), interval, interval);

        // 热重载场景：此时可能已有玩家在线，补一次属性
        getServer().getScheduler().runTaskLater(this, () -> levels.reapplyAllOnline(), 20L);

        PLevelApi.init(this);

        getLogger().info("PLevel 已启用 | 存储 " + storage.describe()
                + " | 等级上限 " + settings.maxLevel
                + " | 属性加成 " + (settings.attrEnabled ? "开启" : "关闭")
                + " | 击杀经验 " + (settings.killXpEnabled ? "开启" : "关闭"));
    }

    @Override
    public void onDisable() {
        if (flushTask != null) {
            flushTask.cancel();
            flushTask = null;
        }
        if (bar != null) {
            bar.hideAll();
        }
        if (attributes != null) {
            for (Player p : Bukkit.getOnlinePlayers()) {
                attributes.remove(p);
            }
        }
        if (expansion != null) {
            try {
                expansion.unregister();
            } catch (Throwable ignored) {
                // PAPI 已先于本插件卸载时忽略
            }
            expansion = null;
        }
        if (store != null) {
            store.shutdown();
            store = null;
        }
        PLevelApi.init(null);
        getLogger().info("PLevel 已关闭");
    }

    private Texts loadTexts() {
        File file = new File(getDataFolder(), "messages.yml");
        if (!file.exists()) {
            saveResource("messages.yml", false);
        }
        return Texts.load(file, getLogger());
    }

    private Storage createStorage() {
        File folder = getDataFolder();
        if (!folder.exists() && !folder.mkdirs()) {
            getLogger().severe("无法创建插件数据目录：" + folder.getAbsolutePath());
            return null;
        }

        if ("yaml".equals(settings.storageType)) {
            try {
                return new YamlStorage(new File(folder, settings.yamlFolder));
            } catch (RuntimeException e) {
                getLogger().log(Level.SEVERE, "YAML 存储初始化失败", e);
                return null;
            }
        }

        try {
            return new SqliteStorage(new File(folder, settings.sqliteFile));
        } catch (Throwable t) {
            getLogger().log(Level.SEVERE, "SQLite 存储初始化失败", t);
            if (settings.fallbackToYaml) {
                getLogger().warning("已降级到 YAML 存储（数据不会自动迁移，建议排查驱动问题）");
                try {
                    return new YamlStorage(new File(folder, settings.yamlFolder));
                } catch (RuntimeException e) {
                    getLogger().log(Level.SEVERE, "YAML 兜底也失败", e);
                    return null;
                }
            }
            return null;
        }
    }

    private void registerPlaceholderExpansion() {
        if (getServer().getPluginManager().getPlugin("PlaceholderAPI") == null) {
            getLogger().info("未检测到 PlaceholderAPI，跳过变量注册");
            return;
        }
        try {
            // getDescription() 在 leaf-api 26.3 已废弃，改用 PluginMeta
            expansion = new PLevelExpansion(levels, getPluginMeta().getVersion());
            if (expansion.register()) {
                getLogger().info("已注册 PAPI 变量 %plevel_*%");
            } else {
                getLogger().warning("PAPI 变量注册失败（可能已存在同名扩展）");
            }
        } catch (Throwable t) {
            getLogger().log(Level.WARNING, "注册 PAPI 扩展失败", t);
            expansion = null;
        }
    }

    /**
     * 重载配置。存储后端不在这里切换 —— 换 storage.type 必须重启。
     */
    public boolean reloadEverything() {
        try {
            reloadConfig();
            Settings fresh = Settings.load(getConfig(), getLogger());
            this.settings = fresh;
            levels.settings(fresh);
            resolver.settings(fresh);
            msg.texts(loadTexts());
            // 先摘掉旧进度条，再按新配置重算重建，避免样式/开关改动后残留旧条
            bar.hideAll();
            levels.reapplyAllOnline();
            getLogger().info("配置已重载");
            return true;
        } catch (Throwable t) {
            getLogger().log(Level.SEVERE, "重载配置失败，保留原配置", t);
            return false;
        }
    }

    public Settings settings() {
        return settings;
    }

    public LevelManager levelManager() {
        return levels;
    }

    public AttributeManager attributeManager() {
        return attributes;
    }

    public MobXpResolver mobResolver() {
        return resolver;
    }

    public Msg messages() {
        return msg;
    }
}
