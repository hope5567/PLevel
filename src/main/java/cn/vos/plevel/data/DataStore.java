package cn.vos.plevel.data;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * 等级数据缓存层。
 *
 * 线程模型：只有一条 IO 线程碰 {@link Storage}。主线程需要的同步读（进服加载）
 * 和同步写（离线补发后立刻落盘）都提交给这条线程并等待结果，绝不直接操作
 * 存储对象 —— SQLite 的 Connection 与 YAML 的原子替换都不是线程安全的，
 * 一旦主线程和定时冲刷同时踩上去，轻则 database is locked，重则事务状态错乱。
 *
 * 对象模型：交给 IO 线程的永远是 {@link PlayerData#snapshot()} 的副本，
 * 写盘期间主线程继续改原对象也不会撕裂出一条 level 与 xp 不匹配的存档。
 *
 * 故障处理：读盘失败不再伪造一份「Lv.1 新玩家」写进缓存再落盘 —— 那会用默认值
 * 覆盖真实存档。失败时给一个带 {@code ephemeral} 标记的降级对象，只用于本次会话，
 * 所有保存路径一律跳过；同时短暂熔断读盘，避免磁盘故障时每次调用都卡满超时。
 */
public final class DataStore {

    /** 单次读盘等待上限。超时视为故障，不再让主线程无限期挂着。 */
    private static final long LOAD_TIMEOUT_SECONDS = 3L;
    /** 单次同步写盘等待上限。 */
    private static final long SAVE_TIMEOUT_SECONDS = 5L;
    /** 读盘失败后熔断多久，期间不再尝试 IO，直接用降级对象。 */
    private static final long LOAD_BREAKER_MILLIS = 30_000L;

    private final Map<UUID, PlayerData> cache = new ConcurrentHashMap<>();
    private final Storage storage;
    private final int startLevel;
    private final Logger log;
    private final ExecutorService io;
    private volatile Thread ioThread;
    private volatile long skipLoadUntil;

    public DataStore(Storage storage, int startLevel, Logger log) {
        this.storage = storage;
        this.startLevel = startLevel;
        this.log = log;
        this.io = Executors.newSingleThreadExecutor(r -> {
            Thread t = new Thread(r, "PLevel-IO");
            t.setDaemon(true);
            ioThread = t;
            return t;
        });
    }

    /**
     * 取玩家数据。首次访问时同步读盘（单键查询，通常 1ms 内完成）。
     *
     * 读盘失败时返回降级对象并缓存：同一个会话内玩家能正常游玩，
     * 但这份数据永远不会落盘，重登或重启后会重新尝试读取真实存档。
     */
    public PlayerData get(UUID uuid, String name) {
        PlayerData cached = cache.get(uuid);
        if (cached != null) {
            cached.name(name);
            return cached;
        }

        if (System.currentTimeMillis() < skipLoadUntil) {
            PlayerData degraded = degrade(uuid, name);
            PlayerData existing = cache.putIfAbsent(uuid, degraded);
            if (existing != null) {
                return existing;
            }
            log.warning("存储仍处于故障熔断期，玩家 " + name + " 本次会话使用临时等级数据（不会落盘）");
            return degraded;
        }

        PlayerData loaded = null;
        boolean failed = false;
        try {
            loaded = io.submit(() -> storage.load(uuid, name)).get(LOAD_TIMEOUT_SECONDS, TimeUnit.SECONDS);
        } catch (TimeoutException e) {
            failed = true;
            skipLoadUntil = System.currentTimeMillis() + LOAD_BREAKER_MILLIS;
            log.log(Level.SEVERE, "读取玩家等级数据超时（" + LOAD_TIMEOUT_SECONDS + "s），"
                    + "本次给临时数据并暂停读盘 " + (LOAD_BREAKER_MILLIS / 1000) + " 秒: " + uuid, e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            failed = true;
            log.log(Level.WARNING, "读取玩家等级数据被中断，使用临时数据: " + uuid, e);
        } catch (Exception e) {
            failed = true;
            skipLoadUntil = System.currentTimeMillis() + LOAD_BREAKER_MILLIS;
            log.log(Level.SEVERE, "读取玩家等级数据失败，本次给临时数据并暂停读盘 "
                    + (LOAD_BREAKER_MILLIS / 1000) + " 秒: " + uuid, e);
        }

        if (loaded != null) {
            // 两个线程同时首次访问同一玩家时，只让先进缓存的那份生效，
            // 否则调用方会各自持有一份对象，加经验写到了非缓存对象上
            PlayerData existing = cache.putIfAbsent(uuid, loaded);
            return existing != null ? existing : loaded;
        }

        PlayerData data = failed ? degrade(uuid, name) : new PlayerData(uuid, name, startLevel, 0L, 0L);
        if (!failed) {
            // 真实的新玩家：干净起步，等业务侧第一次改动再标记脏
            data.clean();
        }
        PlayerData existing = cache.putIfAbsent(uuid, data);
        return existing != null ? existing : data;
    }

    private PlayerData degrade(UUID uuid, String name) {
        PlayerData data = new PlayerData(uuid, name, startLevel, 0L, 0L);
        data.markEphemeral();
        data.clean();
        return data;
    }

    /** 只读缓存，不触发加载。 */
    public PlayerData peek(UUID uuid) {
        return cache.get(uuid);
    }

    /** 异步落盘。写入的是快照副本，不会与主线程争用同一个可变对象。 */
    public void saveAsync(PlayerData data) {
        if (data == null || data.ephemeral()) {
            return;
        }
        PlayerData.Snapshot snap = data.snapshot();
        try {
            io.execute(() -> persist(data, snap));
        } catch (RejectedExecutionException e) {
            // 已进入关服流程，数据交给 shutdown 的统一冲刷处理
            data.markDirty();
        }
    }

    /**
     * 同步落盘，写完才返回。
     *
     * 离线补发必须用它：紧接着会 evict，如果保存还排在队列里，
     * 玩家这时上线会重新读盘拿到旧数据，内存与磁盘就此分叉。
     * 低频操作，阻塞几毫秒可以接受。
     */
    public void saveSync(PlayerData data) {
        if (data == null || data.ephemeral()) {
            return;
        }
        PlayerData.Snapshot snap = data.snapshot();
        if (Thread.currentThread() == ioThread) {
            // 已经在 IO 线程里（例如迁移流程），直接写，再提交一次会自锁
            persist(data, snap);
            return;
        }
        try {
            io.submit(() -> persist(data, snap)).get(SAVE_TIMEOUT_SECONDS, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            data.markDirty();
            log.log(Level.WARNING, "保存玩家等级数据被中断: " + data.uuid(), e);
        } catch (RejectedExecutionException e) {
            data.markDirty();
            log.warning("存储线程已关闭，保存被跳过: " + data.uuid());
        } catch (Exception e) {
            data.markDirty();
            log.log(Level.WARNING, "保存玩家等级数据失败: " + data.uuid(), e);
        }
    }

    /**
     * 落盘一份快照。失败时把原对象重新标脏，等下一轮重试。
     * 成功时只有原对象的代数没变才清脏，避免抹掉写盘期间的增量改动。
     */
    private void persist(PlayerData origin, PlayerData.Snapshot snap) {
        if (saveNow(snap.copy())) {
            origin.cleanIfUnchanged(snap.version());
        } else {
            origin.markDirty();
        }
    }

    private boolean saveNow(PlayerData snapshot) {
        try {
            storage.save(snapshot);
            return true;
        } catch (Exception e) {
            log.log(Level.WARNING, "保存玩家等级数据失败: " + snapshot.uuid(), e);
            return false;
        }
    }

    public void flushAll() {
        for (PlayerData d : cache.values()) {
            if (d.dirty() && !d.ephemeral()) {
                saveAsync(d);
            }
        }
    }

    /** 玩家退出：异步落盘后移出缓存。降级数据直接丢弃。 */
    public void evict(UUID uuid) {
        PlayerData removed = cache.remove(uuid);
        if (removed == null) {
            return;
        }
        if (removed.ephemeral()) {
            if (removed.dirty()) {
                log.warning("丢弃临时等级数据（本次会话未落盘）: " + removed.name());
            }
            return;
        }
        if (removed.dirty()) {
            saveAsync(removed);
        }
    }

    public List<Storage.TopEntry> top(int limit) {
        if (Thread.currentThread() == ioThread) {
            return topNow(limit);
        }
        try {
            return io.submit(() -> topNow(limit)).get(SAVE_TIMEOUT_SECONDS, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return List.of();
        } catch (Exception e) {
            log.log(Level.WARNING, "读取等级排行榜失败", e);
            return List.of();
        }
    }

    private List<Storage.TopEntry> topNow(int limit) {
        try {
            return storage.top(limit);
        } catch (Exception e) {
            log.log(Level.WARNING, "读取等级排行榜失败", e);
            return List.of();
        }
    }

    /**
     * 读一条全局元数据。走 IO 线程。
     *
     * 只有世界等级这类服务器级状态会用到，调用频率在「每几分钟一次」的量级，
     * 所以直接等结果而不是做异步回调。
     */
    public String meta(String key) {
        if (Thread.currentThread() == ioThread) {
            return metaNow(key);
        }
        try {
            return io.submit(() -> metaNow(key)).get(SAVE_TIMEOUT_SECONDS, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return null;
        } catch (Exception e) {
            log.log(Level.WARNING, "读取元数据失败: " + key, e);
            return null;
        }
    }

    private String metaNow(String key) {
        try {
            return storage.meta(key);
        } catch (Exception e) {
            log.log(Level.WARNING, "读取元数据失败: " + key, e);
            return null;
        }
    }

    /**
     * 写一条全局元数据，写完才返回。
     *
     * 世界等级提升必须当场落地：如果只排进队列，紧接着关服就会丢，
     * 下次开服世界等级回退，玩家会看到怪物突然变弱。
     */
    public void meta(String key, String value) {
        if (Thread.currentThread() == ioThread) {
            metaNow(key, value);
            return;
        }
        try {
            io.submit(() -> metaNow(key, value)).get(SAVE_TIMEOUT_SECONDS, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (Exception e) {
            log.log(Level.WARNING, "写入元数据失败: " + key, e);
        }
    }

    private void metaNow(String key, String value) {
        try {
            storage.meta(key, value);
        } catch (Exception e) {
            log.log(Level.WARNING, "写入元数据失败: " + key, e);
        }
    }

    /** 把 YAML 数据整体导入另一个后端（用于切换存储类型）。返回导入条数。 */
    public int migrateFrom(Storage source, List<UUID> uuids) {
        if (Thread.currentThread() == ioThread) {
            return migrateNow(source, uuids);
        }
        try {
            return io.submit(() -> migrateNow(source, uuids)).get(60, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return 0;
        } catch (Exception e) {
            log.log(Level.WARNING, "迁移数据失败", e);
            return 0;
        }
    }

    private int migrateNow(Storage source, List<UUID> uuids) {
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

    /**
     * 关闭：先在 IO 线程内同步冲刷全部脏数据，再停线程、关存储。
     *
     * 冲刷必须走同一条 IO 线程而不是主线程直接写 —— 关服阶段定时任务
     * 可能已经排了队列，两条线程同时操作存储正是要避免的事。
     */
    public void shutdown() {
        if (!io.isShutdown()) {
            try {
                io.submit(this::flushNow).get(10, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } catch (Exception e) {
                log.log(Level.WARNING, "关闭前冲刷数据失败", e);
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

    /** 必须在 IO 线程内调用。 */
    private void flushNow() {
        List<PlayerData> snapshot = new ArrayList<>(cache.values());
        for (PlayerData d : snapshot) {
            if (d.ephemeral() || !d.dirty()) {
                continue;
            }
            PlayerData.Snapshot snap = d.snapshot();
            if (saveNow(snap.copy())) {
                d.cleanIfUnchanged(snap.version());
            }
        }
    }

    public Storage storage() {
        return storage;
    }

    public int cachedCount() {
        return cache.size();
    }
}
