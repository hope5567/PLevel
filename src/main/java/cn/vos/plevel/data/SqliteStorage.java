package cn.vos.plevel.data;

import java.io.File;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

/**
 * SQLite 存储。单连接 + WAL + 事务，配合 DataStore 的单写线程，
 * 不会出现并发写入竞争。
 *
 * 驱动由 plugin.yml 的 libraries 声明，SpigotLibraryLoader 从本地 libraries 目录加载。
 */
public final class SqliteStorage implements Storage {

    private final Connection conn;

    public SqliteStorage(File file) throws Exception {
        Class.forName("org.sqlite.JDBC");
        File parent = file.getParentFile();
        if (parent != null && !parent.exists() && !parent.mkdirs()) {
            throw new IllegalStateException("无法创建数据库目录：" + parent.getAbsolutePath());
        }
        this.conn = DriverManager.getConnection("jdbc:sqlite:" + file.getAbsolutePath());
        init();
    }

    private void init() throws SQLException {
        try (Statement st = conn.createStatement()) {
            st.execute("PRAGMA journal_mode = WAL");
            st.execute("PRAGMA synchronous = NORMAL");
            // 本插件的写入已收敛到单条 IO 线程，这层超时是给外部工具
            // （备份脚本、sqlite3 命令行）同时打开同一个库时留的退路
            st.execute("PRAGMA busy_timeout = 5000");
            st.execute("""
                    CREATE TABLE IF NOT EXISTS plevel_players (
                      uuid       TEXT PRIMARY KEY,
                      name       TEXT NOT NULL,
                      level      INTEGER NOT NULL DEFAULT 1,
                      xp         INTEGER NOT NULL DEFAULT 0,
                      total_xp   INTEGER NOT NULL DEFAULT 0,
                      updated_at INTEGER NOT NULL
                    )
                    """);
            st.execute("""
                    CREATE TABLE IF NOT EXISTS plevel_meta (
                      k TEXT PRIMARY KEY,
                      v TEXT NOT NULL
                    )
                    """);
            st.execute("CREATE INDEX IF NOT EXISTS idx_plevel_level ON plevel_players(level DESC, total_xp DESC)");
        }
    }

    @Override
    public PlayerData load(UUID uuid, String name) throws Exception {
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT name, level, xp, total_xp FROM plevel_players WHERE uuid = ?")) {
            ps.setString(1, uuid.toString());
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) {
                    return null;
                }
                PlayerData d = new PlayerData(
                        uuid,
                        rs.getString("name"),
                        rs.getInt("level"),
                        rs.getLong("xp"),
                        rs.getLong("total_xp")
                );
                d.clean();
                return d;
            }
        }
    }

    @Override
    public void save(PlayerData data) throws Exception {
        boolean auto = conn.getAutoCommit();
        conn.setAutoCommit(false);
        try {
            try (PreparedStatement ps = conn.prepareStatement("""
                    INSERT INTO plevel_players (uuid, name, level, xp, total_xp, updated_at)
                    VALUES (?, ?, ?, ?, ?, ?)
                    ON CONFLICT(uuid) DO UPDATE SET
                      name = excluded.name,
                      level = excluded.level,
                      xp = excluded.xp,
                      total_xp = excluded.total_xp,
                      updated_at = excluded.updated_at
                    """)) {
                ps.setString(1, data.uuid().toString());
                ps.setString(2, data.name());
                ps.setInt(3, data.level());
                ps.setLong(4, data.xp());
                ps.setLong(5, data.totalXp());
                ps.setLong(6, System.currentTimeMillis());
                ps.executeUpdate();
            }
            conn.commit();
        } catch (SQLException e) {
            conn.rollback();
            throw e;
        } finally {
            conn.setAutoCommit(auto);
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
        List<TopEntry> out = new ArrayList<>(limit);
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT name, level, total_xp FROM plevel_players ORDER BY level DESC, total_xp DESC LIMIT ?")) {
            ps.setInt(1, limit);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    out.add(new TopEntry(rs.getString("name"), rs.getInt("level"), rs.getLong("total_xp")));
                }
            }
        }
        return out;
    }

    @Override
    public String meta(String key) throws Exception {
        try (PreparedStatement ps = conn.prepareStatement("SELECT v FROM plevel_meta WHERE k = ?")) {
            ps.setString(1, key);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getString(1) : null;
            }
        }
    }

    @Override
    public void meta(String key, String value) throws Exception {
        try (PreparedStatement ps = conn.prepareStatement("""
                INSERT INTO plevel_meta (k, v) VALUES (?, ?)
                ON CONFLICT(k) DO UPDATE SET v = excluded.v
                """)) {
            ps.setString(1, key);
            ps.setString(2, value);
            ps.executeUpdate();
        }
    }

    @Override
    public void close() throws Exception {
        if (conn != null && !conn.isClosed()) {
            conn.close();
        }
    }

    @Override
    public String describe() {
        return "SQLite";
    }
}
