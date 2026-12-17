package casusbelli;

import java.util.List;

import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;

import com.palmergames.bukkit.towny.TownyAPI;
import com.palmergames.bukkit.towny.object.Town;

/** /waradmin — 事由の一覧・付与・取り消し・旧データ取り込み。 */
public final class AdminCommand implements CommandExecutor {

   private final CasusBelliMain plugin;

   public AdminCommand(CasusBelliMain plugin) {
      this.plugin = plugin;
   }

   @Override
   public boolean onCommand(CommandSender sender, Command cmd, String label, String[] args) {
      String sub = args.length == 0 ? "help" : args[0].toLowerCase();

      switch (sub) {
         case "list": {
            List<Justification> js = this.plugin.store().listAllUsable();
            this.plugin.send(sender, "&f有効な開戦事由 &7(" + js.size() + "件)");
            for (Justification j : js) {
               this.plugin.send(sender, "  &8[" + j.getId() + "] &e" + j.getHolderTown()
                  + " &f→ &e" + j.getTargetTown() + " &7" + j.typeDisplay() + " / 期限 " + j.expiresAtDisplay());
            }
            return true;
         }
         case "grant": {
            if (args.length < 3) {
               this.plugin.send(sender, "&f使い方: &e/waradmin grant <保持する町> <対象の町>");
               return true;
            }
            Town holder = TownyAPI.getInstance().getTown(args[1]);
            Town target = TownyAPI.getInstance().getTown(args[2]);
            if (holder == null) { this.plugin.send(sender, "&c町 " + args[1] + " が見つかりません。"); return true; }
            if (target == null) { this.plugin.send(sender, "&c町 " + args[2] + " が見つかりません。"); return true; }

            // 管理者付与は重複制限・保有上限を無視する（意図して出すものなので）。
            int id = this.plugin.store().grant(holder.getName(), target.getName(),
               Justification.Type.ADMIN, this.plugin.expireDays(), 0, 0);
            if (id > 0) {
               this.plugin.breakSiegeImmunity(target.getName());
               this.plugin.send(sender, "&f付与しました &8[id=" + id + "] &e"
                  + holder.getName() + " &f→ &e" + target.getName());
               this.plugin.notifyTown(holder, "&e" + target.getName() + " &fに対する開戦事由が管理者から付与されました。");
            } else {
               this.plugin.send(sender, "&c付与に失敗しました。");
            }
            return true;
         }
         case "revoke": {
            if (args.length < 2) {
               this.plugin.send(sender, "&f使い方: &e/waradmin revoke <id>");
               return true;
            }
            int id;
            try {
               id = Integer.parseInt(args[1]);
            } catch (NumberFormatException e) {
               this.plugin.send(sender, "&cid は数字で指定してください。");
               return true;
            }
            this.plugin.send(sender, this.plugin.store().revoke(id)
               ? "&f取り消しました &8[id=" + id + "]"
               : "&c取り消せませんでした（既に消費済みか、存在しない）。");
            return true;
         }
         case "import": {
            int n = this.plugin.importLegacy();
            this.plugin.send(sender, "&f旧 NationSystem から &e" + n + "件 &f取り込みました。");
            return true;
         }
         default:
            this.plugin.send(sender, "&f使い方: &e/waradmin list &7| &egrant <町> <町> &7| &erevoke <id> &7| &eimport");
            return true;
      }
   }
}
