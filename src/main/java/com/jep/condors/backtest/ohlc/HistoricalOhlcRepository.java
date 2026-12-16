package com.jep.condors.backtest.ohlc;

import java.time.LocalDate;
import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;

public interface HistoricalOhlcRepository extends JpaRepository<HistoricalOhlcEntity, Long> {

    List<HistoricalOhlcEntity> findBySymbolAndTradeDateLessThanEqualOrderByTradeDateAsc(
            String symbol, LocalDate upToDate);

    boolean existsBySymbolAndTradeDate(String symbol, LocalDate tradeDate);

    long countBySymbolAndTradeDateBetween(String symbol, LocalDate start, LocalDate end);
}
