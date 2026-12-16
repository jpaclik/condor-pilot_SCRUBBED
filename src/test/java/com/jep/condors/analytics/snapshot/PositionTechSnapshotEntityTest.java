package com.jep.condors.analytics.snapshot;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/**
 * earnings_within_trade must reflect whether a scheduled earnings event falls inside the trade
 * window (entry -> expiry), derived from the normalized days_to_earnings and the entry DTE. It was
 * previously a hardcoded {@code false} stub, so every earnings-effect study on outcomes was blind.
 */
class PositionTechSnapshotEntityTest {

    private static EntryCandidateSnapshotEntity entryWith(Long normalizedDaysToEarnings, int entryDte) {
        EntryCandidateSnapshotEntity e = new EntryCandidateSnapshotEntity();
        e.setEntryDte(entryDte);
        e.setDaysToEarnings(normalizedDaysToEarnings);
        return e;
    }

    @Test
    void from_noEarningsDate_notWithinTrade() {
        assertThat(PositionTechSnapshotEntity.from(entryWith(null, 44)).isEarningsWithinTrade())
                .isFalse();
    }

    @Test
    void from_earningsBeforeExpiry_isWithinTrade() {
        // SPG 596: earnings 33 days out on a 44 DTE spread — the trade spans the print.
        assertThat(PositionTechSnapshotEntity.from(entryWith(33L, 44)).isEarningsWithinTrade())
                .isTrue();
    }

    @Test
    void from_earningsAfterExpiry_notWithinTrade() {
        assertThat(PositionTechSnapshotEntity.from(entryWith(50L, 44)).isEarningsWithinTrade())
                .isFalse();
    }

    @Test
    void from_earningsToday_isWithinTrade() {
        assertThat(PositionTechSnapshotEntity.from(entryWith(0L, 44)).isEarningsWithinTrade())
                .isTrue();
    }

    private static EntryCandidateSnapshotEntity entryWithDividend(Long normalizedDaysToDividend, int entryDte) {
        EntryCandidateSnapshotEntity e = new EntryCandidateSnapshotEntity();
        e.setEntryDte(entryDte);
        e.setDaysToDividend(normalizedDaysToDividend);
        return e;
    }

    @Test
    void from_noDividendDate_notWithinTrade() {
        assertThat(PositionTechSnapshotEntity.from(entryWithDividend(null, 44)).isDividendWithinTrade())
                .isFalse();
    }

    @Test
    void from_dividendBeforeExpiry_isWithinTrade() {
        assertThat(PositionTechSnapshotEntity.from(entryWithDividend(10L, 44)).isDividendWithinTrade())
                .isTrue();
    }

    @Test
    void from_dividendAfterExpiry_notWithinTrade() {
        assertThat(PositionTechSnapshotEntity.from(entryWithDividend(50L, 44)).isDividendWithinTrade())
                .isFalse();
    }
}
