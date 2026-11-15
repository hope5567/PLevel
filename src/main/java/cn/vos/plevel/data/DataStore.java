package cn.vos.plevel.data;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * 等级数据缓存层。
 *
 * 所有存储访问都压在单线程里执行，SQLite 只有一条连接，天然不会并发冲突；
 * 内存 Map 是业务侧唯一的读源，加经验不走磁盘。
 */
public final class DataStore {

    private final Map<UUID, PlayerData> cache = new ConcurrentHashMap<>();
    private final Storage storage;
    private final int startLevel;
    private final Logger log;
    private final ExecutorService io;

    public DataStore(Storage storage, int startLevel, Logger log) {
        this.storage = storage;
        this.startLevel = startLevel;
        this.log = log;
        this.io = Executors.newSingleThreadExecutor(r -> {
            Thread t = new Thread(r, "PLevel-IO");
            t.setDaemon(true);
            return t;
        });
    }

    /**
     * 取玩家数据。首次访问时同步读盘（单键查询，通常 1ms 内完成）。
     */
    public PlayerData get(UUID uuid, String name) {
        PlayerData cached = cache.get(uuid);
        if (cached != null) {
            cached.name(name);
            return cached;
        }

        PlayerData loaded = null;
        try {
            Future<PlayerData> f = io.submit(() -> storage.load(uuid, name));
            loaded = f.get(5, TimeUnit.SECONDS);
        } catch (Exception e) {
            log.log(Level.WARNING, "读取玩家等级数据失败，使用默认值: " + uuid, e);
        }

        if (loaded == null) {
            loaded = new PlayerData(uuid, name, startLevel, 0L, 0L);
        }
        cache.put(uuid, loaded);
        return loaded;
    }

    /** 只读缓存，不触发加载。 */
    public PlayerData peek(UUID uuid) {
        return cache.get(uuid);
    }

    /** 异步落盘。 */
    public void saveAsync(PlayerData data) {
        if (data == null) {
            return;
        }
        data.clean();
        io.execute(() -> saveNow(data));
    }

    private void saveNow(PlayerData data) {
        try {
            storage.save(data);
        } catch (Exception e) {
            data.markDirty();
            log.log(Level.WARNING, "保存玩家等级数据失败: " + data.uuid(), e);
        }
    }

    public void flushAll() {
        for (PlayerData d : cache.values()) {
            if (d.dirty()) {
                saveAsync(d);
            }
        }
    }

    /** 玩家退出：异步落盘后移出缓存。 */
    public void evict(UUID uuid) {
        PlayerData removed = cache.remove(uuid);
        if (removed != null && removed.dirty()) {
            saveAsync(removed);
        }
    }

    public List<Storage.TopEntry> top(int limit) {
        try {
            return io.submit(() -> storage.top(limit)).get(5, TimeUnit.SECONDS);
        } catch (Exception e) {
            log.log(Level.WARNING, "读取等级排行榜失败", e);
            return List.of();
        }
    }

    /** 把 YAML 数据整体导入另一个后端（用于切换存储类型）。返回导入条数。 */
    public int migrateFrom(Storage source, List<UUID> uuids) {
        int count = 0;
        for (UUID id : uuids) {
            try {
                PlayerData d = source.load(id, "");
                if (d != null) {
                    storage.save(d);
                    count++;
                }
            } catch (Exception e) {
                log.log(Level.WARNING, "迁移数据失败: " + id, e);
            }
        }
        return count;
    }

    /** 关闭：同步冲刷脏数据、等待队列、释放连接。 */
    public void shutdown() {
        List<PlayerData> snapshot = new ArrayList<>(cache.values());
        for (PlayerData d : snapshot) {
            if (d.dirty()) {
                try {
                    storage.save(d);
                    d.clean();
                } catch (Exception e) {
                    log.log(Level.WARNING, "关闭时保存失败: " + d.uuid(), e);
                }
            }
        }
        io.shutdown();
        try {
            if (!io.awaitTermination(5, TimeUnit.SECONDS)) {
                io.shutdownNow();
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            io.shutdownNow();
        }
        try {
            storage.close();
        } catch (Exception e) {
            log.log(Level.WARNING, "关闭存储失败", e);
        }
        cache.clear();
    }

    public Storage storage() {
        return storage;
    }

    public int cachedCount() {
        return cache.size();
    }
}
