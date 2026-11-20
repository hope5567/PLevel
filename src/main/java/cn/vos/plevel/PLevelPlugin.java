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
import cn.vos.plevel.mob.MobLeveler;
import cn.vos.plevel.mob.MobXpResolver;
import cn.vos.plevel.papi.PLevelExpansion;
import cn.vos.plevel.util.Msg;
import cn.vos.plevel.world.WorldLevelManager;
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
    private WorldLevelManager worldLevel;
    private MobLeveler mobLeveler;
    private PLevelExpansion expansion;
    private BukkitTask flushTask;
    private BukkitTask worldLevelTask;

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

        // 世界等级要先于怪物定级器构建：定级器每次生成都要读它的当前值
        worldLevel = new WorldLevelManager(store, levels, msg, getLogger(), settings.worldLevel);
        mobLeveler = new MobLeveler(this, levels, worldLevel, getLogger());

        getServer().getPluginManager().registerEvents(activity, this);
        getServer().getPluginManager().registerEvents(mobLeveler, this);
        getServer().getPluginManager().registerEvents(
                new GatherListener(levels, authGate), this);
        getServer().getPluginManager().registerEvents(
                new ConnectionListener(this, levels, attributes, store, guard, bar), this);
        getServer().getPluginManager().registerEvents(
                new CombatListener(levels, resolver, guard, authGate, activity, mobLeveler), this);
        mobLeveler.start();

        PluginCommand command = getCommand("plevel");
        if (command != null) {
            PLevelCommand executor = new PLevelCommand(this, levels, msg);
            command.setExecutor(executor);
            command.setTabCompleter(executor);
        }

        registerPlaceholderExpansion();

        long interval = Math.max(5, settings.flushIntervalSeconds) * 20L;
        flushTask = getServer().getScheduler().runTaskTimer(this, () -> store.flushAll(), interval, interval);

        // 世界等级按在线玩家等级统计定期重算。首次延迟 10 秒，给玩家进服的时间，
        // 否则刚开服在线人数为 0，统计样本不足会一直卡在初始值
        if (settings.worldLevel.enabled) {
            long recalcInterval = Math.max(30, settings.worldLevel.recalcSeconds) * 20L;
            worldLevelTask = getServer().getScheduler().runTaskTimer(this,
                    () -> worldLevel.recalc(), 200L, recalcInterval);
        }

        // 热重载场景：此时可能已有玩家在线，补一次属性
        getServer().getScheduler().runTaskLater(this, () -> levels.reapplyAllOnline(), 20L);

        PLevelApi.init(this);

        // 阈值表写得比玩家等级上限还高时，后面的档位永远到不了，提前说清楚
        var wl = settings.worldLevel;
        if (wl.enabled && !wl.thresholds.isEmpty()) {
            int highest = wl.thresholds.get(wl.thresholds.size() - 1);
            int reachable = wl.reachableMax(settings.maxLevel);
            if (reachable < wl.max) {
                getLogger().warning("world-level.thresholds 最高门槛(" + highest
                        + ") 高于 settings.max-level(" + settings.maxLevel
                        + ")，世界等级实际只能到 " + reachable + "/" + wl.max
                        + "；要让 WL" + (reachable + 1) + " 以上生效，请提高 settings.max-level");
            }
        }

        getLogger().info("PLevel 已启用 | 存储 " + storage.describe()
                + " | 等级上限 " + settings.maxLevel
                + " | 属性加成 " + (settings.attrEnabled ? "开启" : "关闭")
                + " | 击杀经验 " + (settings.killXpEnabled ? "开启" : "关闭")
                + " | 世界等级 " + (settings.worldLevel.enabled
                        ? worldLevel.level() + "/" + settings.worldLevel.reachableMax(settings.maxLevel)
                        : "关闭（按 0 计算）")
                + " | 怪物等级 " + (settings.mobLevel.enabled
                        ? worldLevel.mobMinLevel() + "~" + worldLevel.mobMaxLevel() + " 级"
                                + " | 跳过自定义名=" + settings.mobLevel.skipCustomNamed
                                + " | 区块补正=" + settings.mobLevel.levelOnChunkLoad
                                + " | 攻击补正=" + settings.mobLevel.levelOnDamage
                                + (settings.mobLevel.debug ? " | debug=on" : "")
                        : "关闭"));
    }

    @Override
    public void onDisable() {
        if (flushTask != null) {
            flushTask.cancel();
            flushTask = null;
        }
        if (worldLevelTask != null) {
            worldLevelTask.cancel();
            worldLevelTask = null;
        }
        if (bar != null) {
            bar.hideAll();
        }
        if (mobLeveler != null) {
            mobLeveler.stop();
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
            expansion = new PLevelExpansion(levels, worldLevel, getPluginMeta().getVersion());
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
            worldLevel.settings(fresh.worldLevel);
            msg.texts(loadTexts());
            // 先摘掉旧进度条，再按新配置重算重建，避免样式/开关改动后残留旧条
            bar.hideAll();

            // 上限调低时先把世界等级压回范围，再按新刻度重算一次
            worldLevel.clampToMax();
            worldLevel.recalc();
            restartWorldLevelTask(fresh);

            levels.reapplyAllOnline();
            getLogger().info("配置已重载 | 世界等级 " + worldLevel.level());
            return true;
        } catch (Throwable t) {
            getLogger().log(Level.SEVERE, "重载配置失败，保留原配置", t);
            return false;
        }
    }

    /** 重载后按新的重算间隔重建定时任务；开关关掉时只取消、不重建。 */
    private void restartWorldLevelTask(Settings s) {
        if (worldLevelTask != null) {
            worldLevelTask.cancel();
            worldLevelTask = null;
        }
        if (!s.worldLevel.enabled) {
            return;
        }
        long recalcInterval = Math.max(30, s.worldLevel.recalcSeconds) * 20L;
        worldLevelTask = getServer().getScheduler().runTaskTimer(this,
                () -> worldLevel.recalc(), recalcInterval, recalcInterval);
    }

    public Settings settings() {
        return settings;
    }

    public LevelManager levelManager() {
        return levels;
    }

    public WorldLevelManager worldLevel() {
        return worldLevel;
    }

    public MobLeveler mobLeveler() {
        return mobLeveler;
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
