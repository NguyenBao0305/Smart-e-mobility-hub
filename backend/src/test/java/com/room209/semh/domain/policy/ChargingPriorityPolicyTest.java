package com.room209.semh.domain.policy;

import static org.junit.jupiter.api.Assertions.*;

import java.math.BigDecimal;
import java.time.*;
import org.junit.jupiter.api.Test;

class ChargingPriorityPolicyTest {
  final OffsetDateTime now = OffsetDateTime.parse("2026-11-06T12:00:00Z");

  ChargingPriorityPolicy.Priority p(Integer battery, boolean emergency, Integer rank, long id) {
    return ChargingPriorityPolicy.calculate(
        battery,
        emergency,
        rank,
        now.minusMinutes(30),
        now,
        id,
        new BigDecimal("0.5"),
        new BigDecimal("0.5"),
        new BigDecimal("0.3"),
        new BigDecimal("0.2"));
  }

  @Test
  void overrideCannotCrossSafetyClass() {
    assertTrue(ChargingPriorityPolicy.ORDER.compare(p(19, false, null, 1), p(20, false, 1, 2)) < 0);
    assertTrue(ChargingPriorityPolicy.ORDER.compare(p(50, true, null, 3), p(1, false, 1, 4)) < 0);
  }

  @Test
  void unknownBatteryIsLowestEvenWithEmergencyFlag() {
    assertTrue(
        ChargingPriorityPolicy.ORDER.compare(p(null, true, 1, 1), p(100, false, null, 2)) > 0);
  }

  @Test
  void normalizedWeightsAndWaitingGiveExpectedScore() {
    assertEquals(0, new BigDecimal("0.65").compareTo(p(20, false, null, 1).score()));
  }

  @Test
  void deterministicTieBreakAndInvalidWeights() {
    assertTrue(
        ChargingPriorityPolicy.ORDER.compare(p(30, false, null, 1), p(30, false, null, 2)) < 0);
    assertThrows(
        IllegalArgumentException.class,
        () ->
            ChargingPriorityPolicy.calculate(
                30,
                false,
                null,
                now,
                now,
                1,
                BigDecimal.ZERO,
                BigDecimal.ONE,
                BigDecimal.ONE,
                BigDecimal.ZERO));
  }
}
