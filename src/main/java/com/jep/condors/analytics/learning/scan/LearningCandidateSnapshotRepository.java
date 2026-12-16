package com.jep.condors.analytics.learning.scan;

import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;

public interface LearningCandidateSnapshotRepository
        extends JpaRepository<LearningCandidateSnapshotEntity, Long> {

    List<LearningCandidateSnapshotEntity> findBySymbolAndExpirationAndEligibleAfterGatesTrue(
            String symbol, String expiration);

    List<LearningCandidateSnapshotEntity> findByOutcomeLabelIsNull();
}
