package cn.vos.plevel.data;

import org.bukkit.configuration.file.YamlConfiguration;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;

/**
 * YAML 兜底存储：每个玩家一个小文件。
 * 写盘走「临时文件 + 原子替换」，避免强杀进程时留下半截文件。
 */
public final class YamlStorage implements Storage {

    private final File folder;

    public YamlStorage(File folder) {
        this.folder = folder;
        if (!folder.exists() && !folder.mkdirs()) {
            throw new IllegalStateException("无法创建数据目录：" + folder.getAbsolutePath());
        }
    }

    private File fileOf(UUID uuid) {
        return new File(folder, uuid + ".yml");
    }

    @Override
    public PlayerData load(UUID uuid, String name) throws Exception {
        File f = fileOf(uuid);
        if (!f.isFile()) {
            return null;
        }
        YamlConfiguration y = YamlConfiguration.loadConfiguration(f);
        PlayerData d = new PlayerData(
                uuid,
                y.getString("name", name),
                y.getInt("level", 1),
                y.getLong("xp", 0L),
                y.getLong("total-xp", 0L)
        );
        d.clean();
        return d;
    }

    @Override
    public void save(PlayerData data) throws Exception {
        YamlConfiguration y = new YamlConfiguration();
        y.set("name", data.name());
        y.set("level", data.level());
        y.set("xp", data.xp());
        y.set("total-xp", data.totalXp());
        y.set("updated-at", System.currentTimeMillis());

        File target = fileOf(data.uuid());
        File tmp = new File(folder, data.uuid() + ".yml.tmp");
        y.save(tmp);
        move(tmp, target);
    }

    private static void move(File from, File to) throws IOException {
        try {
            Files.move(from.toPath(), to.toPath(),
                    StandardCopyOption.REPLACE_EXISTING,
                    StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException atomicFailed) {
            Files.move(from.toPath(), to.toPath(), StandardCopyOption.REPLACE_EXISTING);
        }
    }

    @Override
    public void saveAll(Collection<PlayerData> datas) throws Exception {
        for (PlayerData d : datas) {
            save(d);
        }
    }

    @Override
    public List<TopEntry> top(int limit) throws Exception {
        // 下划线开头的是元数据文件（_meta.yml），不是玩家档案
        File[] files = folder.listFiles((dir, n) -> n.endsWith(".yml") && !n.startsWith("_"));
        if (files == null || files.length == 0) {
            return List.of();
        }
        List<TopEntry> all = new ArrayList<>(files.length);
        for (File f : files) {
            YamlConfiguration y = YamlConfiguration.loadConfiguration(f);
            all.add(new TopEntry(
                    y.getString("name", "?"),
                    y.getInt("level", 1),
                    y.getLong("total-xp", 0L)
            ));
        }
        all.sort(Comparator.comparingInt(TopEntry::level).reversed()
                .thenComparing(Comparator.comparingLong(TopEntry::totalXp).reversed()));
        return all.size() > limit ? all.subList(0, limit) : all;
    }

    private File metaFile() {
        return new File(folder, "_meta.yml");
    }

    @Override
    public String meta(String key) throws Exception {
        File f = metaFile();
        return f.isFile() ? YamlConfiguration.loadConfiguration(f).getString(key) : null;
    }

    @Override
    public void meta(String key, String value) throws Exception {
        File f = metaFile();
        YamlConfiguration y = f.isFile()
                ? YamlConfiguration.loadConfiguration(f)
                : new YamlConfiguration();
        y.set(key, value);
        File tmp = new File(folder, "_meta.yml.tmp");
        y.save(tmp);
        move(tmp, f);
    }

    @Override
    public void close() {
        // 无连接需要释放
    }

    @Override
    public String describe() {
        return "YAML(" + folder.getName() + ")";
    }
}
