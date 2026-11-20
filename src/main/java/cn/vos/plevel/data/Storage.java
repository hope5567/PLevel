package cn.vos.plevel.data;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

/**
 * 存储后端接口。实现可以抛异常，由 DataStore 统一兜住并记录日志，
 * 不让一次写盘失败把主线程带崩。
 */
public interface Storage {

    record TopEntry(String name, int level, long totalXp) {}

    PlayerData load(UUID uuid, String name) throws Exception;

    void save(PlayerData data) throws Exception;

    void saveAll(Collection<PlayerData> datas) throws Exception;

    List<TopEntry> top(int limit) throws Exception;

    /**
     * 读取一条全局元数据，不存在返回 null。
     *
     * 目前只用于世界等级这类「整个服务器一份」的状态 —— 它不属于任何玩家，
     * 塞进 plevel_players 会造出一条没意义的假记录。
     */
    String meta(String key) throws Exception;

    /** 写入一条全局元数据，已存在则覆盖。 */
    void meta(String key, String value) throws Exception;

    void close() throws Exception;

    default String describe() {
        return getClass().getSimpleName();
    }
}
