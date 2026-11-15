package cn.vos.plevel.data;

import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 玩家等级数据。纯内存对象，不含任何世界维度字段 ——
 * 等级是全局的，不能跟着分世界背包走。
 */
public final class PlayerData {

    private final UUID uuid;
    private String name;
    private int level;
    private long xp;
    private long totalXp;
    private final Set<String> unlocks = ConcurrentHashMap.newKeySet();
    private volatile boolean dirty;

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
        if (name != null && !name.equals(this.name)) {
            this.name = name;
            this.dirty = true;
        }
    }

    public int level() {
        return level;
    }

    public void level(int level) {
        this.level = level;
        this.dirty = true;
    }

    public long xp() {
        return xp;
    }

    public void xp(long xp) {
        this.xp = xp;
        this.dirty = true;
    }

    public long totalXp() {
        return totalXp;
    }

    public void totalXp(long totalXp) {
        this.totalXp = totalXp;
        this.dirty = true;
    }

    public void addTotalXp(long amount) {
        this.totalXp += amount;
        this.dirty = true;
    }

    public Set<String> unlocks() {
        return unlocks;
    }

    public boolean hasUnlock(String key) {
        return unlocks.contains(key);
    }

    public void addUnlock(String key) {
        if (unlocks.add(key)) {
            this.dirty = true;
        }
    }

    public boolean dirty() {
        return dirty;
    }

    public void clean() {
        this.dirty = false;
    }

    public void markDirty() {
        this.dirty = true;
    }
}
