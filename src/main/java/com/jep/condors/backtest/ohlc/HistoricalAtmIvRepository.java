package com.jep.condors.backtest.ohlc;

import java.time.LocalDate;
import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;

public interface HistoricalAtmIvRepository extends JpaRepository<HistoricalAtmIvEntity, Long> {

    List<HistoricalAtmIvEntity> findBySymbolAndTradeDateBetweenOrderByTradeDateAsc(
            String symbol, LocalDate start, LocalDate end);

    boolean existsBySymbolAndTradeDate(String symbol, LocalDate tradeDate);
}
