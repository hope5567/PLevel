package cn.vos.plevel.command;

import cn.vos.plevel.PLevelPlugin;
import cn.vos.plevel.config.Settings;
import cn.vos.plevel.data.PlayerData;
import cn.vos.plevel.data.Storage;
import cn.vos.plevel.level.LevelManager;
import cn.vos.plevel.util.Msg;
import cn.vos.plevel.world.WorldLevelManager;
import org.bukkit.Bukkit;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.OfflinePlayer;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * /plevel 命令。
 *
 * addxp 是给外部系统用的接口：签到、任务、活动奖励都可以直接
 * dispatchCommand("plevel addxp <玩家> <数量>")，不需要写代码集成。
 *
 * 所有面向玩家的文字都来自 messages.yml，这里只出现键名。
 */
public final class PLevelCommand implements CommandExecutor, TabCompleter {

    private static final List<String> SUBCOMMANDS = List.of(
            "info", "stats", "top", "worldlevel",
            "addxp", "setlevel", "setxp", "reset", "moblevel", "reload", "help");

    private static final List<String> WORLD_ACTIONS = List.of("set", "recalc");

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
            help(sender);
            return true;
        }

        String sub = args[0].toLowerCase(Locale.ROOT);
        try {
            switch (sub) {
                case "info" -> info(sender, args);
                case "stats" -> stats(sender, args);
                case "addxp" -> addXp(sender, args);
                case "setlevel" -> setLevel(sender, args);
                case "setxp" -> setXp(sender, args);
                case "reset" -> reset(sender, args);
                case "top" -> top(sender, args);
                case "worldlevel" -> worldLevel(sender, args);
                case "moblevel" -> mobLevel(sender);
                case "reload" -> reload(sender);
                case "help" -> help(sender);
                default -> help(sender);
            }
        } catch (NumberFormatException e) {
            msg.sendKey(sender, "bad-number", "input", e.getMessage());
        }
        return true;
    }

    /**
     * 解析目标玩家。args[1] 为空时取发送者自己；填了则需要管理员权限。
     * 返回 null 表示已经向发送者发过错误提示。
     */
    private Player resolveTarget(CommandSender sender, String[] args, String usageKey) {
        if (args.length >= 2) {
            if (!sender.hasPermission("plevel.admin")) {
                msg.sendKey(sender, "no-permission");
                return null;
            }
            Player target = Bukkit.getPlayerExact(args[1]);
            if (target == null) {
                msg.sendKey(sender, "unknown-player", "player", args[1]);
            }
            return target;
        }
        if (!(sender instanceof Player player)) {
            msg.sendKey(sender, usageKey);
            return null;
        }
        return player;
    }

    private void info(CommandSender sender, String[] args) {
        Player target = resolveTarget(sender, args, "usage-info");
        if (target == null) {
            return;
        }
        PlayerData data = levels.dataOf(target);
        long needed = levels.xpNeeded(data);
        double pct = needed <= 0 ? 100.0 : Math.min(100.0, data.xp() * 100.0 / needed);

        msg.sendKey(sender, "info",
                "player", target.getName(),
                "level", data.level(),
                "max_level", levels.settings().maxLevel,
                "xp", data.xp(),
                "xp_needed", needed,
                "progress", String.format(Locale.ROOT, "%.1f", pct),
                "total_xp", data.totalXp());
    }

    /**
     * 查看等级带来的属性。同时给出「加成」和「当前总值」，
     * 后者取自 AttributeInstance.getValue()，包含装备与其他插件的贡献。
     */
    private void stats(CommandSender sender, String[] args) {
        Player target = resolveTarget(sender, args, "usage-stats");
        if (target == null) {
            return;
        }
        Settings settings = levels.settings();
        PlayerData data = levels.dataOf(target);

        double healthBonus = settings.healthBonus(data.level());
        double attackBonus = settings.attackBonus(data.level());

        AttributeInstance hp = target.getAttribute(Attribute.MAX_HEALTH);
        AttributeInstance atk = target.getAttribute(Attribute.ATTACK_DAMAGE);

        msg.sendList(sender, "stats",
                "player", target.getName(),
                "level", data.level(),
                "max_level", settings.maxLevel,
                "health", trim(healthBonus),
                "attack", trim(attackBonus),
                "health_total", hp == null ? "?" : trim(hp.getValue()),
                "attack_total", atk == null ? "?" : trim(atk.getValue()));
    }

    private void addXp(CommandSender sender, String[] args) {
        if (!sender.hasPermission("plevel.admin")) {
            msg.sendKey(sender, "no-permission");
            return;
        }
        if (args.length < 3) {
            msg.sendKey(sender, "usage-addxp");
            return;
        }
        long amount = Long.parseLong(args[2].trim());
        if (amount <= 0) {
            msg.sendKey(sender, "bad-number", "input", args[2]);
            return;
        }
        Player target = Bukkit.getPlayerExact(args[1]);
        long granted;
        String targetName;
        if (target != null) {
            granted = levels.addXp(target, amount, "command");
            targetName = target.getName();
        } else {
            // 离线补发：只认服务器已经缓存过的玩家，避免在主线程触发一次 UUID 网络查询
            OfflinePlayer offline = Bukkit.getOfflinePlayerIfCached(args[1]);
            if (offline == null) {
                msg.sendKey(sender, "unknown-player", "player", args[1]);
                return;
            }
            granted = levels.grantOffline(offline.getUniqueId(), offline.getName(), amount, "command");
            targetName = offline.getName() == null ? args[1] : offline.getName();
        }
        if (granted <= 0) {
            // 满级或被其他插件的事件拦下，此时不该再报「已增加」
            msg.sendKey(sender, "max-level");
            return;
        }
        msg.sendKey(sender, "xp-added", "player", targetName, "amount", granted);
    }

    private void setLevel(CommandSender sender, String[] args) {
        if (!sender.hasPermission("plevel.admin")) {
            msg.sendKey(sender, "no-permission");
            return;
        }
        if (args.length < 3) {
            msg.sendKey(sender, "usage-setlevel");
            return;
        }
        Player target = Bukkit.getPlayerExact(args[1]);
        if (target == null) {
            msg.sendKey(sender, "unknown-player", "player", args[1]);
            return;
        }
        int level = Integer.parseInt(args[2].trim());
        levels.setLevel(target, level);
        msg.sendKey(sender, "level-set", "player", target.getName(), "level", levels.levelOf(target));
    }

    private void setXp(CommandSender sender, String[] args) {
        if (!sender.hasPermission("plevel.admin")) {
            msg.sendKey(sender, "no-permission");
            return;
        }
        if (args.length < 3) {
            msg.sendKey(sender, "usage-setxp");
            return;
        }
        Player target = Bukkit.getPlayerExact(args[1]);
        if (target == null) {
            msg.sendKey(sender, "unknown-player", "player", args[1]);
            return;
        }
        long xp = Long.parseLong(args[2].trim());
        if (xp < 0) {
            msg.sendKey(sender, "bad-number", "input", args[2]);
            return;
        }
        levels.setXp(target, xp);
        // 填超了会连环升级，所以回读一次真实等级一并告知，不能复用 level-set
        // —— 那条文案说的是「等级已设为 X」，而这里改的其实是经验
        msg.sendKey(sender, "xp-set",
                "player", target.getName(),
                "xp", xp,
                "level", levels.levelOf(target));
    }

    private void reset(CommandSender sender, String[] args) {
        if (!sender.hasPermission("plevel.admin")) {
            msg.sendKey(sender, "no-permission");
            return;
        }
        if (args.length < 2) {
            msg.sendKey(sender, "usage-reset");
            return;
        }
        Player target = Bukkit.getPlayerExact(args[1]);
        if (target == null) {
            msg.sendKey(sender, "unknown-player", "player", args[1]);
            return;
        }
        levels.reset(target);
        msg.sendKey(sender, "reset-done", "player", target.getName());
    }

    private void top(CommandSender sender, String[] args) {
        if (!sender.hasPermission("plevel.use")) {
            msg.sendKey(sender, "no-permission");
            return;
        }
        int limit = 10;
        if (args.length >= 2) {
            try {
                limit = Math.max(1, Math.min(50, Integer.parseInt(args[1].trim())));
            } catch (NumberFormatException ignored) {
                // 用默认值
            }
        }
        List<Storage.TopEntry> entries = levels.store().top(limit);
        if (entries.isEmpty()) {
            msg.sendKey(sender, "top-empty");
            return;
        }
        msg.sendKey(sender, "top-header", "limit", limit);
        int rank = 1;
        for (Storage.TopEntry e : entries) {
            msg.sendKey(sender, "top-line",
                    "rank", rank++,
                    "player", e.name(),
                    "level", e.level(),
                    "total_xp", e.totalXp());
        }
    }

    /**
     * /plevel worldlevel           查看当前世界等级与怪物等级区间
     * /plevel worldlevel set <n>   管理员强制设置（允许下调）
     * /plevel worldlevel recalc    立即按在线玩家重算（只升不降）
     */
    private void worldLevel(CommandSender sender, String[] args) {
        WorldLevelManager world = plugin.worldLevel();
        if (world == null || !levels.settings().worldLevel.enabled) {
            msg.sendKey(sender, "world-level-disabled");
            return;
        }
        if (!sender.hasPermission("plevel.use")) {
            msg.sendKey(sender, "no-permission");
            return;
        }

        if (args.length == 1) {
            msg.sendList(sender, "world-level",
                    "level", world.level(),
                    // 显示「当前玩家等级上限下能到几档」，而不是表长；
                    // 表写到 WL7 但玩家上限只有 20 时，显示 7 会误导
                    "max", world.settings().reachableMax(levels.settings().maxLevel),
                    "mob_min", world.mobMinLevel(),
                    "mob_max", world.mobMaxLevel());
            return;
        }

        if (!sender.hasPermission("plevel.admin")) {
            msg.sendKey(sender, "no-permission");
            return;
        }

        switch (args[1].toLowerCase(Locale.ROOT)) {
            case "set" -> {
                if (args.length < 3) {
                    msg.sendKey(sender, "usage-worldlevel-set");
                    return;
                }
                int applied = world.force(Integer.parseInt(args[2].trim()));
                msg.sendKey(sender, "world-level-set",
                        "level", applied,
                        "mob_min", world.mobMinLevel(),
                        "mob_max", world.mobMaxLevel());
            }
            case "recalc" -> {
                boolean changed = world.recalc();
                msg.sendKey(sender, changed ? "world-level-recalc-changed" : "world-level-recalc-same",
                        "level", world.level(),
                        "mob_min", world.mobMinLevel(),
                        "mob_max", world.mobMaxLevel());
            }
            default -> msg.sendKey(sender, "usage-worldlevel");
        }
    }

    /**
     * /plevel moblevel —— 把准星对准一只生物，看它到底有没有被定级。
     *
     * 排查「怪物没等级牌」时先跑这个：能一眼区分「压根没定级」「定了级但名字被覆盖」
     * 「属性没生效」三种情况。
     */
    private void mobLevel(CommandSender sender) {
        if (!sender.hasPermission("plevel.admin")) {
            msg.sendKey(sender, "no-permission");
            return;
        }
        if (!(sender instanceof Player player)) {
            msg.sendKey(sender, "player-only");
            return;
        }
        Entity target = player.getTargetEntity(8);
        if (target == null) {
            msg.sendKey(sender, "mob-level-no-target");
            return;
        }
        msg.sendKey(sender, "mob-level-info", "detail", plugin.mobLeveler().describe(target));
    }

    private void reload(CommandSender sender) {
        if (!sender.hasPermission("plevel.admin")) {
            msg.sendKey(sender, "no-permission");
            return;
        }
        if (plugin.reloadEverything()) {
            msg.sendKey(sender, "reloaded");
        }
    }

    private void help(CommandSender sender) {
        msg.sendKey(sender, "help-header");
        msg.sendList(sender, "help");
        if (sender.hasPermission("plevel.admin")) {
            msg.sendList(sender, "help-admin");
        }
    }

    private static String trim(double value) {
        if (Math.abs(value - Math.rint(value)) < 0.0001) {
            return String.valueOf((long) Math.rint(value));
        }
        return String.format(Locale.ROOT, "%.1f", value);
    }

    @Override
    public @Nullable List<String> onTabComplete(@NotNull CommandSender sender, @NotNull Command command,
                                                @NotNull String alias, @NotNull String[] args) {
        if (args.length == 1) {
            return filter(SUBCOMMANDS, args[0]);
        }
        if (args.length == 2) {
            String sub = args[0].toLowerCase(Locale.ROOT);
            if ("worldlevel".equals(sub)) {
                return filter(WORLD_ACTIONS, args[1]);
            }
            if (Set.of("addxp", "setlevel", "setxp", "reset", "info", "stats").contains(sub)) {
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
