package com.jep.condors.analytics.learning.scan;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import com.jep.condors.analytics.outcome.StopCooldownGate;
import com.jep.condors.candidate.watch.WatcherGuards;
import com.jep.tw.shared.data.AccountContext;
import com.jep.condors.gex.search.MarketContext;
import com.jep.condors.gex.search.MarketContextBuilder;
import com.jep.condors.service.CompanyCalendarHelper;
import com.jep.condors.service.CompanyDividendsHelper;
import com.jep.condors.service.WatchlistService;
import com.jep.tw.shared.data.tradier.expirations.ExpirationsHelper;
import com.jep.tw.shared.service.tasty.GetMarketMetrics;
import com.jep.tw.shared.service.tradier.marketdata.GetQuotes;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Slf4j
@Service
@RequiredArgsConstructor
public class ScanCandidatesForLearningService {

    private final WatchlistService watchlistService;
    private final SecondaryLearningWatchlist secondaryWatchlist;
    private final LearningCandidateBuilder candidateBuilder;
    private final StopCooldownGate stopCooldownGate;
    private final LearningCandidateSnapshotRepository snapshotRepository;
    private final MarketContextBuilder marketContextBuilder;
    private final WatcherGuards watcherGuards;
    private final CompanyCalendarHelper companyCalendarHelper;
    private final CompanyDividendsHelper companyDividendsHelper;
    private final GetQuotes getQuotes;
    private final GetMarketMetrics getMarketMetrics;
    @Value("${learning.snapshot.capturePrefilter:true}")
    private boolean capturePrefilter;

    @Value("${learning.snapshot.batchSize:50}")
    private int batchSize;

    public void scan() {

        if (!capturePrefilter) {
            log.info("Learning scan skipped: learning.snapshot.capturePrefilter=false");
            return;
        }

        String runId = "LEARN-" + UUID.randomUUID();

        // 1) Build combined universe
        Set<String> symbols = new LinkedHashSet<>();
        symbols.addAll(watchlistService.getWatchlist(0L, "DEFAULT"));
        symbols.addAll(secondaryWatchlist.getSecondaryLearningSymbols());

        List<String> orderedSymbols = new ArrayList<>(symbols);

        log.info("Learning scan started runId={} symbols={}", runId, symbols.size());

        // Summary tracking
        int savedCount = 0;
        int missingSpotCount = 0;
        int missingIvrCount = 0;
        int missingChainCount = 0;
        int earningsBlockedCount = 0;
        int dividendBlockedCount = 0;
        int eligibleCount = 0;
        double totalScore = 0.0;

        Map<String, Integer> ivrBuckets = new HashMap<>();
        Map<String, Integer> gexRegimes = new HashMap<>();

        // 2) Shared market context — use the same expiration the active entry window is targeting
        LocalDate expDate = watcherGuards.getCurrentExpirationDate();
        if (expDate == null) {
            expDate = ExpirationsHelper.findClosestMonthlyExpiration(40);
        }
        MarketContext ctx = marketContextBuilder.build(expDate.toString());
        log.info("Learning scan expiration={} dte={}", expDate, ctx.dte());

        stopCooldownGate.refresh(AccountContext.PAPER.userId());

        Map<String, Long> earningsMap = companyCalendarHelper.getDaysToEarnings(orderedSymbols);
        Map<String, Long> exDivsMap = companyDividendsHelper.getDaysToExDividend(orderedSymbols);

        Map<String, Double> spotBySymbol = new HashMap<>();
        Map<String, Double> ivrBySymbol = new HashMap<>();

        // 3) Prefetch spot + IVR best-effort (but do NOT skip if missing)
        for (String symbol : orderedSymbols) {

            try {
                var quote = getQuotes.getSingleQuote(symbol);
                if (quote != null) {
                    spotBySymbol.put(symbol, (double) quote.getLast());
                }
            } catch (Exception ex) {
                log.debug("No quote for {}", symbol);
            }

            try {
                var metrics = getMarketMetrics.getMarketMetrics(symbol);
                if (metrics != null
                        && metrics.getData() != null
                        && metrics.getData().getItems() != null
                        && !metrics.getData().getItems().isEmpty()) {

                    double ivrRaw = metrics.getData()
                            .getItems()
                            .get(0)
                            .getImpliedVolatilityIndexRank();

                    // Normalize to 0–100 scale consistently
                    if (ivrRaw <= 1.5) {
                        ivrRaw = ivrRaw * 100.0;
                    }

                    ivrBySymbol.put(symbol, ivrRaw);
                }
            } catch (Exception ex) {
                log.debug("No IVR for {}", symbol);
            }
        }

        // 4) Build all snapshots in-memory first so we can normalize scores across the run
        List<LearningCandidateSnapshotEntity> allSnaps = new ArrayList<>(orderedSymbols.size());

        for (String symbol : orderedSymbols) {
            try {
                Double spot = spotBySymbol.get(symbol);
                Double ivr = ivrBySymbol.get(symbol);

                var opt = candidateBuilder.buildLearningSnapshot(
                        runId,
                        symbol,
                        ctx,
                        earningsMap,
                        exDivsMap,
                        ivr,
                        spot
                );

                if (opt.isPresent()) {
                    LearningCandidateSnapshotEntity snap = opt.get();
                    allSnaps.add(snap);

                    if (snap.isMissingSpot())        missingSpotCount++;
                    if (snap.isMissingIvr())         missingIvrCount++;
                    if (snap.isMissingOptionChain()) missingChainCount++;
                    if (snap.isBlockedByEarnings())  earningsBlockedCount++;
                    if (snap.isBlockedByDividend())  dividendBlockedCount++;
                    if (snap.isEligibleAfterGates()) eligibleCount++;

                    totalScore += snap.getRawOptimizerScore();

                    ivrBuckets.merge(
                            snap.getIvrBucket() == null ? "NULL" : snap.getIvrBucket(),
                            1, Integer::sum);
                    gexRegimes.merge(
                            snap.getGexRegime() == null ? "NULL" : snap.getGexRegime(),
                            1, Integer::sum);
                }

            } catch (Exception ex) {
                log.warn("Learning scan failed for {}: {}", symbol, ex.getMessage());
            }
        }

        // 5) Normalize scores across the run (min-max over eligible snapshots with rawScore > 0)
        normalizeScores(allSnaps);

        // 6) Batch persist
        List<LearningCandidateSnapshotEntity> batch = new ArrayList<>(batchSize);
        for (LearningCandidateSnapshotEntity snap : allSnaps) {
            batch.add(snap);
            if (batch.size() >= batchSize) {
                snapshotRepository.saveAll(batch);
                savedCount += batch.size();
                batch.clear();
            }
        }
        if (!batch.isEmpty()) {
            snapshotRepository.saveAll(batch);
            savedCount += batch.size();
        }

        double avgScore = savedCount == 0 ? 0.0 : totalScore / savedCount;

        double pct = savedCount == 0 ? 0.0 : 100.0 / savedCount;
        log.info("""
        Learning scan summary runId={}
          symbolsInUniverse={}
          snapshotsSaved={}
          eligibleAfterGates={} ({}%)
          missingSpot={} ({}%)
          missingIvr={} ({}%)
          missingOptionChain={} ({}%)
          earningsBlocked={} ({}%)
          dividendBlocked={} ({}%)
          avgRawScore={}
          ivrBuckets={}
          gexRegimes={}
        """,
                runId,
                symbols.size(),
                savedCount,
                eligibleCount,     String.format("%.1f", eligibleCount * pct),
                missingSpotCount,  String.format("%.1f", missingSpotCount * pct),
                missingIvrCount,   String.format("%.1f", missingIvrCount * pct),
                missingChainCount, String.format("%.1f", missingChainCount * pct),
                earningsBlockedCount, String.format("%.1f", earningsBlockedCount * pct),
                dividendBlockedCount, String.format("%.1f", dividendBlockedCount * pct),
                String.format("%.3f", avgScore),
                ivrBuckets,
                gexRegimes
        );
    }

    /**
     * Min-max normalizes rawOptimizerScore across the run and writes the result
     * into normalizedScore. Snapshots with rawScore == 0 (missing data) are left at 0.
     * If all eligible scores are identical, normalizedScore equals rawScore.
     */
    private void normalizeScores(List<LearningCandidateSnapshotEntity> snaps) {

        double min = Double.MAX_VALUE;
        double max = Double.MIN_VALUE;

        for (LearningCandidateSnapshotEntity snap : snaps) {
            double s = snap.getRawOptimizerScore();
            if (s <= 0.0) continue;
            if (s < min) min = s;
            if (s > max) max = s;
        }

        double range = max - min;

        for (LearningCandidateSnapshotEntity snap : snaps) {
            double s = snap.getRawOptimizerScore();
            if (s <= 0.0) {
                snap.setNormalizedScore(0.0);
            } else if (range < 1e-9) {
                snap.setNormalizedScore(s);
            } else {
                snap.setNormalizedScore((s - min) / range);
            }
        }
    }
}
