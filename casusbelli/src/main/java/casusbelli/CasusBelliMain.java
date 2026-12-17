package casusbelli;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;

import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

import com.gmail.goosius.siegewar.metadata.TownMetaDataController;
import com.palmergames.bukkit.towny.TownyAPI;
import com.palmergames.bukkit.towny.object.Nation;
import com.palmergames.bukkit.towny.object.Resident;
import com.palmergames.bukkit.towny.object.Town;

/**
 * 開戦には「戦争事由」か「相手の承諾」が要る、というルールを SiegeWar に足す。
 *
 * <p>SiegeWar 本体は casus belli を持っていない。旧 NationSystem にはあったので、
 * その考え方と実装（相互戦闘の除外、条件付き UPDATE での消費）を引き継いでいる。
 */
public final class CasusBelliMain extends JavaPlugin {

   private Store store;
   private CombatTracker combat;
   private String prefix;

   /**
    * 未返事の開戦申し込み。キーは「対象の町名|申し込んだ国名」。
    *
    * <p>町名だけをキーにすると、2つの国が同じ町に申し込んだときに後の1件が前を
    * 上書きしてしまうので、組み合わせで持つ。
    *
    * <p>メモリだけに持つ。再起動で消えるが、失われるのは返事待ちの申し込みだけで、
    * 承諾済みの許可は DB にあるので消えない。申し込み直すだけで済む。
    */
   private final ConcurrentHashMap<String, String> pendingRequests = new ConcurrentHashMap<>();

   @Override
   public void onEnable() {
      this.saveDefaultConfig();
      this.prefix = this.getConfig().getString("messages.prefix", "&f[&6開戦&f] ");

      this.store = new Store(this.getLogger(), this.getConfig().getConfigurationSection("database"));
      try {
         this.store.createTableIfAbsent();
      } catch (SQLException e) {
         this.getLogger().severe("テーブルを用意できませんでした。開戦の制限は働きません: " + e.getMessage());
         this.getServer().getPluginManager().disablePlugin(this);
         return;
      }

      this.combat = new CombatTracker(this.getConfig().getInt("casus.mutual-combat-window-seconds", 60));

      if (this.getConfig().getBoolean("legacy.import-on-enable", true)) {
         int n = this.importLegacy();
         if (n > 0) {
            this.getLogger().info("旧 NationSystem から " + n + "件の開戦事由を取り込みました。");
         }
      }

      this.getServer().getPluginManager().registerEvents(new SiegeListener(this), this);
      this.getServer().getPluginManager().registerEvents(new DeathListener(this), this);
      this.getCommand("war").setExecutor(new WarCommand(this));
      this.getCommand("waradmin").setExecutor(new AdminCommand(this));

      this.getLogger().info("有効化。開戦には事由か相手の承諾が必要になりました。");
   }

   @Override
   public void onDisable() {
      this.getLogger().info("無効化。開戦の制限は解除されます。");
   }

   // ---- 部品へのアクセス ----

   public Store store() { return this.store; }
   public CombatTracker combat() { return this.combat; }

   public boolean pkGrantEnabled() { return this.getConfig().getBoolean("casus.pk-grant-enabled", true); }
   public boolean breakImmunityEnabled() { return this.getConfig().getBoolean("casus.break-immunity", true); }
   public int expireDays()   { return this.getConfig().getInt("casus.expire-days", 30); }
   public int dedupeHours()  { return this.getConfig().getInt("casus.dedupe-hours", 6); }
   public int stockLimit()   { return this.getConfig().getInt("casus.stock-limit", 5); }
   public int consentExpireHours() { return this.getConfig().getInt("consent.expire-hours", 48); }

   public int importLegacy() {
      return this.store.importLegacy(
         this.getConfig().getString("legacy.source-table", "nation_casus_belli"),
         this.getConfig().getString("legacy.nations-table", "nation_nations"));
   }

   // ---- 免疫の突破 ----

   /**
    * 事由が立った町の包囲免疫を消す。
    *
    * <p>SiegeWar の免疫チェック（{@code allowSiegeOrThrow}）は PreSiegeWarStartEvent より
    * <b>前</b>に走るので、イベントで免疫を上書きすることはできない。代わりに、
    * 事由が発生した時点で対象の町の免疫メタデータそのものを消す。
    *
    * <p>消すのは<b>発生時点で残っている免疫だけ</b>。事由が立ったあとに包囲が終わって
    * 付く「包囲後免疫」はそのまま残る（負けた町が息継ぎできる時間まで奪わないため。
    * 新しい事由が立てば、それはまた消える）。
    *
    * <p>どのスレッドから呼んでもよい。Towny のオブジェクトを触るのでメインスレッドへ寄せる。
    */
   public void breakSiegeImmunity(String targetTownName) {
      if (!this.breakImmunityEnabled()) {
         return;
      }
      Runnable job = () -> {
         Town town = TownyAPI.getInstance().getTown(targetTownName);
         if (town == null) {
            return;
         }
         long end = TownMetaDataController.getSiegeImmunityEndTime(town);
         if (end == 0 || (end > 0 && end <= System.currentTimeMillis())) {
            // 免疫が無いか、もう切れている。
            return;
         }
         TownMetaDataController.setSiegeImmunityEndTime(town, 0);
         this.getLogger().info("包囲免疫を解除: " + town.getName() + " (事由の発生による)");
         this.notifyTown(town, "&c開戦事由が立ったため、この町の包囲免疫は解除されました。");
      };
      if (Bukkit.isPrimaryThread()) {
         job.run();
      } else {
         Bukkit.getGlobalRegionScheduler().execute(this, job);
      }
   }

   // ---- 申し込みの保管 ----

   private static String requestKey(String targetTown, String requesterNation) {
      return targetTown.toLowerCase() + "|" + requesterNation.toLowerCase();
   }

   public void putRequest(String targetTown, String requesterNation) {
      this.pendingRequests.put(requestKey(targetTown, requesterNation), requesterNation);
   }

   /** 申し込みを取り出して消す。無ければ null。 */
   public String takeRequest(String targetTown, String requesterNation) {
      return this.pendingRequests.remove(requestKey(targetTown, requesterNation));
   }

   // ---- Towny の小物 ----

   /** 国に属する町の名前。 */
   public List<String> townNames(Nation nation) {
      List<String> out = new ArrayList<>();
      for (Town t : nation.getTowns()) {
         out.add(t.getName());
      }
      return out;
   }

   /** その人が国王か。 */
   public boolean isLeader(Player p, Nation nation) {
      Resident king = nation.getKing();
      return king != null && king.getName().equalsIgnoreCase(p.getName());
   }

   // ---- 通知 ----

   public String color(String s) {
      return ChatColor.translateAlternateColorCodes('&', s);
   }

   public void send(CommandSender to, String msg) {
      to.sendMessage(this.color(this.prefix + msg));
   }

   /** 町の住民のうち、いまオンラインの人に伝える。Towny を触るのでメインスレッドから呼ぶこと。 */
   public void notifyTown(Town town, String msg) {
      List<String> names = new ArrayList<>();
      for (Resident r : town.getResidents()) {
         names.add(r.getName());
      }
      this.notifyNames(names, msg);
   }

   /**
    * 名前を指定して伝える。
    *
    * <p>Towny のオブジェクトを触らないので非同期から呼んでよい
    * （{@code Player#sendMessage} はどのスレッドからでも安全）。
    */
   public void notifyNames(List<String> names, String msg) {
      String line = this.color(this.prefix + msg);
      for (String n : names) {
         Player p = Bukkit.getPlayerExact(n);
         if (p != null && p.isOnline()) {
            p.sendMessage(line);
         }
      }
   }

   /**
    * 全員に伝える。{@code Bukkit.broadcastMessage} は非推奨なので自分で回す。
    */
   public void broadcast(String msg) {
      String line = this.color(this.prefix + msg);
      for (Player p : Bukkit.getOnlinePlayers()) {
         p.sendMessage(line);
      }
      this.getLogger().info(ChatColor.stripColor(line));
   }
}
