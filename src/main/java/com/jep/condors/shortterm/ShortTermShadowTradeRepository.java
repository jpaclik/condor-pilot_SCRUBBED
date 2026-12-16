package com.jep.condors.shortterm;

import java.time.LocalDate;
import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface ShortTermShadowTradeRepository
        extends JpaRepository<ShortTermShadowTradeEntity, Long> {

    /** Three records per symbol per expiration day (one per target delta) — prevents duplicate seeds. */
    boolean existsBySymbolAndExpirationAndTargetDelta(String symbol, LocalDate expiration, Double targetDelta);

    @Query("""
        SELECT s FROM ShortTermShadowTradeEntity s
        WHERE s.resolvedAt IS NULL
          AND s.expiration < :cutoff
          AND s.userId = :userId
        """)
    List<ShortTermShadowTradeEntity> findUnresolvedExpired(
            @Param("cutoff") LocalDate cutoff,
            @Param("userId") long userId
    );

    @Query("""
        SELECT s FROM ShortTermShadowTradeEntity s
        WHERE s.resolvedAt IS NOT NULL
          AND s.sessionHigh IS NULL
          AND s.userId = :userId
        """)
    List<ShortTermShadowTradeEntity> findResolvedMissingHighLow(
            @Param("userId") long userId
    );

    /** Records that were resolved (H/L/close populated) but never got an outcome label. */
    @Query("""
        SELECT s FROM ShortTermShadowTradeEntity s
        WHERE s.resolvedAt IS NOT NULL
          AND s.sessionHigh IS NOT NULL
          AND s.outcomeLabel IS NULL
          AND s.shortPutStrike IS NOT NULL
          AND s.userId = :userId
        """)
    List<ShortTermShadowTradeEntity> findResolvedMissingOutcome(
            @Param("userId") long userId
    );
}
