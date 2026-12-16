package com.jep.condors.analytics.learning.scan;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.stream.Collectors;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.jep.condors.analytics.outcome.PositionOutcomeEntity;
import com.jep.condors.analytics.outcome.PositionOutcomeRepository;
import com.jep.condors.analytics.snapshot.EntryCandidateSnapshotEntity;
import com.jep.condors.analytics.snapshot.EntryCandidateSnapshotRepository;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * Enriches LearningCandidateSnapshotEntity records with outcome labels once
 * the option expiration has passed.
 *
 * Labels:
 *   TRADED_WIN  — a position was opened on this symbol/expiration and closed profitably
 *   TRADED_LOSS — a position was opened and closed at a loss
 *   NOT_TRADED  — expiration passed with no matching position opened
 *
 * Runs on all unlinked records (outcomeLabel IS NULL), enabling backfill of
 * historical snapshots on first deployment.
 */
@Service
@Slf4j
@RequiredArgsConstructor
public class LearningCandidateOutcomeLinker {

    private final LearningCandidateSnapshotRepository snapshotRepository;
    private final EntryCandidateSnapshotRepository entryRepository;
    private final PositionOutcomeRepository outcomeRepository;

    @Transactional
    public void linkOutcomes(long userId) {

        LocalDate today = LocalDate.now();

        List<LearningCandidateSnapshotEntity> unlinked =
                snapshotRepository.findByOutcomeLabelIsNull();

        if (unlinked.isEmpty()) {
            log.debug("LearningCandidateOutcomeLinker: no unlinked snapshots");
            return;
        }

        int traded = 0;
        int notTraded = 0;
        int skipped = 0;

        for (LearningCandidateSnapshotEntity snap : unlinked) {

            LocalDate expDate;
            try {
                expDate = LocalDate.parse(snap.getExpiration());
            } catch (Exception e) {
                log.warn("Outcome linker: unparseable expiration '{}' id={}",
                        snap.getExpiration(), snap.getId());
                continue;
            }

            // Don't label until expiration has fully passed — position may still be open
            if (!expDate.isBefore(today)) {
                skipped++;
                continue;
            }

            // Was a position opened for this symbol + expiration?
            List<EntryCandidateSnapshotEntity> entries =
                    entryRepository.findBySymbolAndExpirationAndPositionIdIsNotNullAndUserId(
                            snap.getSymbol(), expDate, userId);

            if (!entries.isEmpty()) {

                Long positionId = entries.get(0).getPositionId();
                Optional<PositionOutcomeEntity> outcome =
                        outcomeRepository.findByPositionId(positionId);

                if (outcome.isEmpty()) {
                    // Position opened but outcome not yet recorded — still active or closing
                    skipped++;
                    continue;
                }

                double plPct = outcome.get().getRealizedPlPercent();
                snap.setOutcomeLabel(plPct > 0 ? "TRADED_WIN" : "TRADED_LOSS");
                snap.setLinkedPositionId(positionId);
                snap.setRealizedPlPercent(plPct);
                traded++;

            } else {

                snap.setOutcomeLabel("NOT_TRADED");
                notTraded++;
            }

            snap.setOutcomeLinkedAt(LocalDateTime.now());
        }

        List<LearningCandidateSnapshotEntity> toSave = unlinked.stream()
                .filter(s -> s.getOutcomeLabel() != null)
                .collect(Collectors.toList());

        snapshotRepository.saveAll(toSave);

        log.info("LearningCandidateOutcomeLinker: traded={} (of which saved) notTraded={} skipped={} total_saved={}",
                traded, notTraded, skipped, toSave.size());
    }
}
