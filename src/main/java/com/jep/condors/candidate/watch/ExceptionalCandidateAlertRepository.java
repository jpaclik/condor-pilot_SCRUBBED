package com.jep.condors.candidate.watch;

import java.time.Instant;
import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

@Repository
public interface ExceptionalCandidateAlertRepository
        extends JpaRepository<ExceptionalCandidateAlertEntity, Long> {

    /* =====================================================
     * Core lookups
     * ===================================================== */

    List<ExceptionalCandidateAlertEntity> findByEntryCandidateSnapshotId(
            Long entryCandidateSnapshotId
    );

    List<ExceptionalCandidateAlertEntity> findBySymbolAndStrategy(
            String symbol,
            String strategy
    );

    /* =====================================================
     * Time-based analysis
     * ===================================================== */

    List<ExceptionalCandidateAlertEntity> findByAlertedAtBetween(
            Instant start,
            Instant end
    );

    List<ExceptionalCandidateAlertEntity> findBySymbolAndAlertedAtAfter(
            String symbol,
            Instant since
    );

    /* =====================================================
     * Persistence / confidence analysis
     * ===================================================== */

    List<ExceptionalCandidateAlertEntity> findByPersistenceCountGreaterThanEqual(
            int persistenceCount
    );

    List<ExceptionalCandidateAlertEntity> findByRequiredPersistence(
            int requiredPersistence
    );
}

