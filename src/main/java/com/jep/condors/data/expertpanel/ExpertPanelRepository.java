package com.jep.condors.data.expertpanel;

import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Repository
@RequiredArgsConstructor
@Slf4j
public class ExpertPanelRepository {

    private final JdbcTemplate jdbcTemplate;

    private static final int DEFAULT_LOOKBACK_DAYS = 7;

    public Map<String, ExpertActivitySummary> loadRecentActivity(String expirationDate) {
        return loadRecentActivity(expirationDate, DEFAULT_LOOKBACK_DAYS);
    }

    /**
     * Returns expert panel activity for the given expiration date only.
     * Symbols where experts traded a different expiration are excluded entirely.
     * OTM% figures are computed against the underlying price at fill time.
     */
    public Map<String, ExpertActivitySummary> loadRecentActivity(String expirationDate, int lookbackDays) {

        // Order-level stats: only orders that have at least one leg on the target expiration.
        // Uses EXISTS to avoid double-counting when an order has multiple legs.
        // Leg-level stats: short counts and OTM% for the same expiration.
        // INNER JOIN means symbols only appear if both sides match.
        String sql = """
                SELECT
                    o.underlying_symbol,
                    o.order_count,
                    o.trader_count,
                    o.traders,
                    o.strategies,
                    o.avg_ivr,
                    l.put_short_count,
                    l.call_short_count,
                    l.avg_put_short_otm_pct,
                    l.avg_call_short_otm_pct,
                    l.most_recent_fill_at
                FROM (
                    SELECT
                        vo.underlying_symbol,
                        COUNT(*)                    AS order_count,
                        COUNT(DISTINCT vo.trader)   AS trader_count,
                        GROUP_CONCAT(DISTINCT vo.trader           ORDER BY vo.trader         SEPARATOR ',') AS traders,
                        GROUP_CONCAT(DISTINCT TRIM(vo.strategy)   ORDER BY TRIM(vo.strategy) SEPARATOR ', ') AS strategies,
                        AVG(vo.iv_rank)             AS avg_ivr
                    FROM tasty_follow.v_orders vo
                    WHERE vo.filled_et >= DATE_SUB(NOW(), INTERVAL ? DAY)
                      AND vo.underlying_symbol NOT LIKE '/%'
                      AND EXISTS (
                          SELECT 1 FROM tasty_follow.order_legs ol2
                          WHERE ol2.order_id = vo.id AND DATE(ol2.expiration_date) = DATE(?)
                      )
                    GROUP BY vo.underlying_symbol
                ) o
                INNER JOIN (
                    SELECT
                        ol.underlying_symbol,
                        SUM(CASE WHEN ol.call_or_put = 'P' AND ol.action = 'selltoopen' THEN 1 ELSE 0 END) AS put_short_count,
                        AVG(CASE WHEN ol.call_or_put = 'P' AND ol.action = 'selltoopen'
                                 THEN (vo.underlying_price - ol.strike_price) / vo.underlying_price * 100
                                 ELSE NULL END) AS avg_put_short_otm_pct,
                        SUM(CASE WHEN ol.call_or_put = 'C' AND ol.action = 'selltoopen' THEN 1 ELSE 0 END) AS call_short_count,
                        AVG(CASE WHEN ol.call_or_put = 'C' AND ol.action = 'selltoopen'
                                 THEN (ol.strike_price - vo.underlying_price) / vo.underlying_price * 100
                                 ELSE NULL END) AS avg_call_short_otm_pct,
                        MAX(vo.filled_et)           AS most_recent_fill_at
                    FROM tasty_follow.order_legs ol
                    JOIN tasty_follow.v_orders vo ON vo.id = ol.order_id
                    WHERE vo.filled_et >= DATE_SUB(NOW(), INTERVAL ? DAY)
                      AND ol.underlying_symbol NOT LIKE '/%'
                      AND DATE(ol.expiration_date) = DATE(?)
                    GROUP BY ol.underlying_symbol
                ) l ON o.underlying_symbol = l.underlying_symbol
                """;

        try {
            List<Map<String, Object>> rows = jdbcTemplate.queryForList(
                    sql, lookbackDays, expirationDate, lookbackDays, expirationDate);
            Map<String, ExpertActivitySummary> result = new HashMap<>();

            for (Map<String, Object> row : rows) {
                String symbol      = (String) row.get("underlying_symbol");
                int orderCount     = ((Number) row.get("order_count")).intValue();
                int traderCount    = ((Number) row.get("trader_count")).intValue();
                String tradersRaw  = (String) row.get("traders");
                String strategies  = (String) row.get("strategies");
                Double avgIvr      = row.get("avg_ivr") != null ? ((Number) row.get("avg_ivr")).doubleValue() : null;
                int putShortCount  = ((Number) row.get("put_short_count")).intValue();
                int callShortCount = ((Number) row.get("call_short_count")).intValue();
                Double avgPutOtm   = row.get("avg_put_short_otm_pct")  != null ? ((Number) row.get("avg_put_short_otm_pct")).doubleValue()  : null;
                Double avgCallOtm  = row.get("avg_call_short_otm_pct") != null ? ((Number) row.get("avg_call_short_otm_pct")).doubleValue() : null;
                Object fillAtRaw = row.get("most_recent_fill_at");
                long mostRecentFillMs = 0L;
                if (fillAtRaw instanceof java.sql.Timestamp ts) {
                    mostRecentFillMs = ts.getTime();
                } else if (fillAtRaw instanceof java.time.LocalDateTime ldt) {
                    mostRecentFillMs = ldt.atZone(java.time.ZoneId.of("America/New_York")).toInstant().toEpochMilli();
                }

                List<String> traders = tradersRaw != null
                        ? Arrays.asList(tradersRaw.split(","))
                        : List.of();

                result.put(symbol, new ExpertActivitySummary(
                        symbol, traderCount, orderCount, traders, strategies, avgIvr, mostRecentFillMs,
                        putShortCount, callShortCount, avgPutOtm, avgCallOtm
                ));
            }

            log.debug("ExpertPanelRepository loaded {} symbols for exp={} (lookback={}d)",
                    result.size(), expirationDate, lookbackDays);
            return result;

        } catch (Exception e) {
            log.warn("ExpertPanelRepository failed to load activity for exp={}: {}", expirationDate, e.getMessage());
            return Map.of();
        }
    }
}
