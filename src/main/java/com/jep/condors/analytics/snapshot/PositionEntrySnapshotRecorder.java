package com.jep.condors.analytics.snapshot;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Service
@Slf4j
@RequiredArgsConstructor
public class PositionEntrySnapshotRecorder {

    private final PositionTechSnapshotRepository techRepo;
    private final PositionGexSnapshotRepository gexRepo;

    /**
     * Persist immutable entry-time snapshots.
     * Safe to call multiple times.
     */
    @Transactional
    public void recordOnOpen(
            long positionId,
            PositionTechSnapshotEntity tech,
            PositionGexSnapshotEntity gex
    ) {

        // ------------------------------------------------------------
        // Technical snapshot
        // ------------------------------------------------------------
        if (!techRepo.existsById(positionId)) {
        	tech.setPositionId(positionId);
            techRepo.save(tech);
        }

        // ------------------------------------------------------------
        // GEX snapshot
        // ------------------------------------------------------------
        if (!gexRepo.existsById(positionId)) {
        	gex.setPositionId(positionId);
            gexRepo.save(gex);
        }
        log.debug("Recorded entry snapshots for positionId={}", positionId);
    }
}
