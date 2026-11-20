package cn.vos.plevel.util;

import cn.vos.plevel.config.Texts;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

/**
 * 消息渲染。统一走 MiniMessage，避免调用 sendMessage(String) 触发
 * leaf-api 对 bungeecord-chat 的编译期依赖。
 *
 * 文本全部来自 messages.yml；代码里只出现「键名」，不出现任何面向玩家的字面量。
 */
public final class Msg {

    private static final MiniMessage MM = MiniMessage.miniMessage();

    private Texts texts;

    public Msg(Texts texts) {
        this.texts = texts;
    }

    public void texts(Texts texts) {
        this.texts = texts;
    }

    public Texts texts() {
        return texts;
    }

    /** 渲染一条原始模板。 */
    public Component render(String raw, Object... pairs) {
        if (raw == null || raw.isEmpty()) {
            return Component.empty();
        }
        String text = raw;
        if (texts != null) {
            if (text.contains("<prefix>")) {
                text = text.replace("<prefix>", texts.prefix());
            }
            if (text.contains("%name%")) {
                text = text.replace("%name%", texts.name());
            }
        }
        for (int i = 0; i + 1 < pairs.length; i += 2) {
            text = text.replace("%" + pairs[i] + "%", String.valueOf(pairs[i + 1]));
        }
        return MM.deserialize(text);
    }

    public void send(CommandSender to, String raw, Object... pairs) {
        if (to == null || raw == null || raw.isEmpty()) {
            return;
        }
        to.sendMessage(render(raw, pairs));
    }

    /** 按 messages.yml 的键发送单行文本。键不存在时静默跳过。 */
    public void sendKey(CommandSender to, String key, Object... pairs) {
        if (texts == null) {
            return;
        }
        send(to, texts.get(key), pairs);
    }

    /** 按 messages.yml 的键发送一个文本列表，每项一行。 */
    public void sendList(CommandSender to, String key, Object... pairs) {
        if (texts == null) {
            return;
        }
        for (String line : texts.getList(key)) {
            send(to, line, pairs);
        }
    }

    /**
     * 往动作条推一条。动作条是覆盖式显示，连续的短提示会自然替换而不是堆叠，
     * 适合「+5 经验」这类高频反馈。
     */
    public void actionBar(CommandSender to, String raw, Object... pairs) {
        if (!(to instanceof Player player) || raw == null || raw.isEmpty()) {
            return;
        }
        player.sendActionBar(render(raw, pairs));
    }

    /** 按 messages.yml 的键推动作条。 */
    public void actionBarKey(CommandSender to, String key, Object... pairs) {
        if (texts == null) {
            return;
        }
        actionBar(to, texts.get(key), pairs);
    }
}
