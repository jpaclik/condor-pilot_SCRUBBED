package com.jep.condors.backtest.entry;

import java.time.LocalDate;
import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;

public interface BacktestEntryCandidateRepository extends JpaRepository<BacktestEntryCandidateEntity, Long> {
    boolean existsByReplayDateAndExpirationAndParamsVersion(LocalDate replayDate, String expiration, String paramsVersion);
    long countByReplayDateAndExpiration(LocalDate replayDate, String expiration);
    List<BacktestEntryCandidateEntity> findByReplayDateAndExpiration(LocalDate replayDate, String expiration);
    List<BacktestEntryCandidateEntity> findByExpirationAndParamsVersion(String expiration, String paramsVersion);
    List<BacktestEntryCandidateEntity> findBySymbolAndExpiration(String symbol, String expiration);
}
