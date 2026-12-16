package com.jep.condors.analytics.snapshot;

import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

@Repository
public interface PositionGexSnapshotRepository
        extends JpaRepository<PositionGexSnapshotEntity, Long> {

    /**
     * Exactly one GEX snapshot exists per position.
     * Represents entry-time GEX context.
     */
    Optional<PositionGexSnapshotEntity> findByPositionId(Long positionId);
}
