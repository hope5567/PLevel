package cn.vos.plevel.hud;

import cn.vos.plevel.config.Settings;
import cn.vos.plevel.data.PlayerData;
import cn.vos.plevel.util.Msg;
import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;

import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 等级进度条（BossBar 通道）。
 *
 * 只在数据真正变化时刷新，不做逐 tick 轮询 —— 进度条的内容由等级和当前经验
 * 决定，两者不变时刷新纯属浪费。玩家退出必须摘掉实体，否则 BossBar 会残留在
 * 客户端上直到重登。
 *
 * 颜色与样式是字符串配置，写错了回退到默认值而不是让插件起不来。
 */
public final class LevelBar {

    private final Msg msg;
    private final Map<UUID, BossBar> bars = new ConcurrentHashMap<>();

    public LevelBar(Msg msg) {
        this.msg = msg;
    }

    /** 进服或重载后创建并展示。重复调用等价于刷新。 */
    public void show(Player player, PlayerData data, Settings settings) {
        if (!settings.bossBarEnabled) {
            hide(player);
            return;
        }
        BossBar bar = bars.get(player.getUniqueId());
        if (bar == null) {
            bar = BossBar.bossBar(title(data, settings), progress(data, settings),
                    parseColor(settings.bossBarColor), parseStyle(settings.bossBarStyle));
            bars.put(player.getUniqueId(), bar);
            player.showBossBar(bar);
        }
        update(player, data, settings);
    }

    /** 数据变化后刷新。玩家还没有进度条时自动补建。 */
    public void update(Player player, PlayerData data, Settings settings) {
        if (!settings.bossBarEnabled || data == null) {
            return;
        }
        BossBar bar = bars.get(player.getUniqueId());
        if (bar == null) {
            show(player, data, settings);
            return;
        }
        bar.name(title(data, settings));
        bar.progress(progress(data, settings));
        bar.color(parseColor(settings.bossBarColor));
        bar.overlay(parseStyle(settings.bossBarStyle));
    }

    public void hide(Player player) {
        BossBar bar = bars.remove(player.getUniqueId());
        if (bar != null) {
            player.hideBossBar(bar);
        }
    }

    /** 重载配置时整体摘掉，由随后的重算重新按新配置创建。 */
    public void hideAll() {
        for (Player player : Bukkit.getOnlinePlayers()) {
            hide(player);
        }
        bars.clear();
    }

    private Component title(PlayerData data, Settings settings) {
        int level = data.level();
        boolean maxed = level >= settings.maxLevel;
        long needed = settings.curve.xpToNext(level, settings.maxLevel);
        double percent = percent(data, settings);

        String raw = msg.texts() == null ? "" : msg.texts().get(maxed ? "bossbar-max" : "bossbar");
        if (raw == null || raw.isEmpty()) {
            // messages.yml 里删掉了这个键时的兜底，避免出现空标题
            raw = maxed
                    ? "<green>%name% <yellow>Lv.%level%</yellow> <dark_gray>|</dark_gray> <gold>已满级"
                    : "<green>%name% <yellow>Lv.%level%</yellow> <dark_gray>|</dark_gray> <aqua>%progress%%";
        }
        return msg.render(raw,
                "level", level,
                "max_level", settings.maxLevel,
                "xp", data.xp(),
                "xp_needed", needed,
                "progress", String.format(Locale.ROOT, "%.1f", percent),
                "total_xp", data.totalXp());
    }

    private float progress(PlayerData data, Settings settings) {
        return (float) (percent(data, settings) / 100.0);
    }

    private double percent(PlayerData data, Settings settings) {
        if (data.level() >= settings.maxLevel) {
            return 100.0;
        }
        long needed = settings.curve.xpToNext(data.level(), settings.maxLevel);
        if (needed <= 0) {
            return 100.0;
        }
        return Math.max(0.0, Math.min(100.0, data.xp() * 100.0 / needed));
    }

    private static BossBar.Color parseColor(String raw) {
        try {
            return BossBar.Color.valueOf(raw == null ? "GREEN" : raw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            return BossBar.Color.GREEN;
        }
    }

    private static BossBar.Overlay parseStyle(String raw) {
        try {
            return BossBar.Overlay.valueOf(raw == null ? "PROGRESS" : raw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            return BossBar.Overlay.PROGRESS;
        }
    }
}
