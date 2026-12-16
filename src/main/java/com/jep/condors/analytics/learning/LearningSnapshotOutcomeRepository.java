package com.jep.condors.analytics.learning;

import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;

public interface LearningSnapshotOutcomeRepository
        extends JpaRepository<LearningSnapshotOutcomeEntity, Long> {

    boolean existsBySnapshotId(Long snapshotId);

    boolean existsBySnapshotIdAndShadowTradeId(Long snapshotId, Long shadowTradeId);

    List<LearningSnapshotOutcomeEntity> findBySymbol(String symbol);

    List<LearningSnapshotOutcomeEntity> findByShadowTradeOutcome(String outcome);

    List<LearningSnapshotOutcomeEntity> findByUserId(long userId);

    List<LearningSnapshotOutcomeEntity> findBySymbolAndUserId(String symbol, long userId);

    List<LearningSnapshotOutcomeEntity> findByShadowTradeOutcomeAndUserId(String outcome, long userId);
}
