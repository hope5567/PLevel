package cn.vos.plevel.papi;

import cn.vos.plevel.data.PlayerData;
import cn.vos.plevel.level.LevelManager;
import cn.vos.plevel.world.WorldLevelManager;
import me.clip.placeholderapi.expansion.PlaceholderExpansion;
import org.bukkit.OfflinePlayer;
import org.jetbrains.annotations.NotNull;

import java.util.Locale;

/**
 * PAPI 变量。标识符固定小写 plevel，大小写敏感。
 *
 * 玩家级：
 * %plevel_level% %plevel_xp% %plevel_xp_needed% %plevel_progress%
 * %plevel_total_xp% %plevel_max_level% %plevel_is_max%
 *
 * 服务器级（与玩家无关）：
 * %plevel_world_level% %plevel_mob_min_level% %plevel_mob_max_level%
 */
public final class PLevelExpansion extends PlaceholderExpansion {

    private final LevelManager levels;
    private final WorldLevelManager world;
    private final String version;

    public PLevelExpansion(LevelManager levels, WorldLevelManager world, String version) {
        this.levels = levels;
        this.world = world;
        this.version = version;
    }

    @Override
    public @NotNull String getIdentifier() {
        return "plevel";
    }

    @Override
    public @NotNull String getAuthor() {
        return "VOS-User";
    }

    @Override
    public @NotNull String getVersion() {
        return version;
    }

    @Override
    public boolean persist() {
        return true;
    }

    @Override
    public String onRequest(OfflinePlayer player, @NotNull String params) {
        String key = params.toLowerCase(Locale.ROOT);

        // 服务器级变量不依赖玩家，控制台解析时 player 可能为 null
        switch (key) {
            case "world_level" -> {
                return String.valueOf(world.level());
            }
            case "mob_min_level" -> {
                return String.valueOf(world.mobMinLevel());
            }
            case "mob_max_level" -> {
                return String.valueOf(world.mobMaxLevel());
            }
            default -> {
                // 继续走玩家级解析
            }
        }

        if (player == null || player.getUniqueId() == null) {
            return "";
        }

        PlayerData data = levels.store().peek(player.getUniqueId());
        if (data == null) {
            // 离线玩家不触发读盘，避免 TAB 之类的高频刷新把磁盘打满
            if (!player.isOnline()) {
                return "";
            }
            data = levels.store().get(player.getUniqueId(), player.getName());
        }

        return switch (key) {
            case "level" -> String.valueOf(data.level());
            case "xp" -> String.valueOf(data.xp());
            case "xp_needed" -> String.valueOf(levels.xpNeeded(data));
            case "progress" -> progress(data);
            case "total_xp" -> String.valueOf(data.totalXp());
            case "max_level" -> String.valueOf(levels.settings().maxLevel);
            case "is_max" -> data.level() >= levels.settings().maxLevel ? "true" : "false";
            default -> null;
        };
    }

    private String progress(PlayerData data) {
        long needed = levels.xpNeeded(data);
        if (needed <= 0) {
            return "100.0";
        }
        double pct = Math.min(100.0, data.xp() * 100.0 / needed);
        return String.format(Locale.ROOT, "%.1f", pct);
    }
}
