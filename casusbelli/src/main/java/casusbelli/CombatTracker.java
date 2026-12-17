package casusbelli;

import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 直近の PvP ダメージを覚えておいて「合意の上の殴り合いだったか」を判定する。
 *
 * <p>旧 NationSystem の CasusBelliManager から移植。狙いは
 * <b>殴り返していた相手に負けただけの死を事由にしない</b>こと。
 * 一方的に狩られた被害者だけが事由を得る。
 *
 * <p>記録はこのサーバーのメモリだけに持つ。再起動で消えるが、失われるのは
 * 直近60秒の戦闘履歴なので実害はない。
 */
public final class CombatTracker {

   /** これを超えたら期限切れを一掃する。専用タイマーは立てない。 */
   private static final int SWEEP_THRESHOLD = 1000;

   private final ConcurrentHashMap<String, Long> damageNanos = new ConcurrentHashMap<>();
   private final int windowSeconds;

   public CombatTracker(int windowSeconds) {
      this.windowSeconds = Math.max(1, windowSeconds);
   }

   /**
    * PvP ダメージを記録する。ダメージのたびに呼ばれる hot path なので、
    * Map への put 以上のことは基本しない。
    */
   public void record(UUID damager, UUID victim) {
      if (damager == null || victim == null || damager.equals(victim)) {
         return;
      }
      long now = System.nanoTime();
      this.damageNanos.put(damager + "|" + victim, now);

      if (this.damageNanos.size() > SWEEP_THRESHOLD) {
         long window = this.windowSeconds * 1_000_000_000L;
         this.damageNanos.values().removeIf(t -> now - t > window);
      }
   }

   /**
    * 「victim が killer に、直近 window 秒以内にダメージを与えていた」なら true。
    *
    * <p>見るのは「どちらが先に殴ったか」ではなく「victim → killer のダメージが窓の中にあるか」。
    * 乱闘では双方向に記録が付くので、どちらが死んでも事由なしになる。これは意図どおりで、
    * 合意の上の戦闘は事由の対象外という判断。
    */
   public boolean wasMutual(UUID killer, UUID victim) {
      if (killer == null || victim == null) {
         return false;
      }
      Long recorded = this.damageNanos.get(victim + "|" + killer);
      if (recorded == null) {
         return false;
      }
      return System.nanoTime() - recorded <= this.windowSeconds * 1_000_000_000L;
   }
}
