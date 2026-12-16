package com.jep.condors.gex.data;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface GexProfileSnapshotRepository extends JpaRepository<GexProfileSnapshotEntity, Long> {

    /**
     * Latest snapshot for symbol/exp, used as "current" profile.
     */
    Optional<GexProfileSnapshotEntity> findTopBySymbolAndExpDateOrderByCapturedAtDesc(
            String symbol,
            String expDate
    );

    /**
     * Previous snapshot before a given time, used for wallTrend.
     */
    Optional<GexProfileSnapshotEntity> findTopBySymbolAndExpDateAndCapturedAtBeforeOrderByCapturedAtDesc(
            String symbol,
            String expDate,
            Instant capturedAt
    );
    
    List<GexProfileSnapshotEntity>
    findBySymbolAndExpDateAndCapturedAtBetween(
        String symbol,
        String expDate,
        Instant start,
        Instant end
    );
    
    List<GexProfileSnapshotEntity> findBySymbolOrderByCapturedAtAsc(String symbol);

    Optional<GexProfileSnapshotEntity> findTopBySymbolOrderByCapturedAtDesc(String symbol);

    List<GexProfileSnapshotEntity> findBySymbolAndCapturedAtAfterOrderByCapturedAtAsc(
            String symbol, Instant after);

    List<GexProfileSnapshotEntity> findBySymbolAndExpDateAndCapturedAtAfterOrderByCapturedAtAsc(
            String symbol, String expDate, Instant after);

    List<GexProfileSnapshotEntity> findBySymbolAndExpDateOrderByCapturedAtDesc(
            String symbol, String expDate, org.springframework.data.domain.Pageable pageable);

    @Query("select distinct s.symbol from GexProfileSnapshotEntity s order by s.symbol")
    List<String> findDistinctSymbols();

    @Query("select min(s.atmIv) from GexProfileSnapshotEntity s where s.symbol = :symbol and s.atmIv is not null")
    Optional<Double> findMinAtmIv(@Param("symbol") String symbol);

    @Query("select max(s.atmIv) from GexProfileSnapshotEntity s where s.symbol = :symbol and s.atmIv is not null")
    Optional<Double> findMaxAtmIv(@Param("symbol") String symbol);
}

