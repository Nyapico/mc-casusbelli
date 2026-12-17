package casusbelli;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;

import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;

import com.gmail.goosius.siegewar.events.PreSiegeWarStartEvent;
import com.gmail.goosius.siegewar.events.SiegeWarStartEvent;
import com.palmergames.bukkit.towny.object.Nation;
import com.palmergames.bukkit.towny.object.Town;

/**
 * 開戦の可否をここで決める。
 *
 * <p>SiegeWar 側の流れ（{@code SiegeCamp.startSiege()}）はこうなっている:
 *
 * <pre>
 *   1. 軍資金が足りるかを「確認」する（この時点では引かれない）
 *   2. PreSiegeWarStartEvent を発火
 *   3. キャンセルされていなければ SiegeController.startSiege() → ここで引き落とし、
 *      そのあと SiegeWarStartEvent が飛ぶ
 * </pre>
 *
 * <p>だから <b>Pre では「見るだけ」、実際に始まった SiegeWarStartEvent で消費する</b>。
 * Pre で消費してしまうと、3 で失敗したときに事由だけ失われる。
 *
 * <p>SiegeWar は対象の町が国に属していないと敵対宣言のチェックを飛ばす
 * （{@code StartConquestSiege.allowSiegeOrThrow} の {@code if (targetTown.hasNation())}
 * の中にあるため）。ここは国の有無を問わず判定するので、その穴も塞がる。
 */
public final class SiegeListener implements Listener {

   private final CasusBelliMain plugin;

   /**
    * Pre で通した包囲の「使う予定の事由 id」。キーは対象の町名。
    *
    * <p>Pre と Start は同じ tick の中で連続して走るので、ここに残るのは一瞬だけ。
    * Start が来なかった場合に残骸が残るが、次の Pre で上書きされるので害はない。
    * これを持つ理由は、<b>Pre を通っていない経路で始まった包囲で事由を消費しないため</b>。
    */
   private final ConcurrentHashMap<String, Integer> approved = new ConcurrentHashMap<>();

   public SiegeListener(CasusBelliMain plugin) {
      this.plugin = plugin;
   }

   /** 反乱は宗主国からの独立なので事由の対象外。 */
   private static boolean isRevolt(String typeName) {
      return typeName != null && typeName.toUpperCase().contains("REVOLT");
   }

   /**
    * 開戦して良いかを見る。ここでは消費しない。
    *
    * <p>他のプラグインが先に止める余地を残しつつ最後に判断したいので HIGH。
    * 既にキャンセル済みなら何もしない（相手の理由文を上書きしない）。
    */
   @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
   public void onPreSiegeStart(PreSiegeWarStartEvent e) {
      if (e.getSiegeType() != null && isRevolt(e.getSiegeType().name())) {
         return;
      }

      Town target = e.getTargetTown();
      Nation attacker = e.getNation();
      if (target == null || attacker == null) {
         return;
      }

      List<String> holderTowns = new ArrayList<>();
      for (Town t : attacker.getTowns()) {
         holderTowns.add(t.getName());
      }

      Justification j = this.plugin.store().findUsable(holderTowns, target.getName());
      if (j == null) {
         this.approved.remove(key(target));
         e.setCancelled(true);
         e.setCancellationMsg(this.plugin.color(
            "&c" + target.getName() + " への開戦事由がありません。"
               + "&f攻めるには事由を得るか、&e/war request " + target.getName() + " &fで相手の承諾を得てください。"));
         return;
      }

      // 通す。消費は実際に始まってから。
      this.approved.put(key(target), j.getId());
   }

   /**
    * 包囲が実際に始まった。ここで事由を1件消費する。
    *
    * <p>MONITOR で観測に徹する。ここまで来たら止められないし、止めるべきでもない。
    */
   @EventHandler(priority = EventPriority.MONITOR)
   public void onSiegeStart(SiegeWarStartEvent e) {
      if (isRevolt(e.getSiegeType())) {
         return;
      }
      Town target = e.getTargetTown();
      Nation attacker = e.getNation();
      if (target == null || attacker == null) {
         return;
      }

      Integer id = this.approved.remove(key(target));
      if (id == null) {
         // Pre を通っていない経路で始まった包囲。事由は消費しない。
         this.plugin.getLogger().warning("事由の確認を経ずに包囲が始まりました: "
            + attacker.getName() + " → " + target.getName() + "（消費しません）");
         return;
      }

      // 条件付き UPDATE なので、同時に複数の包囲が成立しようとしても二重には使われない。
      if (this.plugin.store().consume(id) < 0) {
         this.plugin.getLogger().warning("事由の消費に失敗しました (id=" + id + ")。包囲は成立しています。");
         return;
      }

      this.plugin.getLogger().info("開戦: " + attacker.getName() + " → " + target.getName()
         + " (事由 id=" + id + " を消費)");
      this.plugin.broadcast("&e" + attacker.getName() + " &fが &e" + target.getName() + " &fへの包囲を開始しました。");
   }

   private static String key(Town t) {
      return t.getName().toLowerCase();
   }
}
