package com.jep.condors.analytics.shadow;

import java.time.LocalDate;
import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface ShadowMarketDataRepository extends JpaRepository<DailySpreadValue, Long> {

    @Query("SELECT d FROM DailySpreadValue d WHERE d.symbol = :symbol AND d.expiration = :expiration AND d.date >= :startDate ORDER BY d.date ASC")
    List<DailySpreadValue> loadDailySpreadValues(
            @Param("symbol") String symbol,
            @Param("expiration") LocalDate expiration,
            @Param("startDate") LocalDate startDate
    );

    boolean existsBySymbolAndExpirationAndDate(String symbol, LocalDate expiration, LocalDate date);
}
