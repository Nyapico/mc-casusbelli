package casusbelli;

import java.util.ArrayList;
import java.util.List;

import org.bukkit.Bukkit;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.projectiles.ProjectileSource;

import com.palmergames.bukkit.towny.TownyAPI;
import com.palmergames.bukkit.towny.object.Resident;
import com.palmergames.bukkit.towny.object.Town;

/** PK を拾って事由を付ける。 */
public final class DeathListener implements Listener {

   private final CasusBelliMain plugin;

   public DeathListener(CasusBelliMain plugin) {
      this.plugin = plugin;
   }

   /** ダメージの記録。相互戦闘の判定に使うだけなので MONITOR で観測に徹する。 */
   @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
   public void onDamage(EntityDamageByEntityEvent e) {
      if (!(e.getEntity() instanceof Player victim)) {
         return;
      }
      Player damager = resolveAttacker(e.getDamager());
      if (damager == null) {
         return;
      }
      this.plugin.combat().record(damager.getUniqueId(), victim.getUniqueId());
   }

   /** 矢や雪玉で殴られた場合、撃った人を加害者として扱う。 */
   private static Player resolveAttacker(Entity damager) {
      if (damager instanceof Player p) {
         return p;
      }
      if (damager instanceof Projectile proj) {
         ProjectileSource src = proj.getShooter();
         if (src instanceof Player p) {
            return p;
         }
      }
      return null;
   }

   /**
    * PK を判定して事由を付ける。
    *
    * <p>Towny のオブジェクトを触る部分と相互戦闘の判定は<b>このスレッドで</b>済ませ、
    * DB への書き込みだけを非同期に逃がす。乱戦のたびにサーバースレッドが
    * DB を待つとそのまま TPS に出るため。
    */
   @EventHandler(priority = EventPriority.MONITOR)
   public void onDeath(PlayerDeathEvent e) {
      if (!this.plugin.pkGrantEnabled()) {
         return;
      }
      Player victim = e.getEntity();
      Player killer = victim.getKiller();
      if (killer == null || killer.equals(victim)) {
         return;
      }

      TownyAPI api = TownyAPI.getInstance();
      Resident vr = api.getResident(victim);
      Resident kr = api.getResident(killer);
      if (vr == null || kr == null || !vr.hasTown() || !kr.hasTown()) {
         return;
      }
      Town victimTown = vr.getTownOrNull();
      Town killerTown = kr.getTownOrNull();
      if (victimTown == null || killerTown == null || victimTown.equals(killerTown)) {
         // 同じ町の中での事故は事由にしない。
         return;
      }

      // 殴り返していたなら合意の上の戦闘とみなして事由にしない。
      if (this.plugin.combat().wasMutual(killer.getUniqueId(), victim.getUniqueId())) {
         return;
      }

      // ここから先で Towny のオブジェクトを非同期に触らないよう、必要な値を今のうちに写す。
      final String holder = victimTown.getName();
      final String target = killerTown.getName();
      final String victimName = victim.getName();
      final String killerName = killer.getName();
      final List<String> notify = new ArrayList<>();
      for (Resident r : victimTown.getResidents()) {
         notify.add(r.getName());
      }

      Bukkit.getAsyncScheduler().runNow(this.plugin, task -> {
         int id = this.plugin.store().grant(
            holder, target, Justification.Type.PK,
            this.plugin.expireDays(), this.plugin.dedupeHours(), this.plugin.stockLimit());
         if (id <= 0) {
            // 重複制限か保有上限で弾かれた。通常運転なので黙る。
            return;
         }
         this.plugin.breakSiegeImmunity(target);
         this.plugin.notifyNames(notify,
            "&e" + target + " &fに対する開戦事由を獲得しました &7(" + victimName + " が殺害された)");
         this.plugin.getLogger().info("事由を付与: " + holder + " → " + target
            + " (id=" + id + ", " + killerName + " が " + victimName + " を殺害)");
      });
   }
}
