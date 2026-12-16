package com.jep.condors.backtest.chain;

import java.time.LocalDate;
import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;

public interface OptionChainSnapshotRepository
        extends JpaRepository<OptionChainSnapshotEntity, Long> {

    List<OptionChainSnapshotEntity> findBySymbolAndExpiration(String symbol, String expiration);

    List<OptionChainSnapshotEntity> findBySymbolAndSnapshotDateAndExpiration(
            String symbol, LocalDate snapshotDate, String expiration);

    List<OptionChainSnapshotEntity> findBySymbolAndSnapshotDate(
            String symbol, LocalDate snapshotDate);

    boolean existsBySymbolAndSnapshotDateAndExpiration(
            String symbol, LocalDate snapshotDate, String expiration);

    long countBySymbolAndSnapshotDate(String symbol, LocalDate snapshotDate);
}
