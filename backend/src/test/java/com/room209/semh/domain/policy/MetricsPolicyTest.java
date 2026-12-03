package com.room209.semh.domain.policy;

import org.junit.jupiter.api.Test;
import java.math.BigDecimal;
import static org.junit.jupiter.api.Assertions.*;
import static com.room209.semh.domain.policy.MetricsPolicy.*;

class MetricsPolicyTest {
    private final MetricsPolicy policy = new MetricsPolicy();

    @Test
    void calculatesPercentageWithoutIntegerDivision() {
        var result = policy.calculateOccupancy(new OccupancyInput(3L, 4L, DataQuality.VALID));
        assertEquals(0, new BigDecimal("75").compareTo(result.percent()));
        assertNull(result.reason());
    }

    @Test
    void distinguishesEmptyParkingFromUnavailableCapacity() {
        assertEquals(0, BigDecimal.ZERO.compareTo(policy.calculateOccupancy(
                new OccupancyInput(0L, 4L, DataQuality.VALID)).percent()));
        assertUnavailable(new OccupancyInput(0L, 0L, DataQuality.VALID),
                UnavailableReason.NO_USABLE_CAPACITY);
    }

    @Test
    void missingCountsAreNotZero() {
        assertUnavailable(new OccupancyInput(null, 4L, DataQuality.VALID), UnavailableReason.MISSING_DATA);
        assertUnavailable(new OccupancyInput(1L, null, DataQuality.VALID), UnavailableReason.MISSING_DATA);
    }

    @Test
    void rejectsImpossibleCountsInsteadOfClampingPercentage() {
        for (var input : new OccupancyInput[] {
                new OccupancyInput(-1L, 4L, DataQuality.VALID),
                new OccupancyInput(0L, -1L, DataQuality.VALID),
                new OccupancyInput(5L, 4L, DataQuality.VALID),
                new OccupancyInput(1L, 0L, DataQuality.VALID) }) {
            assertUnavailable(input, UnavailableReason.INCONSISTENT_DATA);
        }
    }

    @Test
    void honorsCallerQualityEvenWhenCountsLookValid() {
        assertUnavailable(new OccupancyInput(3L, 4L, DataQuality.STALE_DATA), UnavailableReason.STALE_DATA);
        assertUnavailable(new OccupancyInput(3L, 4L, DataQuality.MISSING_DATA), UnavailableReason.MISSING_DATA);
        assertUnavailable(new OccupancyInput(3L, 4L, DataQuality.INCONSISTENT_DATA), UnavailableReason.INCONSISTENT_DATA);
    }

    @Test
    void doesNotRoundNearThresholdUpTo85Percent() {
        var result = policy.calculateOccupancy(new OccupancyInput(84999L, 100000L, DataQuality.VALID));
        assertTrue(result.percent().compareTo(new BigDecimal("85")) < 0);
    }

    @Test
    void handlesLargeCountsWithoutLongMultiplicationOverflow() {
        var result = policy.calculateOccupancy(new OccupancyInput(Long.MAX_VALUE, Long.MAX_VALUE, DataQuality.VALID));
        assertEquals(0, new BigDecimal("100").compareTo(result.percent()));
    }

    @Test
    void requiresExplicitInputAndQuality() {
        assertThrows(NullPointerException.class, () -> policy.calculateOccupancy(null));
        assertThrows(NullPointerException.class, () -> policy.calculateOccupancy(new OccupancyInput(1L, 2L, null)));
    }

    private void assertUnavailable(OccupancyInput input, UnavailableReason reason) {
        var result = policy.calculateOccupancy(input);
        assertNull(result.percent());
        assertEquals(reason, result.reason());
    }
}
