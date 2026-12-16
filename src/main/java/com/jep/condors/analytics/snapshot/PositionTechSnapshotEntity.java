package com.jep.condors.analytics.snapshot;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import lombok.Data;
import lombok.NoArgsConstructor;

@Entity
@Table(name = "position_tech_snapshot")
@Data
@NoArgsConstructor
public class PositionTechSnapshotEntity {

    @Id
    @Column(name = "position_id", nullable = false)
    private Long positionId;
    
    @Column(name = "sma_30")
    private Double sma30;

    @Column(name = "sma_200")
    private Double sma200;

    @Column(name = "underlying_price")
    private Double underlyingPrice;

    /* Trend */
    @Column(name = "sma_regime", nullable = false, length = 16)
    private String smaRegime;

    /* Momentum */
    @Column(name = "rsi_bucket", nullable = false, length = 16)
    private String rsiBucket;

    /* Volatility */
    @Column(name = "ivr_bucket", nullable = false, length = 16)
    private String ivrBucket;

    @Column(name = "atr_percentile_bucket", nullable = false, length = 16)
    private String atrPercentileBucket;

    /* Greeks at entry */
    @Column(name = "short_put_delta")
    private Double shortPutDelta;

    @Column(name = "short_call_delta")
    private Double shortCallDelta;

    /* Event risk */
    @Column(name = "earnings_within_trade", nullable = false)
    private boolean earningsWithinTrade;

    @Column(name = "dividend_within_trade", nullable = false)
    private boolean dividendWithinTrade;
    
    public static PositionTechSnapshotEntity from(
            EntryCandidateSnapshotEntity entry
    ) {
        PositionTechSnapshotEntity e = new PositionTechSnapshotEntity();

        e.setUnderlyingPrice(entry.getUnderlyingPrice());
        e.setSma30(entry.getSma30());
        e.setSma200(entry.getSma200());

        e.setSmaRegime(entry.getSmaRegime());
        e.setRsiBucket(entry.getRsiBucket());
        e.setIvrBucket(entry.getIvrBucket());
        e.setAtrPercentileBucket(entry.getAtrBucket());

        e.setShortPutDelta(entry.getEntryShortPutDelta());
        e.setShortCallDelta(entry.getEntryShortCallDelta());

        // Event risk — an earnings/ex-dividend event is "within trade" when its normalized days-out
        // (null = none, 0 = today, N = N days out) falls on or before expiry (entry DTE).
        int entryDte = entry.getEntryDte();
        Long daysToEarnings = entry.getDaysToEarnings();
        e.setEarningsWithinTrade(daysToEarnings != null && daysToEarnings <= entryDte);
        Long daysToDividend = entry.getDaysToDividend();
        e.setDividendWithinTrade(daysToDividend != null && daysToDividend <= entryDte);

        return e;
    }

}
