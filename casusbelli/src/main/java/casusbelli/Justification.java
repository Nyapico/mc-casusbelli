package casusbelli;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;

/**
 * 開戦を正当化する1件。
 *
 * <p>保持側・対象側とも <b>町の名前</b>で持つ。SiegeWar の包囲は「国 → 町」だが、
 * 旧 NationSystem の「国」は移行で Towny の「町」になったので、事由も町単位で持つのが
 * いちばん取りこぼしがない。攻撃できるかどうかは
 * 「攻撃国に属するどれかの町が、対象の町への事由を持っているか」で判定する
 * （{@link Store#findUsable}）。
 *
 * <p>町名を主キー代わりに使うので、改名されると追跡できなくなる。Towny の町名は
 * ユニークなので衝突はしないが、改名を追う必要が出たら uuid 列を足すこと。
 */
public final class Justification {

   /** 事由の出どころ。 */
   public enum Type {
      /** 他の町の住民に、自分の町の住民が殺された。 */
      PK,
      /** 管理者が手で付けた。 */
      ADMIN,
      /** 相手が /war accept で承諾した。 */
      CONSENT
   }

   private final int id;
   private final String holderTown;
   private final String targetTown;
   private final Type type;
   private final String createdAt;
   private final String expiresAt;
   private final boolean consumed;

   public Justification(int id, String holderTown, String targetTown, Type type,
                        String createdAt, String expiresAt, boolean consumed) {
      this.id = id;
      this.holderTown = holderTown;
      this.targetTown = targetTown;
      this.type = type;
      this.createdAt = createdAt;
      this.expiresAt = expiresAt;
      this.consumed = consumed;
   }

   public int getId() { return this.id; }
   public String getHolderTown() { return this.holderTown; }
   public String getTargetTown() { return this.targetTown; }
   public Type getType() { return this.type; }
   public String getCreatedAt() { return this.createdAt; }
   public String getExpiresAt() { return this.expiresAt; }
   public boolean isConsumed() { return this.consumed; }

   /** 期限を「2026-08-14 15:30」の形で。読めない値ならそのまま返す。 */
   public String expiresAtDisplay() {
      if (this.expiresAt == null) {
         return "不明";
      }
      try {
         return LocalDateTime.parse(this.expiresAt).format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"));
      } catch (DateTimeParseException e) {
         return this.expiresAt;
      }
   }

   /** 種別の日本語表示。 */
   public String typeDisplay() {
      switch (this.type) {
         case PK:      return "PK";
         case ADMIN:   return "管理者付与";
         case CONSENT: return "相手の承諾";
         default:      return this.type.name();
      }
   }
}
