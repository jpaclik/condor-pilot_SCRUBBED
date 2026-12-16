package com.jep.condors.analytics.learning.scan;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.springframework.stereotype.Service;

import com.jep.condors.analytics.outcome.StopCooldownGate;
import com.jep.condors.gex.data.GexContext;
import com.jep.condors.gex.search.GexAnalysisService;
import com.jep.condors.gex.search.MarketContext;
import com.jep.condors.gex.search.TechnicalRegimeSnapshot;
import com.jep.condors.gex.search.TechnicalSnapshotBuilder;
import com.jep.condors.versioning.CondorLogicVersions;
import com.jep.tw.shared.data.tradier.OptionChainsResponse;
import com.jep.tw.shared.service.tradier.marketdata.CachedOptionChainService;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Slf4j
@Service
@RequiredArgsConstructor
public class LearningCandidateBuilder {

    private final GexAnalysisService gexAnalysisService;
    private final CachedOptionChainService cachedOptionChainService;
    private final TechnicalSnapshotBuilder technicalSnapshotBuilder;
    private final LearningOptimizerScorer learningOptimizerScorer;
    private final StopCooldownGate stopCooldownGate;

    /*
     * runId convention:
     *   TRD-<uuid>   → trading scans
     *   LEARN-<uuid> → learning scans
     */

    private static final int EARNINGS_BLOCK_DAYS = 14;
    private static final int DIVIDEND_BLOCK_DAYS = 2;

    /**
     * Build a single learning snapshot for one symbol.
     *
     * IMPORTANT:
     * - Never short-circuit
     * - Never place trades
     * - Always evaluate every gate independently
     * - Persist even when data is missing (pre-filter population)
     */
    public Optional<LearningCandidateSnapshotEntity> buildLearningSnapshot(
            String runId,
            String symbol,
            MarketContext ctx,
            Map<String, Long> earningsMap,
            Map<String, Long> exDivsMap,
            Double ivr,
            Double spot
    ) {

        LearningCandidateSnapshotEntity snap =
                LearningCandidateSnapshotEntity.builder()
                        .runId(runId)
                        .symbol(symbol)
                        .expiration(ctx.expirationDate().toString())
                        .scannedAt(LocalDateTime.now(ZoneId.of("America/New_York")))
                        .dte((int) ctx.dte())
                        .systemVersion(CondorLogicVersions.LOGIC_VERSION)
                        .stage("PREFILTER")
                        .build();

        /* =====================================================
         * Missing data flags (capture pre-filter cases)
         * ===================================================== */

        boolean missingSpot = (spot == null || !Double.isFinite(spot));
        boolean missingIvr = (ivr == null || !Double.isFinite(ivr));

        snap.setMissingSpot(missingSpot);
        snap.setMissingIvr(missingIvr);

        if (!missingSpot) {
            snap.setUnderlyingPrice(spot);
        }
        if (!missingIvr) {
            snap.setIvr(ivr);
        }

        /* =====================================================
         * Earnings / Dividend gates
         * ===================================================== */

        Long daysToEarnings = earningsMap.get(symbol);
        boolean blockedByEarnings = isWithinDays(daysToEarnings, EARNINGS_BLOCK_DAYS);

        Long daysToDividend = exDivsMap.get(symbol);
        boolean blockedByDividend = isWithinDays(daysToDividend, DIVIDEND_BLOCK_DAYS);

        snap.setBlockedByEarnings(blockedByEarnings);
        snap.setBlockedByDividend(blockedByDividend);

        /* =====================================================
         * Technical context (best-effort)
         * ===================================================== */

        boolean missingTech = false;

        if (!missingSpot && !missingIvr) {
            try {
                TechnicalRegimeSnapshot tech = technicalSnapshotBuilder.build(
                        symbol,
                        snap.getUnderlyingPrice(),
                        snap.getIvr()
                );
                snap.setSma30VsSma200(tech.smaRegime());
                snap.setPriceVsSma200(derivePriceVsSma200(tech.underlyingPrice(), tech.sma200()));
                snap.setRsiBucket(tech.rsiBucket());
                snap.setIvrBucket(tech.ivrBucket());
            } catch (Exception ex) {
                missingTech = true;
                log.debug("Tech context unavailable for {}", symbol);
            }
        } else {
            missingTech = true;
        }

        snap.setMissingTech(missingTech);

        /* =====================================================
         * Option chain + GEX context (best-effort)
         * ===================================================== */

        boolean missingOptionChain = false;

        if (!missingSpot) {
            try {
                OptionChainsResponse chains =
                        cachedOptionChainService.getOptionChains(symbol, ctx.expirationDate().toString());

                if (chains == null || chains.getOptions() == null) {
                    missingOptionChain = true;
                } else {
                	GexContext gex = gexAnalysisService.analyze(symbol, chains, spot);

                	double totalGex = gex.signedTotalGex();
                	snap.setGexPositive(totalGex > 0);

                	String regime = totalGex > 0 ? "POSITIVE" : totalGex < 0 ? "NEGATIVE" : "NEUTRAL";
                	snap.setGexRegime(regime);

                	snap.setGexClusterCount(gex.clusterCount());

                	snap.setNearestPutWallDist(bucketWallStrength(gex.putWallConfidence()));
                	snap.setNearestCallWallDist(bucketWallStrength(gex.callWallConfidence()));                }
            } catch (Exception ex) {
                missingOptionChain = true;
                log.debug("Option chain / GEX unavailable for {}", symbol);
            }
        } else {
            missingOptionChain = true;
        }

        snap.setMissingOptionChain(missingOptionChain);

        /* =====================================================
         * Independent gate evaluation (DO NOT short-circuit)
         * ===================================================== */

        // Regime: symbol-level proxy — downtrend AND negative GEX = structural double-negative.
        // Cannot replicate the full market regime gate (needs VIX/breadth/SPY data) but this
        // captures the most hostile per-symbol condition for credit spread selling.
        boolean blockedByRegime = !missingTech && !missingOptionChain
                && "BELOW".equals(snap.getSma30VsSma200())
                && "NEGATIVE".equals(snap.getGexRegime());

        boolean blockedByCorrelation = false;
        boolean blockedByLiquidity = missingOptionChain; // no chain = not liquid enough for spreads
        boolean blockedByStopCooldown = stopCooldownGate.isSymbolBlocked(symbol);

        snap.setBlockedByRegime(blockedByRegime);
        snap.setBlockedByCorrelation(blockedByCorrelation);
        snap.setBlockedByLiquidity(blockedByLiquidity);
        snap.setBlockedByStopCooldown(blockedByStopCooldown);

        /* =====================================================
         * Score (only meaningful if we have the core inputs)
         * ===================================================== */

        double rawScore = 0.0;
        if (!missingSpot && !missingIvr) {
            rawScore = learningOptimizerScorer.score(snap);
        }
        snap.setRawOptimizerScore(rawScore);
        snap.setNormalizedScore(rawScore);

        /* =====================================================
         * Final label + rejection codes
         * ===================================================== */

        boolean eligibleAfterGates = computeEligibility(snap);
        snap.setEligibleAfterGates(eligibleAfterGates);
        snap.setRejectionCodes(buildRejectionCodes(snap));

        return Optional.of(snap);
    }

    // =====================================================
    // Eligibility and rejection codes
    // =====================================================

    private boolean computeEligibility(LearningCandidateSnapshotEntity snap) {
        // “Eligible” means: no blocks AND not missing core data.
        // You can tune core-data strictness later.
        boolean missingCore = snap.isMissingSpot() || snap.isMissingIvr();

        if (missingCore) {
            return false;
        }

        return !snap.isBlockedByEarnings()
                && !snap.isBlockedByDividend()
                && !snap.isBlockedByRegime()
                && !snap.isBlockedByCorrelation()
                && !snap.isBlockedByLiquidity()
                && !snap.isBlockedByStopCooldown();
    }

    private String buildRejectionCodes(LearningCandidateSnapshotEntity snap) {
        List<String> codes = new ArrayList<>();

        if (snap.isMissingSpot()) {
            codes.add("MISSING_SPOT");
        }
        if (snap.isMissingIvr()) {
            codes.add("MISSING_IVR");
        }
        if (snap.isMissingTech()) {
            codes.add("MISSING_TECH");
        }
        if (snap.isMissingOptionChain()) {
            codes.add("MISSING_CHAIN");
        }

        if (snap.isBlockedByEarnings()) {
            codes.add("EARNINGS");
        }
        if (snap.isBlockedByDividend()) {
            codes.add("DIVIDEND");
        }
        if (snap.isBlockedByRegime()) {
            codes.add("REGIME");
        }
        if (snap.isBlockedByCorrelation()) {
            codes.add("CORRELATION");
        }
        if (snap.isBlockedByLiquidity()) {
            codes.add("LIQUIDITY");
        }
        if (snap.isBlockedByStopCooldown()) {
            codes.add("STOP_COOLDOWN");
        }

        if (codes.isEmpty()) {
            return null;
        }

        return String.join("|", codes);
    }

    // =====================================================
    // Helpers
    // =====================================================

    private String derivePriceVsSma200(double price, double sma200) {
        if (!Double.isFinite(price) || !Double.isFinite(sma200) || sma200 <= 0) {
            return "UNKNOWN";
        }
        double diff = (price - sma200) / sma200;
        if (Math.abs(diff) < 0.005) {
            return "FLAT";
        }
        return diff > 0 ? "ABOVE" : "BELOW";
    }

    private boolean isWithinDays(Long days, int thresholdDays) {
        if (days == null) {
            return false;
        }
        return days >= 0 && days <= thresholdDays;
    }

    private String bucketWallStrength(double conf) {
        if (!Double.isFinite(conf)) {
            return "UNKNOWN";
        }
        if (conf >= 0.80) {
            return "VERY_STRONG";
        }
        if (conf >= 0.60) {
            return "STRONG";
        }
        if (conf >= 0.40) {
            return "MEDIUM";
        }
        if (conf >= 0.20) {
            return "WEAK";
        }
        return "VERY_WEAK";
    }

}
