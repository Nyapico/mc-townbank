package townbank;

import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Logger;

/**
 * 町・国の口座だけを持つ帳簿。<b>プレイヤーの所持金はここに入らない。</b>
 *
 * <p>残高はメモリ上のキャッシュを正として扱い、書き込みのたびに MySQL へ流す。
 * Towny は残高を頻繁に読む（一覧・プレースホルダ）ので、毎回 SELECT を投げると重い。
 *
 * <p>MySQL が落ちている間も読み書き自体は続く。落とすと Towny 側が
 * 「口座が無い」と判断して町の操作を弾いてしまい、原因が分かりにくくなるため。
 * 書き込みに失敗したぶんはログに残す。
 */
public final class AccountStore {

    private final Logger log;
    private final String url;
    private final String user;
    private final String pass;
    private final String table;

    /** uuid -> 口座名。ここに載っているものが「町・国の口座」。 */
    private final Map<UUID, String> names = new ConcurrentHashMap<>();
    /** uuid -> 残高 */
    private final Map<UUID, BigDecimal> balances = new ConcurrentHashMap<>();

    public AccountStore(Logger log, String host, int port, String database,
                        String user, String pass, String table) {
        this.log = log;
        this.url = "jdbc:mysql://" + host + ":" + port + "/" + database
                + "?useUnicode=true&characterEncoding=utf8&useSSL=false&allowPublicKeyRetrieval=true";
        this.user = user;
        this.pass = pass;
        this.table = table;
    }

    private Connection open() throws SQLException {
        return DriverManager.getConnection(this.url, this.user, this.pass);
    }

    /** テーブルを作り、既存の口座を読み込む。失敗したら例外を投げる（起動を止めるため）。 */
    public void init() throws SQLException {
        String ddl = "CREATE TABLE IF NOT EXISTS `" + this.table + "` ("
                + "uuid VARCHAR(36) NOT NULL PRIMARY KEY,"
                + "name VARCHAR(64) NOT NULL,"
                + "balance DECIMAL(20,2) NOT NULL DEFAULT 0,"
                + "updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,"
                + "INDEX idx_name (name)"
                + ") DEFAULT CHARSET=utf8mb4";
        try (Connection c = open(); PreparedStatement ps = c.prepareStatement(ddl)) {
            ps.executeUpdate();
        }
        try (Connection c = open();
             PreparedStatement ps = c.prepareStatement("SELECT uuid, name, balance FROM `" + this.table + "`");
             ResultSet rs = ps.executeQuery()) {
            int n = 0;
            while (rs.next()) {
                try {
                    UUID id = UUID.fromString(rs.getString("uuid"));
                    this.names.put(id, rs.getString("name"));
                    this.balances.put(id, rs.getBigDecimal("balance"));
                    n++;
                } catch (IllegalArgumentException ignored) {
                    // 壊れた行は読み飛ばす。落とすほどのことではない
                }
            }
            this.log.info("町・国の口座を " + n + " 件読み込みました");
        }
    }

    public boolean isManaged(UUID id) {
        return this.names.containsKey(id);
    }

    public Optional<String> nameOf(UUID id) {
        return Optional.ofNullable(this.names.get(id));
    }

    public Map<UUID, String> all() {
        return Map.copyOf(this.names);
    }

    public BigDecimal balance(UUID id) {
        return this.balances.getOrDefault(id, BigDecimal.ZERO);
    }

    /** 無ければ作る。既にあれば何もしない（残高は保つ）。 */
    public boolean create(UUID id, String name) {
        if (this.names.containsKey(id)) {
            return false;
        }
        this.names.put(id, name);
        this.balances.putIfAbsent(id, BigDecimal.ZERO);
        write(id, name, balance(id), "INSERT IGNORE INTO `" + this.table
                + "` (uuid, name, balance) VALUES (?, ?, ?)");
        return true;
    }

    public void setBalance(UUID id, String name, BigDecimal amount) {
        this.names.putIfAbsent(id, name);
        this.balances.put(id, amount);
        write(id, this.names.get(id), amount,
                "INSERT INTO `" + this.table + "` (uuid, name, balance) VALUES (?, ?, ?)"
                        + " ON DUPLICATE KEY UPDATE name=VALUES(name), balance=VALUES(balance)");
    }

    public void rename(UUID id, String newName) {
        if (!this.names.containsKey(id)) {
            return;
        }
        this.names.put(id, newName);
        setBalance(id, newName, balance(id));
    }

    public void delete(UUID id) {
        this.names.remove(id);
        this.balances.remove(id);
        try (Connection c = open();
             PreparedStatement ps = c.prepareStatement("DELETE FROM `" + this.table + "` WHERE uuid=?")) {
            ps.setString(1, id.toString());
            ps.executeUpdate();
        } catch (SQLException e) {
            this.log.warning("口座の削除に失敗: " + id + " — " + e.getMessage());
        }
    }

    private void write(UUID id, String name, BigDecimal amount, String sql) {
        try (Connection c = open(); PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setString(1, id.toString());
            ps.setString(2, name);
            ps.setBigDecimal(3, amount);
            ps.executeUpdate();
        } catch (SQLException e) {
            // メモリ側は既に更新済み。落とすと Towny が町の操作を弾いてしまうので続行する
            this.log.warning("口座の保存に失敗（メモリ上は反映済み）: " + name + " — " + e.getMessage());
        }
    }
}
