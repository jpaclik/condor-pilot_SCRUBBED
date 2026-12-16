package com.jep.condors.analytics.learning;

import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

@Repository
public interface PositionLearningRecordRepository
        extends JpaRepository<PositionLearningRecord, Long> {

    /**
     * Used when rebuilding PLRs in batch.
     * Allows idempotent overwrite via save().
     */
    boolean existsByPositionId(Long positionId);

    /**
     * Retrieve all PLRs for a given symbol.
     * Useful for symbol-specific tuning and failure analysis.
     */
    List<PositionLearningRecord> findBySymbolOrderByPositionIdAsc(String symbol);

    /**
     * Pull only winning or losing positions.
     * outcomeType values expected: WIN / LOSS / BREAKEVEN
     */
    List<PositionLearningRecord> findByOutcomeType(String outcomeType);

    /**
     * Filter by first defense trigger to evaluate rule effectiveness.
     * Example values: DELTA / GEX / PROFIT / TIME
     */
    List<PositionLearningRecord> findByFirstDefenseTrigger(String trigger);

    /**
     * Find positions where regret heuristics flagged issues.
     * This is gold for tuning.
     */
    List<PositionLearningRecord> findByRegretScoreGreaterThanEqual(int regretScore);

    /**
     * Identify positions that hit max loss.
     */
    List<PositionLearningRecord> findByMaxLossHitTrue();

    /**
     * Pull positions where GEX regime flipped during the trade.
     */
    List<PositionLearningRecord> findByGexRegimeFlippedTrue();
}
