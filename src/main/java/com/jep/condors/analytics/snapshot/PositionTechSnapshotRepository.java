package com.jep.condors.analytics.snapshot;

import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

@Repository
public interface PositionTechSnapshotRepository
        extends JpaRepository<PositionTechSnapshotEntity, Long> {

    /**
     * Exactly one tech snapshot exists per position.
     * Represents entry-time technical context.
     */
    Optional<PositionTechSnapshotEntity> findByPositionId(Long positionId);
}
