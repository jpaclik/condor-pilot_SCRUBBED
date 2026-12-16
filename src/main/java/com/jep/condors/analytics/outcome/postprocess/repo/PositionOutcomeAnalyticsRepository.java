package com.jep.condors.analytics.outcome.postprocess.repo;

import java.util.List;

import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;

import com.jep.condors.analytics.outcome.postprocess.dto.*;

public interface PositionOutcomeAnalyticsRepository
        extends Repository<com.jep.condors.analytics.outcome.PositionOutcomeEntity, Long> {

    // Excludes early test positions (ENTRY < 17) where P&L was never recorded.
    // MySQL extracts the numeric ENTRY version from logic_version strings like "ENTRY=31;DEF=7;EDGE=2".
    String VERSION_FILTER =
            "CAST(SUBSTRING_INDEX(SUBSTRING_INDEX(logic_version, ';', 1), '=', -1) AS UNSIGNED) >= 17";

    @Query(value = """
            SELECT
                COUNT(*)                                                  AS trades,
                AVG(realized_pl_percent)                                  AS avgPlPercent,
                AVG(CASE WHEN realized_pl_percent > 0 THEN 1 ELSE 0 END) AS winRate,
                AVG(time_in_trade_minutes) / 1440.0                       AS avgTimeInTradeDays
            FROM position_outcome
            WHERE CAST(SUBSTRING_INDEX(SUBSTRING_INDEX(logic_version, ';', 1), '=', -1) AS UNSIGNED) >= 17
            """, nativeQuery = true)
    OutcomeSummaryRow getOverallSummary();

    @Query("""
            SELECT new com.jep.condors.analytics.outcome.postprocess.dto.RegimePerformanceRow(
                p.smaRegime,
                p.rsiBucket,
                p.ivrBucket,
                COUNT(p),
                AVG(p.realizedPlPercent),
                AVG(CASE WHEN p.realizedPlPercent > 0 THEN 1.0 ELSE 0.0 END)
            )
            FROM PositionOutcomeEntity p
            GROUP BY p.smaRegime, p.rsiBucket, p.ivrBucket
            """)
    List<RegimePerformanceRow> getRegimePerformance();

    @Query("""
            SELECT new com.jep.condors.analytics.outcome.postprocess.dto.GexPerformanceRow(
                p.gexBias,
                COUNT(p),
                AVG(p.realizedPlPercent),
                AVG(p.rollCount),
                AVG(p.maxDeltaBreach)
            )
            FROM PositionOutcomeEntity p
            GROUP BY p.gexBias
            """)
    List<GexPerformanceRow> getGexPerformance();

    @Query("""
            SELECT new com.jep.condors.analytics.outcome.postprocess.dto.RollEffectivenessRow(
                p.rollCount,
                COUNT(p),
                AVG(p.realizedPlPercent),
                AVG(p.timeInTradeMinutes) / 1440.0
            )
            FROM PositionOutcomeEntity p
            GROUP BY p.rollCount
            ORDER BY p.rollCount
            """)
    List<RollEffectivenessRow> getRollEffectiveness();

    @Query(value = """
            SELECT
                FLOOR(composite_score * 10)                               AS scoreBucket,
                COUNT(*)                                                  AS trades,
                AVG(realized_pl_percent)                                  AS avgPlPercent,
                AVG(CASE WHEN realized_pl_percent > 0 THEN 1 ELSE 0 END) AS winRate
            FROM position_outcome
            WHERE CAST(SUBSTRING_INDEX(SUBSTRING_INDEX(logic_version, ';', 1), '=', -1) AS UNSIGNED) >= 17
            GROUP BY scoreBucket
            ORDER BY scoreBucket
            """, nativeQuery = true)
    List<ScoreValidationRow> getCompositeScoreValidation();

    @Query(value = """
            SELECT
                CASE
                    WHEN blended_score >= 0.68 THEN 'A_GE_068'
                    WHEN blended_score >= 0.62 THEN 'B_062_068'
                    WHEN blended_score >= 0.55 THEN 'C_055_062'
                    ELSE                             'D_LT_055'
                END                                                       AS scoreBand,
                gex_bias                                                  AS gexBias,
                strategy_type                                             AS strategyType,
                COUNT(*)                                                  AS trades,
                AVG(CASE WHEN realized_pl_percent > 0 THEN 1 ELSE 0 END) AS winRate,
                AVG(realized_pl_percent)                                  AS avgPlPercent
            FROM position_outcome
            WHERE CAST(SUBSTRING_INDEX(SUBSTRING_INDEX(logic_version, ';', 1), '=', -1) AS UNSIGNED) >= 17
              AND strategy_type IN ('PUT_SPREAD', 'CALL_SPREAD')
            GROUP BY scoreBand, gexBias, strategyType
            ORDER BY scoreBand, gexBias, strategyType
            """, nativeQuery = true)
    List<ScoreGexCrossTabRow> getScoreGexCrossTab();
}
