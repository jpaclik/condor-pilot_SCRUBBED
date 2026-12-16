package com.jep.condors.analytics.shadow;

import java.time.LocalDate;
import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.jep.condors.analytics.shadow.ShadowTradeRepository.SymbolHitRate;

public interface ShadowTradeRepository
        extends JpaRepository<ShadowTradeEntity, Long> {

    List<ShadowTradeEntity> findByStateAndUserId(ShadowTradeState state, long userId);
    boolean existsByEntryCandidateSnapshotId(Long entryCandidateSnapshotId);

    /**
     * Per-symbol win rate across all resolved, non-invalidated shadow trades.
     * Minimum 5 trades required before the result is meaningful — callers should
     * filter by {@code getTotal() >= 5} before displaying.
     */
    @Query("""
        select s.symbol       as symbol,
               count(s)       as total,
               sum(case when s.outcome in (
                   com.jep.condors.analytics.shadow.ShadowTradeOutcome.PROFIT_TARGET_HIT,
                   com.jep.condors.analytics.shadow.ShadowTradeOutcome.EXPIRED_WORTHLESS,
                   com.jep.condors.analytics.shadow.ShadowTradeOutcome.PARTIAL_PROFIT)
                   then 1L else 0L end) as wins,
               avg(s.finalPnlPct) as avgPnl
        from ShadowTradeEntity s
        where s.state = com.jep.condors.analytics.shadow.ShadowTradeState.RESOLVED
          and s.outcome not in (
               com.jep.condors.analytics.shadow.ShadowTradeOutcome.INVALIDATED_EARNINGS,
               com.jep.condors.analytics.shadow.ShadowTradeOutcome.INVALIDATED_REGIME,
               com.jep.condors.analytics.shadow.ShadowTradeOutcome.INVALIDATED_DATA)
        group by s.symbol
        """)
    List<SymbolHitRate> findHitRateBySymbol();

    interface SymbolHitRate {
        String getSymbol();
        Long   getTotal();
        Long   getWins();
        Double getAvgPnl();
    }

    /**
     * True if an ACTIVE shadow trade already exists for this exact position structure.
     * Prevents duplicate shadows when the same symbol/expiration/strikes is alerted
     * multiple times across different GEX scan snapshots.
     * NULL-safe comparison is required because call-only and put-only spreads have
     * null on the opposite side's strikes.
     */
    @Query("""
        SELECT COUNT(s) > 0 FROM ShadowTradeEntity s
        WHERE s.symbol     = :symbol
          AND s.expiration = :expiration
          AND s.strategy   = :strategy
          AND s.state      = 'ACTIVE'
          AND (s.shortPutStrike  = :shortPutStrike  OR (s.shortPutStrike  IS NULL AND :shortPutStrike  IS NULL))
          AND (s.longPutStrike   = :longPutStrike   OR (s.longPutStrike   IS NULL AND :longPutStrike   IS NULL))
          AND (s.shortCallStrike = :shortCallStrike OR (s.shortCallStrike IS NULL AND :shortCallStrike IS NULL))
          AND (s.longCallStrike  = :longCallStrike  OR (s.longCallStrike  IS NULL AND :longCallStrike  IS NULL))
        """)
    boolean existsActiveByStructure(
            @Param("symbol")          String symbol,
            @Param("expiration")      LocalDate expiration,
            @Param("strategy")        String strategy,
            @Param("shortPutStrike")  Double shortPutStrike,
            @Param("longPutStrike")   Double longPutStrike,
            @Param("shortCallStrike") Double shortCallStrike,
            @Param("longCallStrike")  Double longCallStrike
    );

}
