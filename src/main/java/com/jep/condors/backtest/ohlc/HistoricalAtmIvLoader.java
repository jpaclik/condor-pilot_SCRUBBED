package com.jep.condors.backtest.ohlc;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import lombok.RequiredArgsConstructor;

/**
 * Populates historical_atm_iv by aggregating implied_vol from option_chain_snapshot.
 *
 * For each (symbol, snapshot_date), averages the implied_vol of near-ATM options
 * (|delta| between 0.45 and 0.55) across all available expirations on that date.
 * This gives a consistent daily ATM IV series per symbol, which BacktestTechnicalService
 * uses to compute a rolling 252-day IV rank percentile (0–100 scale).
 */
@Service
@RequiredArgsConstructor
public class HistoricalAtmIvLoader {

    private static final Logger log = LoggerFactory.getLogger(HistoricalAtmIvLoader.class);

    @PersistenceContext
    private EntityManager em;

    private final HistoricalAtmIvRepository atmIvRepo;

    /**
     * Loads all available (symbol, date) ATM IV values from option_chain_snapshot.
     * Skips pairs already present in historical_atm_iv (idempotent).
     *
     * @return number of new rows inserted
     */
    @SuppressWarnings("unchecked")
    public int loadAll() {
        log.info("Aggregating ATM IV from option_chain_snapshot...");

        List<Object[]> rows = em.createNativeQuery(
                "SELECT symbol, snapshot_date, AVG(implied_vol) " +
                "FROM option_chain_snapshot " +
                "WHERE implied_vol IS NOT NULL AND implied_vol > 0.01 " +
                "  AND ABS(delta) BETWEEN 0.45 AND 0.55 " +
                "GROUP BY symbol, snapshot_date"
        ).getResultList();

        log.info("Aggregate query returned {} (symbol, date) pairs", rows.size());

        // Build a set of already-loaded keys to avoid re-inserting
        Set<String> existing = new HashSet<>();
        atmIvRepo.findAll().forEach(e ->
                existing.add(e.getSymbol() + "|" + e.getTradeDate()));

        List<HistoricalAtmIvEntity> toSave = new ArrayList<>();
        LocalDateTime now = LocalDateTime.now();

        for (Object[] row : rows) {
            String symbol  = (String) row[0];
            LocalDate date = ((java.sql.Date) row[1]).toLocalDate();
            double atmIv   = ((Number) row[2]).doubleValue();

            if (existing.contains(symbol + "|" + date)) continue;

            toSave.add(HistoricalAtmIvEntity.builder()
                    .symbol(symbol)
                    .tradeDate(date)
                    .atmIv(atmIv)
                    .capturedAt(now)
                    .build());
        }

        if (!toSave.isEmpty()) {
            atmIvRepo.saveAll(toSave);
        }

        log.info("ATM IV load complete: {} new rows inserted ({} already existed)",
                toSave.size(), rows.size() - toSave.size());
        return toSave.size();
    }
}
