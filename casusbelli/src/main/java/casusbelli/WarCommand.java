package casusbelli;

import java.util.List;

import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import com.palmergames.bukkit.towny.TownyAPI;
import com.palmergames.bukkit.towny.object.Nation;
import com.palmergames.bukkit.towny.object.Resident;
import com.palmergames.bukkit.towny.object.Town;

/** /war — 事由の確認と、承諾制の開戦許可のやりとり。 */
public final class WarCommand implements CommandExecutor {

   private final CasusBelliMain plugin;

   public WarCommand(CasusBelliMain plugin) {
      this.plugin = plugin;
   }

   @Override
   public boolean onCommand(CommandSender sender, Command cmd, String label, String[] args) {
      if (!(sender instanceof Player p)) {
         sender.sendMessage("プレイヤーが実行してください。");
         return true;
      }
      String sub = args.length == 0 ? "list" : args[0].toLowerCase();

      switch (sub) {
         case "list":    return this.list(p);
         case "request": return this.request(p, args);
         case "accept":  return this.respond(p, args, true);
         case "deny":    return this.respond(p, args, false);
         default:
            this.plugin.send(p, "&f使い方: &e/war list &7| &e/war request <町> &7| &e/war accept <町> &7| &e/war deny <町>");
            return true;
      }
   }

   /** 自分の国が持っている事由の一覧。 */
   private boolean list(Player p) {
      Nation nation = nationOf(p);
      if (nation == null) {
         this.plugin.send(p, "&c国に属していません。");
         return true;
      }
      List<String> towns = this.plugin.townNames(nation);
      List<Justification> js = this.plugin.store().listUsable(towns);
      if (js.isEmpty()) {
         this.plugin.send(p, "&f使える開戦事由はありません。");
         return true;
      }
      this.plugin.send(p, "&f" + nation.getName() + " が持つ開戦事由 &7(" + js.size() + "件)");
      for (Justification j : js) {
         this.plugin.send(p, "  &e" + j.getTargetTown() + " &7… " + j.typeDisplay()
            + " / 期限 " + j.expiresAtDisplay() + " &8[id=" + j.getId() + "]");
      }
      return true;
   }

   /** 相手に開戦を申し込む。相手が承諾すれば事由と同じ扱いの許可が出る。 */
   private boolean request(Player p, String[] args) {
      if (args.length < 2) {
         this.plugin.send(p, "&f使い方: &e/war request <町>");
         return true;
      }
      Nation nation = nationOf(p);
      if (nation == null) {
         this.plugin.send(p, "&c国に属していません。攻める側は国が必要です。");
         return true;
      }
      if (!this.plugin.isLeader(p, nation)) {
         this.plugin.send(p, "&c国王だけが開戦を申し込めます。");
         return true;
      }
      Town target = TownyAPI.getInstance().getTown(args[1]);
      if (target == null) {
         this.plugin.send(p, "&c町 " + args[1] + " が見つかりません。");
         return true;
      }
      if (nation.getTowns().contains(target)) {
         this.plugin.send(p, "&c自分の国の町には申し込めません。");
         return true;
      }

      this.plugin.putRequest(target.getName(), nation.getName());
      this.plugin.send(p, "&f" + target.getName() + " に開戦を申し込みました。相手の承諾を待ちます。");
      this.plugin.notifyTown(target,
         "&e" + nation.getName() + " &fから開戦を申し込まれました。"
            + "&7受けるなら &e/war accept " + nation.getName() + " &7、断るなら &e/war deny " + nation.getName());
      return true;
   }

   /** 申し込みへの返事。町長が答える。 */
   private boolean respond(Player p, String[] args, boolean accept) {
      if (args.length < 2) {
         this.plugin.send(p, "&f使い方: &e/war " + (accept ? "accept" : "deny") + " <相手の国>");
         return true;
      }
      Resident r = TownyAPI.getInstance().getResident(p);
      Town myTown = r == null ? null : r.getTownOrNull();
      if (myTown == null) {
         this.plugin.send(p, "&c町に属していません。");
         return true;
      }
      if (myTown.getMayor() == null || !myTown.getMayor().equals(r)) {
         this.plugin.send(p, "&c町長だけが返事できます。");
         return true;
      }

      String requester = this.plugin.takeRequest(myTown.getName(), args[1]);
      if (requester == null) {
         this.plugin.send(p, "&c" + args[1] + " からの申し込みは見つかりません。");
         return true;
      }
      if (!accept) {
         this.plugin.send(p, "&f" + requester + " からの開戦を断りました。");
         return true;
      }

      Nation reqNation = TownyAPI.getInstance().getNation(requester);
      if (reqNation == null || reqNation.getCapital() == null) {
         this.plugin.send(p, "&c" + requester + " が見つかりません。");
         return true;
      }
      // 承諾は「申し込んだ国の首都」名義で持たせる。首都はその国に必ず属しているので、
      // SiegeListener の「攻撃国のどれかの町が持っているか」の判定に必ず引っかかる。
      int id = this.plugin.store().grantHours(
         reqNation.getCapital().getName(), myTown.getName(), Justification.Type.CONSENT,
         this.plugin.consentExpireHours(), 0, 0);
      if (id < 0) {
         this.plugin.send(p, "&c開戦許可の発行に失敗しました。");
         return true;
      }
      this.plugin.breakSiegeImmunity(myTown.getName());
      this.plugin.send(p, "&f" + requester + " の開戦を承諾しました。");
      this.plugin.broadcast("&e" + myTown.getName() + " &fが &e" + requester + " &fの開戦申し込みを承諾しました。");
      return true;
   }

   private static Nation nationOf(Player p) {
      Resident r = TownyAPI.getInstance().getResident(p);
      return r == null ? null : r.getNationOrNull();
   }
}
