package com.room209.semh.domain.policy;

import java.math.*;
import java.time.*;

public final class ChargingPriorityPolicy {
  public record Priority(
      int safetyClass, Integer rank, BigDecimal score, OffsetDateTime queuedAt, long id) {}

  public static Priority calculate(
      Integer battery,
      boolean emergency,
      Integer rank,
      OffsetDateTime queued,
      OffsetDateTime now,
      long id,
      BigDecimal urgency,
      BigDecimal bw,
      BigDecimal uw,
      BigDecimal ww) {
    if (bw.signum() < 0
        || uw.signum() < 0
        || ww.signum() < 0
        || bw.add(uw).add(ww).compareTo(BigDecimal.ONE) != 0
        || urgency.signum() < 0
        || urgency.compareTo(BigDecimal.ONE) > 0)
      throw new IllegalArgumentException("Invalid priority configuration");
    if (battery != null && (battery < 0 || battery > 100))
      throw new IllegalArgumentException("Invalid battery");
    if (battery == null) return new Priority(3, null, BigDecimal.ZERO, queued, id);
    var need = BigDecimal.valueOf(100 - battery).divide(BigDecimal.valueOf(100));
    var wait =
        BigDecimal.valueOf(Math.max(0, Math.min(Duration.between(queued, now).toSeconds(), 3600)))
            .divide(BigDecimal.valueOf(3600), MathContext.DECIMAL64);
    return new Priority(
        emergency ? 0 : battery < 20 ? 1 : 2,
        rank,
        bw.multiply(need).add(uw.multiply(urgency)).add(ww.multiply(wait)),
        queued,
        id);
  }

  public static final java.util.Comparator<Priority> ORDER =
      java.util.Comparator.comparingInt(Priority::safetyClass)
          .thenComparing(p -> p.rank() == null ? Integer.MAX_VALUE : p.rank())
          .thenComparing(Priority::score, java.util.Comparator.reverseOrder())
          .thenComparing(Priority::queuedAt)
          .thenComparingLong(Priority::id);
}
