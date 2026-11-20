package cn.vos.plevel.feedback;

import cn.vos.plevel.config.Settings;
import cn.vos.plevel.util.Msg;
import org.bukkit.entity.Player;

/**
 * 经验获取反馈。
 *
 * 只负责「把这件事告诉玩家」，不参与任何发放或防刷判断。
 *
 * 动作条是覆盖式显示，连续的高频提示会自然替换而不是堆叠刷屏，
 * 所以这里不做合并窗口。真出现刷屏再按需加节流，先把链路跑通。
 */
public final class XpFeedback {

    private final Msg msg;

    public XpFeedback(Msg msg) {
        this.msg = msg;
    }

    /**
     * 播报一次经验获取。
     *
     * 调用时机由 {@code LevelManager} 决定：升级时不播这条，
     * 因为升级播报本身已经足够醒目，两条一起出现反而互相淹没。
     */
    public void gain(Player player, long amount, String source, Settings settings) {
        if (!settings.xpFeedbackEnabled || amount <= 0) {
            return;
        }
        String channel = settings.xpFeedbackChannel;
        if ("off".equals(channel)) {
            return;
        }
        if ("chat".equals(channel)) {
            msg.sendKey(player, "xp-gain", "amount", amount, "source", source, "source_label", label(source));
            return;
        }
        msg.actionBarKey(player, "xp-gain", "amount", amount, "source", source, "source_label", label(source));
    }

    /** 把内部来源标识转成玩家看得懂的中文，认不出来就原样返回。 */
    private static String label(String source) {
        if (source == null || source.isEmpty()) {
            return "";
        }
        int colon = source.indexOf(':');
        String head = colon < 0 ? source : source.substring(0, colon);
        return switch (head) {
            case "kill" -> "击杀";
            case "mining" -> "挖矿";
            case "fishing" -> "钓鱼";
            case "command" -> "命令";
            default -> head;
        };
    }
}
