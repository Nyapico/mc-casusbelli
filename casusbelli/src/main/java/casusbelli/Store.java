package casusbelli;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.logging.Logger;

import org.bukkit.configuration.ConfigurationSection;

/**
 * 事由の保存先。MySQL に1テーブルだけ持つ。
 *
 * <p>接続は都度張る。開戦判定は「バナーを置いた瞬間」にしか走らず、PK の付与も
 * 人が死んだときだけなので、プールを抱えるほどの頻度ではない。
 *
 * <p>MySQL ドライバは同梱しない。Paper が {@code libraries/com/mysql/mysql-connector-j} を
 * 展開しているので実行時に DriverManager が拾う。
 */
public final class Store {

   private final Logger log;
   private final String url;
   private final String user;
   private final String pass;
   private final String table;

   public Store(Logger log, ConfigurationSection cfg) {
      this.log = log;
      String host = cfg.getString("host", "127.0.0.1");
      String port = cfg.getString("port", "3306");
      String db = cfg.getString("database", "minecraft");
      this.user = cfg.getString("username", "");
      this.pass = cfg.getString("password", "");
      this.table = cfg.getString("table", "war_justification");
      this.url = "jdbc:mysql://" + host + ":" + port + "/" + db
         + "?useSSL=false&verifyServerCertificate=false&useUnicode=true&characterEncoding=utf-8";
   }

   private Connection open() throws SQLException {
      return DriverManager.getConnection(this.url, this.user, this.pass);
   }

   /** テーブルが無ければ作る。起動時に1回だけ呼ぶ。 */
   public void createTableIfAbsent() throws SQLException {
      // legacy_id は旧 nation_casus_belli の id。取り込み済みかの判定に使うので UNIQUE。
      // 手で付けた事由や PK 由来のものは NULL のままなので、UNIQUE でも衝突しない。
      String ddl =
         "CREATE TABLE IF NOT EXISTS `" + this.table + "` ("
            + " id INT AUTO_INCREMENT PRIMARY KEY,"
            + " holder_town VARCHAR(64) NOT NULL,"
            + " target_town VARCHAR(64) NOT NULL,"
            + " type VARCHAR(16) NOT NULL,"
            + " created_at VARCHAR(32) NOT NULL,"
            + " expires_at VARCHAR(32) NOT NULL,"
            + " consumed_at VARCHAR(32) NULL,"
            + " legacy_id INT NULL,"
            + " UNIQUE KEY uk_legacy (legacy_id),"
            + " KEY idx_lookup (holder_town, target_town, consumed_at)"
            + ") DEFAULT CHARSET=utf8mb4";
      try (Connection c = this.open(); Statement st = c.createStatement()) {
         st.executeUpdate(ddl);
      }
   }

   // ---- 参照 ----

   /**
    * 攻撃国が対象の町を攻められるかを見る。
    *
    * <p>「攻撃国に属するどれかの町」が対象の町への未消費・期限内の事由を持っていれば使える。
    * 無所属の町から攻めることは SiegeWar 側が禁じているので、ここには来ない。
    *
    * @param holderTowns 攻撃国に属する町の名前
    * @return 使える事由。無ければ null
    */
   public Justification findUsable(List<String> holderTowns, String targetTown) {
      if (holderTowns == null || holderTowns.isEmpty()) {
         return null;
      }
      StringBuilder in = new StringBuilder();
      for (int i = 0; i < holderTowns.size(); i++) {
         in.append(i == 0 ? "?" : ",?");
      }
      String sql = "SELECT * FROM `" + this.table + "` WHERE holder_town IN (" + in + ")"
         + " AND target_town = ? AND consumed_at IS NULL AND expires_at > ?"
         + " ORDER BY expires_at, id LIMIT 1";
      try (Connection c = this.open(); PreparedStatement ps = c.prepareStatement(sql)) {
         int i = 1;
         for (String t : holderTowns) {
            ps.setString(i++, t);
         }
         ps.setString(i++, targetTown);
         ps.setString(i, LocalDateTime.now().toString());
         try (ResultSet rs = ps.executeQuery()) {
            return rs.next() ? map(rs) : null;
         }
      } catch (SQLException e) {
         // 読めないときは「無い」に倒す。開戦が通らないだけで済み、
         // 誤って一方的な宣戦を許すよりは安全。
         this.log.warning("事由の確認に失敗しました: " + e.getMessage());
         return null;
      }
   }

   /** 指定した町たちが持つ、未消費・期限内の事由を期限の近い順に。 */
   public List<Justification> listUsable(List<String> holderTowns) {
      List<Justification> out = new ArrayList<>();
      if (holderTowns == null || holderTowns.isEmpty()) {
         return out;
      }
      StringBuilder in = new StringBuilder();
      for (int i = 0; i < holderTowns.size(); i++) {
         in.append(i == 0 ? "?" : ",?");
      }
      String sql = "SELECT * FROM `" + this.table + "` WHERE holder_town IN (" + in + ")"
         + " AND consumed_at IS NULL AND expires_at > ? ORDER BY expires_at, id";
      try (Connection c = this.open(); PreparedStatement ps = c.prepareStatement(sql)) {
         int i = 1;
         for (String t : holderTowns) {
            ps.setString(i++, t);
         }
         ps.setString(i, LocalDateTime.now().toString());
         try (ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
               out.add(map(rs));
            }
         }
      } catch (SQLException e) {
         this.log.warning("事由の一覧取得に失敗しました: " + e.getMessage());
      }
      return out;
   }

   /** 全件（管理コマンド用）。 */
   public List<Justification> listAllUsable() {
      List<Justification> out = new ArrayList<>();
      String sql = "SELECT * FROM `" + this.table + "` WHERE consumed_at IS NULL AND expires_at > ?"
         + " ORDER BY holder_town, expires_at, id";
      try (Connection c = this.open(); PreparedStatement ps = c.prepareStatement(sql)) {
         ps.setString(1, LocalDateTime.now().toString());
         try (ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
               out.add(map(rs));
            }
         }
      } catch (SQLException e) {
         this.log.warning("事由の一覧取得に失敗しました: " + e.getMessage());
      }
      return out;
   }

   // ---- 更新 ----

   /**
    * 事由を1件付ける。
    *
    * @param dedupeHours この時間内に同じ組み合わせの事由があれば付けない（0 で無効）
    * @param stockLimit  同じ組み合わせで同時に持てる上限（0 で無制限）
    * @return 付けたら id、条件で弾かれたら -1
    */
   public int grant(String holderTown, String targetTown, Justification.Type type,
                    int expireDays, int dedupeHours, int stockLimit) {
      return this.grantHours(holderTown, targetTown, type, Math.max(1, expireDays) * 24, dedupeHours, stockLimit);
   }

   /**
    * 時間単位で期限を指定して付ける。承諾（CONSENT）のように日未満の期限を扱うために要る。
    *
    * @param expireHours 有効時間。1未満は 1 に丸める
    */
   public int grantHours(String holderTown, String targetTown, Justification.Type type,
                         int expireHours, int dedupeHours, int stockLimit) {
      String now = LocalDateTime.now().toString();
      try (Connection c = this.open()) {
         if (dedupeHours > 0) {
            String since = LocalDateTime.now().minusHours(dedupeHours).toString();
            try (PreparedStatement ps = c.prepareStatement(
               "SELECT 1 FROM `" + this.table + "` WHERE holder_town=? AND target_town=? AND created_at > ? LIMIT 1")) {
               ps.setString(1, holderTown);
               ps.setString(2, targetTown);
               ps.setString(3, since);
               try (ResultSet rs = ps.executeQuery()) {
                  if (rs.next()) {
                     return -1;
                  }
               }
            }
         }
         if (stockLimit > 0) {
            try (PreparedStatement ps = c.prepareStatement(
               "SELECT COUNT(*) FROM `" + this.table + "` WHERE holder_town=? AND target_town=?"
                  + " AND consumed_at IS NULL AND expires_at > ?")) {
               ps.setString(1, holderTown);
               ps.setString(2, targetTown);
               ps.setString(3, now);
               try (ResultSet rs = ps.executeQuery()) {
                  if (rs.next() && rs.getInt(1) >= stockLimit) {
                     return -1;
                  }
               }
            }
         }
         try (PreparedStatement ps = c.prepareStatement(
            "INSERT INTO `" + this.table + "` (holder_town,target_town,type,created_at,expires_at)"
               + " VALUES (?,?,?,?,?)", Statement.RETURN_GENERATED_KEYS)) {
            ps.setString(1, holderTown);
            ps.setString(2, targetTown);
            ps.setString(3, type.name());
            ps.setString(4, now);
            ps.setString(5, LocalDateTime.now().plusHours(Math.max(1, expireHours)).toString());
            ps.executeUpdate();
            try (ResultSet keys = ps.getGeneratedKeys()) {
               return keys.next() ? keys.getInt(1) : 0;
            }
         }
      } catch (SQLException e) {
         this.log.warning("事由の付与に失敗しました (" + holderTown + " → " + targetTown + "): " + e.getMessage());
         return -1;
      }
   }

   /**
    * 事由を1件消費する。
    *
    * <p>「未消費かつ期限内のときだけ書ける」条件付き UPDATE を使う。影響行数が 1 に
    * なったものだけが消費できたことになるので、同時に複数の包囲が成立しようとしても
    * 同じ事由が二重に使われることはない。旧 NationSystem の consume と同じ考え方。
    *
    * @return 消費した事由の id。使えるものが無ければ -1
    */
   public int consume(int id) {
      String now = LocalDateTime.now().toString();
      try (Connection c = this.open(); PreparedStatement ps = c.prepareStatement(
         "UPDATE `" + this.table + "` SET consumed_at=? WHERE id=? AND consumed_at IS NULL AND expires_at > ?")) {
         ps.setString(1, now);
         ps.setInt(2, id);
         ps.setString(3, now);
         return ps.executeUpdate() == 1 ? id : -1;
      } catch (SQLException e) {
         this.log.warning("事由の消費に失敗しました (id=" + id + "): " + e.getMessage());
         return -1;
      }
   }

   /** 管理者が取り消す。 */
   public boolean revoke(int id) {
      try (Connection c = this.open(); PreparedStatement ps = c.prepareStatement(
         "UPDATE `" + this.table + "` SET consumed_at=? WHERE id=? AND consumed_at IS NULL")) {
         ps.setString(1, LocalDateTime.now().toString());
         ps.setInt(2, id);
         return ps.executeUpdate() == 1;
      } catch (SQLException e) {
         this.log.warning("事由の取り消しに失敗しました (id=" + id + "): " + e.getMessage());
         return false;
      }
   }

   // ---- 旧データの取り込み ----

   /**
    * 旧 NationSystem の nation_casus_belli を取り込む。
    *
    * <p>旧「国」は移行で Towny の「町」になったので、nation_nations.name をそのまま
    * 町名として扱う。未消費・期限内のものだけを対象にし、legacy_id で二重取り込みを防ぐ。
    *
    * @return 取り込んだ件数
    */
   public int importLegacy(String sourceTable, String nationsTable) {
      String sql =
         "INSERT IGNORE INTO `" + this.table + "` (holder_town,target_town,type,created_at,expires_at,legacy_id)"
            + " SELECT h.name, t.name, 'PK', COALESCE(c.created_at, ?), c.expires_at, c.id"
            + " FROM `" + sourceTable + "` c"
            + " JOIN `" + nationsTable + "` h ON h.id = c.holder_nation_id"
            + " JOIN `" + nationsTable + "` t ON t.id = c.target_nation_id"
            + " WHERE c.consumed_war_id IS NULL AND c.expires_at > ?";
      try (Connection c = this.open(); PreparedStatement ps = c.prepareStatement(sql)) {
         String now = LocalDateTime.now().toString();
         ps.setString(1, now);
         ps.setString(2, now);
         return ps.executeUpdate();
      } catch (SQLException e) {
         // 旧テーブルが無い環境（dev など）では黙って 0 でよい。
         this.log.info("旧データの取り込みは行いませんでした: " + e.getMessage());
         return 0;
      }
   }

   private static Justification map(ResultSet rs) throws SQLException {
      Justification.Type type;
      try {
         type = Justification.Type.valueOf(rs.getString("type"));
      } catch (IllegalArgumentException e) {
         type = Justification.Type.ADMIN;
      }
      return new Justification(
         rs.getInt("id"),
         rs.getString("holder_town"),
         rs.getString("target_town"),
         type,
         rs.getString("created_at"),
         rs.getString("expires_at"),
         rs.getString("consumed_at") != null
      );
   }
}
