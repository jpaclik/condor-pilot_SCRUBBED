package com.jep.condors.analytics.learning;

import java.time.ZoneId;
import java.util.Comparator;
import java.util.List;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.jep.condors.analytics.learning.scan.LearningCandidateSnapshotEntity;
import com.jep.condors.analytics.learning.scan.LearningCandidateSnapshotRepository;
import com.jep.condors.analytics.shadow.ShadowTradeEntity;
import com.jep.condors.analytics.shadow.ShadowTradeRepository;
import com.jep.condors.analytics.shadow.ShadowTradeState;
import com.jep.condors.analytics.snapshot.EntryCandidateSnapshotEntity;
import com.jep.condors.analytics.snapshot.EntryCandidateSnapshotRepository;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Slf4j
@Service
@RequiredArgsConstructor
public class LearningDatasetLinkerService {

    private final ShadowTradeRepository shadowTradeRepo;
    private final LearningCandidateSnapshotRepository snapshotRepo;
    private final LearningSnapshotOutcomeRepository outcomeRepo;
    private final EntryCandidateSnapshotRepository entrySnapshotRepo;

    @Transactional
    public int linkResolvedShadowTrades(long userId) {
        List<ShadowTradeEntity> allResolved = shadowTradeRepo.findByStateAndUserId(ShadowTradeState.RESOLVED, userId);
        int newCount = 0;

        for (ShadowTradeEntity st : allResolved) {
            String expirationStr = st.getExpiration().toString();

            List<LearningCandidateSnapshotEntity> snapshots =
                    snapshotRepo.findBySymbolAndExpirationAndEligibleAfterGatesTrue(st.getSymbol(), expirationStr);

            ZoneId ET = ZoneId.of("America/New_York");
            LearningCandidateSnapshotEntity snap = snapshots.stream()
                    .filter(s -> !s.getScannedAt().atZone(ET).toInstant().isAfter(st.getAlertedAt()))
                    .min(Comparator.comparing(LearningCandidateSnapshotEntity::getScannedAt))
                    .orElse(null);

            if (snap == null) {
                continue;
            }

            if (outcomeRepo.existsBySnapshotId(snap.getId())) {
                continue; // snapshot already claimed by an earlier shadow trade
            }

            String tradingWindow = null;
            if (st.getEntryCandidateSnapshotId() != null) {
                tradingWindow = entrySnapshotRepo.findById(st.getEntryCandidateSnapshotId())
                        .map(EntryCandidateSnapshotEntity::getTradingWindow)
                        .orElse(null);
            }

            LearningSnapshotOutcomeEntity outcome = LearningSnapshotOutcomeEntity.builder()
                    .userId(userId)
                    .snapshotId(snap.getId())
                    .shadowTradeId(st.getId())
                    .symbol(st.getSymbol())
                    .expiration(expirationStr)
                    .strategy(st.getStrategy())
                    .scannedAt(snap.getScannedAt())
                    .alertedAt(st.getAlertedAt())
                    .resolvedAt(st.getResolvedAt())
                    .dte(snap.getDte())
                    .tradingWindow(tradingWindow)
                    .ivrBucket(snap.getIvrBucket())
                    .gexRegime(snap.getGexRegime())
                    .sma30VsSma200(snap.getSma30VsSma200())
                    .priceVsSma200(snap.getPriceVsSma200())
                    .rsiBucket(snap.getRsiBucket())
                    .rawOptimizerScore(snap.getRawOptimizerScore())
                    .normalizedScore(snap.getNormalizedScore())
                    .shadowTradeOutcome(st.getOutcome() != null ? st.getOutcome().name() : null)
                    .finalPnlPct(st.getFinalPnlPct())
                    .maxProfitPct(st.getMaxProfitPct())
                    .maxDrawdownPct(st.getMaxDrawdownPct())
                    .wouldHaveHitProfitTarget(st.getWouldHaveHitProfitTarget())
                    .wouldHaveHitStopLoss(st.getWouldHaveHitStopLoss())
                    .wouldHaveRequiredRoll(st.getWouldHaveRequiredRoll())
                    .build();

            outcomeRepo.save(outcome);
            newCount++;
        }

        log.info("LEARNING_LINKER linked={} total={}", newCount, allResolved.size());
        return newCount;
    }
}
