package cn.vos.plevel.api.event;

import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.Cancellable;
import org.bukkit.event.Event;
import org.bukkit.event.HandlerList;

/**
 * 玩家即将获得经验时触发，可取消，也可通过 setAmount 做倍率加成。
 */
public class PLevelXpGainEvent extends Event implements Cancellable {

    private static final HandlerList HANDLERS = new HandlerList();

    private final Player player;
    private final String source;
    private long amount;
    private boolean cancelled;

    public PLevelXpGainEvent(Player player, long amount, String source) {
        super(!Bukkit.isPrimaryThread());
        this.player = player;
        this.amount = amount;
        this.source = source;
    }

    public Player player() {
        return player;
    }

    public String source() {
        return source;
    }

    public long amount() {
        return amount;
    }

    public void amount(long amount) {
        this.amount = Math.max(0L, amount);
    }

    @Override
    public boolean isCancelled() {
        return cancelled;
    }

    @Override
    public void setCancelled(boolean cancel) {
        this.cancelled = cancel;
    }

    @Override
    public HandlerList getHandlers() {
        return HANDLERS;
    }

    public static HandlerList getHandlerList() {
        return HANDLERS;
    }
}
