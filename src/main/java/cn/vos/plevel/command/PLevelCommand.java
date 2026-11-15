package cn.vos.plevel.command;

import cn.vos.plevel.PLevelPlugin;
import cn.vos.plevel.data.PlayerData;
import cn.vos.plevel.data.Storage;
import cn.vos.plevel.level.LevelManager;
import cn.vos.plevel.util.Msg;
import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * /plevel 命令。
 *
 * addxp 是给外部系统用的接口：签到、任务、活动奖励都可以直接
 * dispatchCommand("plevel addxp <玩家> <数量>")，不需要写代码集成。
 */
public final class PLevelCommand implements CommandExecutor, TabCompleter {

    private static final List<String> SUBCOMMANDS = List.of(
            "info", "addxp", "setlevel", "setxp", "reset", "top", "reload", "help");

    private final PLevelPlugin plugin;
    private final LevelManager levels;
    private final Msg msg;

    public PLevelCommand(PLevelPlugin plugin, LevelManager levels, Msg msg) {
        this.plugin = plugin;
        this.levels = levels;
        this.msg = msg;
    }

    @Override
    public boolean onCommand(@NotNull CommandSender sender, @NotNull Command command,
                             @NotNull String label, @NotNull String[] args) {
        if (args.length == 0) {
            help(sender, label);
            return true;
        }

        String sub = args[0].toLowerCase(Locale.ROOT);
        try {
            switch (sub) {
                case "info" -> info(sender, args);
                case "addxp" -> addXp(sender, args);
                case "setlevel" -> setLevel(sender, args);
                case "setxp" -> setXp(sender, args);
                case "reset" -> reset(sender, args);
                case "top" -> top(sender, args);
                case "reload" -> reload(sender);
                case "help" -> help(sender, label);
                default -> help(sender, label);
            }
        } catch (NumberFormatException e) {
            msg.send(sender, levels.settings().message("bad-number"), "input", e.getMessage());
        }
        return true;
    }

    private void info(CommandSender sender, String[] args) {
        Player target;
        if (args.length >= 2) {
            if (!sender.hasPermission("plevel.admin")) {
                msg.send(sender, levels.settings().message("no-permission"));
                return;
            }
            target = Bukkit.getPlayerExact(args[1]);
            if (target == null) {
                msg.send(sender, levels.settings().message("unknown-player"), "player", args[1]);
                return;
            }
        } else {
            if (!(sender instanceof Player player)) {
                msg.send(sender, levels.settings().message("player-only"));
                return;
            }
            target = player;
        }

        PlayerData data = levels.dataOf(target);
        long needed = levels.xpNeeded(data);
        double pct = needed <= 0 ? 100.0 : Math.min(100.0, data.xp() * 100.0 / needed);

        msg.send(sender, levels.settings().message("info"),
                "player", target.getName(),
                "level", data.level(),
                "max_level", levels.settings().maxLevel,
                "xp", data.xp(),
                "xp_needed", needed,
                "progress", String.format(Locale.ROOT, "%.1f", pct),
                "total_xp", data.totalXp());
    }

    private void addXp(CommandSender sender, String[] args) {
        if (!sender.hasPermission("plevel.admin")) {
            msg.send(sender, levels.settings().message("no-permission"));
            return;
        }
        if (args.length < 3) {
            msg.send(sender, levels.settings().message("usage-addxp"));
            return;
        }
        Player target = Bukkit.getPlayerExact(args[1]);
        if (target == null) {
            msg.send(sender, levels.settings().message("unknown-player"), "player", args[1]);
            return;
        }
        long amount = parseLong(args[2]);
        levels.addXp(target, amount, "command");
        msg.send(sender, levels.settings().message("xp-added"),
                "player", target.getName(), "amount", amount);
    }

    private void setLevel(CommandSender sender, String[] args) {
        if (!sender.hasPermission("plevel.admin")) {
            msg.send(sender, levels.settings().message("no-permission"));
            return;
        }
        if (args.length < 3) {
            msg.send(sender, levels.settings().message("usage-setlevel"));
            return;
        }
        Player target = Bukkit.getPlayerExact(args[1]);
        if (target == null) {
            msg.send(sender, levels.settings().message("unknown-player"), "player", args[1]);
            return;
        }
        int level = Integer.parseInt(args[2]);
        levels.setLevel(target, level);
        msg.send(sender, levels.settings().message("level-set"),
                "player", target.getName(), "level", Math.max(levels.settings().startLevel,
                        Math.min(levels.settings().maxLevel, level)));
    }

    private void setXp(CommandSender sender, String[] args) {
        if (!sender.hasPermission("plevel.admin")) {
            msg.send(sender, levels.settings().message("no-permission"));
            return;
        }
        if (args.length < 3) {
            msg.send(sender, levels.settings().message("usage-setxp"));
            return;
        }
        Player target = Bukkit.getPlayerExact(args[1]);
        if (target == null) {
            msg.send(sender, levels.settings().message("unknown-player"), "player", args[1]);
            return;
        }
        levels.setXp(target, parseLong(args[2]));
        msg.send(sender, levels.settings().message("level-set"),
                "player", target.getName(), "level", levels.levelOf(target));
    }

    private void reset(CommandSender sender, String[] args) {
        if (!sender.hasPermission("plevel.admin")) {
            msg.send(sender, levels.settings().message("no-permission"));
            return;
        }
        if (args.length < 2) {
            msg.send(sender, levels.settings().message("unknown-player"), "player", "?");
            return;
        }
        Player target = Bukkit.getPlayerExact(args[1]);
        if (target == null) {
            msg.send(sender, levels.settings().message("unknown-player"), "player", args[1]);
            return;
        }
        levels.reset(target);
        msg.send(sender, levels.settings().message("reset-done"), "player", target.getName());
    }

    private void top(CommandSender sender, String[] args) {
        if (!sender.hasPermission("plevel.use")) {
            msg.send(sender, levels.settings().message("no-permission"));
            return;
        }
        int limit = 10;
        if (args.length >= 2) {
            try {
                limit = Math.max(1, Math.min(50, Integer.parseInt(args[1])));
            } catch (NumberFormatException ignored) {
                // 用默认值
            }
        }
        List<Storage.TopEntry> entries = levels.store().top(limit);
        if (entries.isEmpty()) {
            msg.send(sender, levels.settings().message("top-empty"));
            return;
        }
        msg.send(sender, levels.settings().message("top-header"), "limit", limit);
        int rank = 1;
        for (Storage.TopEntry e : entries) {
            msg.send(sender, levels.settings().message("top-line"),
                    "rank", rank++,
                    "player", e.name(),
                    "level", e.level(),
                    "total_xp", e.totalXp());
        }
    }

    private void reload(CommandSender sender) {
        if (!sender.hasPermission("plevel.admin")) {
            msg.send(sender, levels.settings().message("no-permission"));
            return;
        }
        if (plugin.reloadEverything()) {
            msg.send(sender, levels.settings().message("reloaded"));
        }
    }

    private void help(CommandSender sender, String label) {
        boolean admin = sender.hasPermission("plevel.admin");
        msg.send(sender, "<gray>—— <gradient:#7ee8fa:#eec0c6>等级系统</gradient> <gray>——");
        msg.send(sender, "<yellow>/" + label + " info <gray>[玩家] <dark_gray>- <gray>查看等级与经验");
        msg.send(sender, "<yellow>/" + label + " top <gray>[数量] <dark_gray>- <gray>等级排行榜");
        if (admin) {
            msg.send(sender, "<yellow>/" + label + " addxp <gray><玩家> <数量> <dark_gray>- <gray>增加经验");
            msg.send(sender, "<yellow>/" + label + " setlevel <gray><玩家> <等级> <dark_gray>- <gray>设置等级");
            msg.send(sender, "<yellow>/" + label + " setxp <gray><玩家> <数量> <dark_gray>- <gray>设置当前等级经验");
            msg.send(sender, "<yellow>/" + label + " reset <gray><玩家> <dark_gray>- <gray>重置等级数据");
            msg.send(sender, "<yellow>/" + label + " reload <dark_gray>- <gray>重载配置");
        }
    }

    private static long parseLong(String raw) {
        try {
            return Long.parseLong(raw.trim());
        } catch (NumberFormatException e) {
            throw new NumberFormatException(raw);
        }
    }

    @Override
    public @Nullable List<String> onTabComplete(@NotNull CommandSender sender, @NotNull Command command,
                                                @NotNull String alias, @NotNull String[] args) {
        if (args.length == 1) {
            return filter(SUBCOMMANDS, args[0]);
        }
        if (args.length == 2) {
            if ("addxp".equalsIgnoreCase(args[0]) || "setlevel".equalsIgnoreCase(args[0])
                    || "setxp".equalsIgnoreCase(args[0]) || "reset".equalsIgnoreCase(args[0])
                    || "info".equalsIgnoreCase(args[0])) {
                List<String> names = new ArrayList<>();
                for (Player p : Bukkit.getOnlinePlayers()) {
                    names.add(p.getName());
                }
                return filter(names, args[1]);
            }
        }
        return List.of();
    }

    private static List<String> filter(List<String> source, String prefix) {
        String lower = prefix.toLowerCase(Locale.ROOT);
        List<String> out = new ArrayList<>();
        for (String s : source) {
            if (s.toLowerCase(Locale.ROOT).startsWith(lower)) {
                out.add(s);
            }
        }
        return out;
    }
}
