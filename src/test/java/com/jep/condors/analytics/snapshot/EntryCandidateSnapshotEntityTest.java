package com.jep.condors.analytics.snapshot;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/**
 * days_to_earnings on the entry snapshot must carry a clean, analysis-ready value derived from the
 * CompanyCalendarHelper encoding (-1 = today, 0 = none/unknown, >0 = days out). Normalized form:
 * null = no known earnings, 0 = earnings today, N = N days out.
 */
class EntryCandidateSnapshotEntityTest {

    @Test
    void normalizeDaysToEarnings_null_returnsNull() {
        assertThat(EntryCandidateSnapshotEntity.normalizeDaysToEvent(null)).isNull();
    }

    @Test
    void normalizeDaysToEarnings_zeroMeansNoEarningsFound_returnsNull() {
        assertThat(EntryCandidateSnapshotEntity.normalizeDaysToEvent(0L)).isNull();
    }

    @Test
    void normalizeDaysToEarnings_minusOneMeansToday_returnsZero() {
        assertThat(EntryCandidateSnapshotEntity.normalizeDaysToEvent(-1L)).isEqualTo(0L);
    }

    @Test
    void normalizeDaysToEarnings_positiveDays_passesThrough() {
        assertThat(EntryCandidateSnapshotEntity.normalizeDaysToEvent(33L)).isEqualTo(33L);
    }
}
