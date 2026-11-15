package cn.vos.plevel.util;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import org.bukkit.command.CommandSender;

/**
 * 消息渲染。统一走 MiniMessage，避免调用 sendMessage(String) 触发
 * leaf-api 对 bungeecord-chat 的编译期依赖。
 */
public final class Msg {

    private static final MiniMessage MM = MiniMessage.miniMessage();

    private String prefix;

    public Msg(String prefix) {
        this.prefix = prefix == null ? "" : prefix;
    }

    public void setPrefix(String prefix) {
        this.prefix = prefix == null ? "" : prefix;
    }

    /**
     * 渲染一条消息。pairs 是 "键, 值, 键, 值" 形式，替换模板里的 %键%。
     */
    public Component render(String raw, Object... pairs) {
        if (raw == null || raw.isEmpty()) {
            return Component.empty();
        }
        String text = raw;
        if (text.contains("<prefix>")) {
            text = text.replace("<prefix>", prefix);
        }
        for (int i = 0; i + 1 < pairs.length; i += 2) {
            text = text.replace("%" + pairs[i] + "%", String.valueOf(pairs[i + 1]));
        }
        return MM.deserialize(text);
    }

    public void send(CommandSender to, String raw, Object... pairs) {
        if (to == null) {
            return;
        }
        to.sendMessage(render(raw, pairs));
    }
}
