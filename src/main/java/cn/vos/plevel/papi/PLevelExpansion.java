package cn.vos.plevel.papi;

import cn.vos.plevel.data.PlayerData;
import cn.vos.plevel.level.LevelManager;
import me.clip.placeholderapi.expansion.PlaceholderExpansion;
import org.bukkit.OfflinePlayer;
import org.jetbrains.annotations.NotNull;

import java.util.Locale;

/**
 * PAPI 变量。标识符固定小写 plevel，大小写敏感。
 *
 * %plevel_level% %plevel_xp% %plevel_xp_needed% %plevel_progress%
 * %plevel_total_xp% %plevel_max_level% %plevel_is_max%
 */
public final class PLevelExpansion extends PlaceholderExpansion {

    private final LevelManager levels;
    private final String version;

    public PLevelExpansion(LevelManager levels, String version) {
        this.levels = levels;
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

        return switch (params.toLowerCase(Locale.ROOT)) {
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
