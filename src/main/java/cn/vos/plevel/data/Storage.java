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

    void close() throws Exception;

    default String describe() {
        return getClass().getSimpleName();
    }
}
