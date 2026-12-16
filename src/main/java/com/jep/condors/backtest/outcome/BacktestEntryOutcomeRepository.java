package com.jep.condors.backtest.outcome;

import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;

public interface BacktestEntryOutcomeRepository extends JpaRepository<BacktestEntryOutcomeEntity, Long> {

    boolean existsByExpirationAndOutcomeVersionAndParamsVersion(
            String expiration, String outcomeVersion, String paramsVersion);

    List<BacktestEntryOutcomeEntity> findByExpirationAndParamsVersion(String expiration, String paramsVersion);

    long countByExpirationAndParamsVersion(String expiration, String paramsVersion);

    // kept for backward-compatible count endpoint
    long countByExpiration(String expiration);
}
