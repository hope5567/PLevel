package cn.vos.plevel.data;

import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 玩家等级数据。纯内存对象，不含任何世界维度字段 ——
 * 等级是全局的，不能跟着分世界背包走。
 *
 * 写盘在 IO 线程、改数据在主线程，因此字段全部 volatile，并由 {@link #version}
 * 记录修改代数：保存前取一份 {@link Snapshot}，写成功后只有「代数没变」才清脏。
 * 没有这道锁，写盘期间主线程又加了一次经验会被提前 clean 掉，那次改动就此丢失。
 *
 * {@code ephemeral} 是读盘失败时的降级标记：这种对象只供本次会话显示与游玩，
 * 所有保存路径都必须跳过它，否则会用 Lv.1 覆盖磁盘上的真实存档。
 */
public final class PlayerData {

    private final UUID uuid;
    private final AtomicLong version = new AtomicLong();
    private volatile String name;
    private volatile int level;
    private volatile long xp;
    private volatile long totalXp;
    private volatile boolean dirty;
    private volatile boolean ephemeral;

    public PlayerData(UUID uuid, String name, int level, long xp, long totalXp) {
        this.uuid = uuid;
        this.name = name == null ? "" : name;
        this.level = level;
        this.xp = xp;
        this.totalXp = totalXp;
    }

    public UUID uuid() {
        return uuid;
    }

    public String name() {
        return name;
    }

    public void name(String name) {
        if (name == null) {
            return;
        }
        synchronized (this) {
            if (name.equals(this.name)) {
                return;
            }
            this.name = name;
            this.version.incrementAndGet();
            this.dirty = true;
        }
    }

    public int level() {
        return level;
    }

    public void level(int level) {
        synchronized (this) {
            this.level = level;
            this.version.incrementAndGet();
            this.dirty = true;
        }
    }

    public long xp() {
        return xp;
    }

    public void xp(long xp) {
        synchronized (this) {
            this.xp = xp;
            this.version.incrementAndGet();
            this.dirty = true;
        }
    }

    public long totalXp() {
        return totalXp;
    }

    public void totalXp(long totalXp) {
        synchronized (this) {
            this.totalXp = totalXp;
            this.version.incrementAndGet();
            this.dirty = true;
        }
    }

    public void addTotalXp(long amount) {
        synchronized (this) {
            this.totalXp += amount;
            this.version.incrementAndGet();
            this.dirty = true;
        }
    }

    /**
     * 同时推进当前经验与累计经验。
     *
     * 加经验是最高频的写路径，如果拆成两次 setter，IO 线程取快照可能正好落在
     * 两步之间，落盘出一条「累计经验涨了、当前经验没涨」的存档。
     */
    public void gainXp(long amount) {
        synchronized (this) {
            this.xp += amount;
            this.totalXp += amount;
            this.version.incrementAndGet();
            this.dirty = true;
        }
    }

    /**
     * 一次升级：把经验扣到 xpAfter 并把等级推到 newLevel，同一把锁内完成。
     * 连升多级时每级调一次，保证任何时刻快照都满足 level 与 xp 自洽。
     */
    public void applyLevelStep(long xpAfter, int newLevel) {
        synchronized (this) {
            this.xp = xpAfter;
            this.level = newLevel;
            this.version.incrementAndGet();
            this.dirty = true;
        }
    }

    public boolean dirty() {
        return dirty;
    }

    public void clean() {
        this.dirty = false;
    }

    /**
     * 只有对象自快照之后没被改过才清脏。
     * 写盘期间产生的新改动会保留脏标记，交给下一轮落盘。
     */
    public void cleanIfUnchanged(long expectedVersion) {
        synchronized (this) {
            if (this.version.get() == expectedVersion) {
                this.dirty = false;
            }
        }
    }

    public void markDirty() {
        this.dirty = true;
    }

    /** 读盘失败时的降级标记。这类对象不参与任何持久化。 */
    public boolean ephemeral() {
        return ephemeral;
    }

    public void markEphemeral() {
        this.ephemeral = true;
    }

    /**
     * 取一份可安全交给 IO 线程的不可变副本。副本自身不带脏标记，
     * 原对象的脏状态由 {@link #cleanIfUnchanged} 依据代数决定。
     */
    public Snapshot snapshot() {
        synchronized (this) {
            PlayerData copy = new PlayerData(uuid, name, level, xp, totalXp);
            copy.clean();
            return new Snapshot(copy, version.get());
        }
    }

    /** 快照副本 + 取快照时的修改代数。 */
    public record Snapshot(PlayerData copy, long version) {
    }
}
