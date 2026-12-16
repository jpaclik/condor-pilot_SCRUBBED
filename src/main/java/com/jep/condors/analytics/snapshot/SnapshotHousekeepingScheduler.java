package com.jep.condors.analytics.snapshot;

import java.time.Instant;
import java.time.temporal.ChronoUnit;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Component
@RequiredArgsConstructor
@Slf4j
@ConditionalOnProperty(
        name = "condor.scheduling.enabled",
        havingValue = "true",
        matchIfMissing = true
)
public class SnapshotHousekeepingScheduler {

    private static final int ORPHAN_RETENTION_DAYS = 7;

    private final EntryCandidateSnapshotRepository snapshotRepository;

    @Scheduled(cron = "0 0 20 * * MON-FRI", zone = "America/New_York")
    public void pruneOrphanedSnapshots() {
        Instant cutoff = Instant.now().minus(ORPHAN_RETENTION_DAYS, ChronoUnit.DAYS);
        int deleted = snapshotRepository.deleteOrphansOlderThan(cutoff);
        if (deleted > 0) {
            log.info("SNAPSHOT_HOUSEKEEPING pruned {} orphaned entry_candidate_snapshot rows older than {} days",
                    deleted, ORPHAN_RETENTION_DAYS);
        }
    }
}
