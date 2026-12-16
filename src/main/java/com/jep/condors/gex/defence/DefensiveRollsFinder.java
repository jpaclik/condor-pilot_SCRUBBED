package com.jep.condors.gex.defence;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

import org.springframework.data.util.Pair;
import org.springframework.stereotype.Service;

import com.jep.condors.data.SpreadWithNumbers;
import com.jep.tw.shared.data.tradier.Option;

import lombok.extern.slf4j.Slf4j;

@Service
@Slf4j
public class DefensiveRollsFinder {

    /*
     * ================================================================
     *  DEFENSIVE ROLL TUNING PARAMETERS
     * ================================================================
     *
     * Goals:
     *  - Survival-first: reduce short-leg delta (away from tested strike)
     *  - Maintain reasonable OTM buffer
     *  - Prefer executable/liquid candidates
     *  - Avoid "no candidates" failure modes (esp. PUT-heavy books)
     */

    // Strike comparisons
    private static final double STRIKE_EPS = 1e-6;

    // Relative delta reduction requirements
    // NOTE: Hard-cutoffs can produce "no candidates" in real markets, so we keep a soft path.
    private static final double MIN_REL_DELTA_IMPROVEMENT = 0.10;   // 10%+ is acceptable
    private static final double IDEAL_REL_DELTA_IMPROVEMENT = 0.35; // 35%+ is excellent
    private static final double SUB_MIN_DELTA_SCORE_MULTIPLIER = 0.35; // keep candidate but heavily penalize

    // Liquidity heuristics (soft penalties, not hard rejections)
    private static final double SOFT_MAX_BID_ASK_PCT = 20.0;
    private static final int SOFT_MIN_OI = 50;

    // Hard sanity checks
    private static final double HARD_MIN_CREDIT = 0.05;
    private static final double HARD_MIN_MID = 0.02;

    // Scoring weights (survival-first)
    private static final double W_DELTA_REDUCTION = 0.45;
    private static final double W_DISTANCE_OTM    = 0.25;
    private static final double W_LIQUIDITY       = 0.20;
    private static final double W_CREDIT_EFF      = 0.10;

    /**
     * Rank vertical credit spreads for DEFENSIVE ROLLING ONLY.
     *
     * @param optionChain      option chain list (expected to include greeks, bid/ask, OI)
     * @param strikeLimit      the current tested short strike (the one being challenged)
     * @param underlyingPrice  current spot price
     * @param optionType       "put" or "call"
     * @param minSpreadWidth   minimum width in strikes
     * @param maxSpreadWidth   maximum width in strikes
     */
    public List<SpreadWithNumbers> rankVerticalSpreads(
            List<Option> optionChain,
            double strikeLimit,
            double underlyingPrice,
            String optionType,
            double minSpreadWidth,
            double maxSpreadWidth
    ) {
        if (optionChain == null || optionChain.isEmpty()) {
            return List.of();
        }
        if (optionType == null || optionType.isBlank()) {
            return List.of();
        }

        final String type = optionType.trim().toLowerCase();
        final boolean isCall;
        if ("call".equals(type)) {
            isCall = true;
        } else if ("put".equals(type)) {
            isCall = false;
        } else {
            log.warn("Defensive roll scorer: invalid optionType='{}' (expected 'put' or 'call')", optionType);
            return List.of();
        }

        List<Option> options = optionChain.stream()
                .filter(o -> o != null)
                .filter(o -> o.getOptionType() != null && o.getOptionType().equalsIgnoreCase(type))
                .sorted(Comparator.comparingDouble(Option::getStrike))
                .collect(Collectors.toList());

        if (options.isEmpty()) {
            return List.of();
        }

        TestedLeg tested = findTestedLeg(options, strikeLimit);
        if (tested == null) {
            log.warn("Defensive roll scorer: could not locate tested leg near strike {}", strikeLimit);
            return List.of();
        }

        double strikeStep = estimateStrikeStep(options);
        double minMove = Math.max(strikeStep, 0.01);

        // Collect candidates with per-short-strike "best long" to avoid O(n^2) blowups in huge chains.
        // However we still need to explore widths, so we'll score all valid pairs but dedup later.
        List<ScoredCandidate> candidates = new ArrayList<>();

        for (int i = 0; i < options.size(); i++) {
            Option shortLeg = options.get(i);

            // Must move AWAY from the tested strike
            if (isCall) {
                if (shortLeg.getStrike() < tested.testedStrike + minMove) {
                    continue;
                }
            } else {
                if (shortLeg.getStrike() > tested.testedStrike - minMove) {
                    continue;
                }
            }

            Double shortDeltaAbs = absDelta(shortLeg);
            if (shortDeltaAbs == null || shortDeltaAbs <= 0.0) {
                continue;
            }

            double relImprovement = (tested.testedDeltaAbs - shortDeltaAbs) / tested.testedDeltaAbs;

            // We do NOT hard-reject below MIN_REL_DELTA_IMPROVEMENT anymore (to avoid empty lists),
            // but we will penalize deltaScore heavily later.
            // Still, if candidate delta is actually WORSE, skip.
            if (relImprovement <= 0.0) {
                continue;
            }

            if (isCall) {
                for (int j = i + 1; j < options.size(); j++) {
                    Option longLeg = options.get(j);
                    if (longLeg.getStrike() <= shortLeg.getStrike() + STRIKE_EPS) {
                        continue;
                    }
                    addCandidate(
                            candidates,
                            tested,
                            shortLeg,
                            longLeg,
                            underlyingPrice,
                            type,
                            isCall,
                            minSpreadWidth,
                            maxSpreadWidth,
                            relImprovement
                    );
                }
            } else {
                for (int j = i - 1; j >= 0; j--) {
                    Option longLeg = options.get(j);
                    if (longLeg.getStrike() >= shortLeg.getStrike() - STRIKE_EPS) {
                        continue;
                    }
                    addCandidate(
                            candidates,
                            tested,
                            shortLeg,
                            longLeg,
                            underlyingPrice,
                            type,
                            isCall,
                            minSpreadWidth,
                            maxSpreadWidth,
                            relImprovement
                    );
                }
            }
        }

        if (candidates.isEmpty()) {
            return List.of();
        }

        // Sort by score desc
        candidates.sort((a, b) -> Double.compare(b.score, a.score));

        // Dedup by (shortStrike,longStrike) normalized to cents to avoid near-duplicates.
        Map<String, SpreadWithNumbers> ranked = new LinkedHashMap<>();
        for (ScoredCandidate c : candidates) {
            double sShort = c.shortStrike;
            double sLong = c.longStrike;
            String key = pairKey(sShort, sLong);
            if (!ranked.containsKey(key)) {
                c.spread.setScoreCreditAndRiskReward((float) c.score);
                ranked.put(key, c.spread);
            }
        }

        return new ArrayList<>(ranked.values());
    }

    private void addCandidate(
            List<ScoredCandidate> out,
            TestedLeg tested,
            Option shortLeg,
            Option longLeg,
            double underlyingPrice,
            String optionTypeLower,
            boolean isCall,
            double minSpreadWidth,
            double maxSpreadWidth,
            double relImprovement
    ) {
        // Width
        double width = Math.abs(shortLeg.getStrike() - longLeg.getStrike());
        if (width + STRIKE_EPS < minSpreadWidth || width - STRIKE_EPS > maxSpreadWidth) {
            return;
        }

        // Mid prices
        Double shortMid = mid(shortLeg);
        Double longMid = mid(longLeg);
        if (shortMid == null || longMid == null) {
            return;
        }
        if (shortMid < HARD_MIN_MID || longMid < HARD_MIN_MID) {
            return;
        }

        // Credit sanity (credit spread expectation)
        double credit = shortMid - longMid;
        if (credit < HARD_MIN_CREDIT) {
            return;
        }

        Double shortDeltaAbs = absDelta(shortLeg);
        if (shortDeltaAbs == null || shortDeltaAbs <= 0.0) {
            return;
        }

        // Scoring components
        double deltaScore = scoreDeltaReduction(relImprovement);
        if (relImprovement < MIN_REL_DELTA_IMPROVEMENT) {
            // Keep but strongly penalize
            deltaScore *= SUB_MIN_DELTA_SCORE_MULTIPLIER;
        }

        double distScore = scoreDistanceOtm(shortLeg.getStrike(), underlyingPrice, optionTypeLower);
        double liqScore = scoreLiquidity(shortLeg, longLeg);
        double creditEff = scoreCreditEfficiency(credit, width);

        // Penalize candidates that are already ITM (can happen during blow-through)
        double itmPenalty = 0.0;
        if (isCall && shortLeg.getStrike() < underlyingPrice) {
            itmPenalty = 0.25;
        }
        if (!isCall && shortLeg.getStrike() > underlyingPrice) {
            itmPenalty = 0.25;
        }

        double score =
                (W_DELTA_REDUCTION * deltaScore) +
                (W_DISTANCE_OTM    * distScore) +
                (W_LIQUIDITY       * liqScore) +
                (W_CREDIT_EFF      * creditEff) -
                itmPenalty;

        // Build spread (SHORT first invariant)
        SpreadWithNumbers spread = new SpreadWithNumbers(Pair.of(shortLeg, longLeg));

        // Override with mid-price credit (critical for rolls)
        spread.setSpreadFee((float) credit);
        spread.setShortDelta(shortDeltaAbs.floatValue());

        double maxLoss = (width - credit) * 100.0;
        spread.setMaxLoss((float) maxLoss);

        double rr = (credit * 100.0) / Math.max(1.0, maxLoss);
        spread.setRewardRiskRatio((float) rr);

        out.add(new ScoredCandidate(spread, score, shortLeg.getStrike(), longLeg.getStrike()));
    }

    /*
     * ================================================================
     *  HELPERS
     * ================================================================
     */

    private TestedLeg findTestedLeg(List<Option> sorted, double strike) {
        Optional<Option> exact = sorted.stream()
                .filter(o -> Math.abs(o.getStrike() - strike) < STRIKE_EPS)
                .findFirst();

        Option base = exact.orElseGet(() -> nearestStrike(sorted, strike));
        if (base == null) {
            return null;
        }

        Double d = absDelta(base);
        if (d == null || d <= 0.0) {
            Option alt = nearestWithGreeks(sorted, strike);
            if (alt == null) {
                return null;
            }
            base = alt;
            d = absDelta(base);
        }

        if (d == null || d <= 0.0) {
            return null;
        }

        return new TestedLeg(base.getStrike(), d);
    }

    private Option nearestStrike(List<Option> sorted, double strike) {
        Option best = null;
        double bestDiff = Double.MAX_VALUE;

        for (Option o : sorted) {
            double diff = Math.abs(o.getStrike() - strike);
            if (diff < bestDiff) {
                bestDiff = diff;
                best = o;
            }
        }
        return best;
    }

    private Option nearestWithGreeks(List<Option> sorted, double strike) {
        Option best = null;
        double bestDiff = Double.MAX_VALUE;

        for (Option o : sorted) {
            Double d = absDelta(o);
            if (d == null || d <= 0.0) {
                continue;
            }
            double diff = Math.abs(o.getStrike() - strike);
            if (diff < bestDiff) {
                bestDiff = diff;
                best = o;
            }
        }
        return best;
    }

    private double estimateStrikeStep(List<Option> sorted) {
        double min = Double.MAX_VALUE;
        for (int i = 1; i < sorted.size(); i++) {
            double d = Math.abs(sorted.get(i).getStrike() - sorted.get(i - 1).getStrike());
            if (d > 0.0 && d < min) {
                min = d;
            }
        }
        return min == Double.MAX_VALUE ? 1.0 : min;
    }

    private Double absDelta(Option o) {
        if (o == null || o.getGreeks() == null) {
            return null;
        }
        return (double) Math.abs(o.getGreeks().getDelta());
    }

    private Double mid(Option o) {
        if (o == null) {
            return null;
        }
        double bid = o.getBid();
        double ask = o.getAsk();
        if (bid <= 0.0 || ask <= 0.0) {
            return null;
        }
        return (bid + ask) / 2.0;
    }

    private double scoreDeltaReduction(double relImprovement) {
        // relImprovement is already (tested - candidate)/tested
        return clamp01(relImprovement / IDEAL_REL_DELTA_IMPROVEMENT);
    }

    private double scoreDistanceOtm(double strike, double underlying, String typeLower) {
        if (underlying <= 0.0) {
            return 0.0;
        }
        double pct;
        if ("call".equals(typeLower)) {
            pct = ((strike - underlying) / underlying) * 100.0;
        } else {
            pct = ((underlying - strike) / underlying) * 100.0;
        }
        return clamp01(pct / 10.0);
    }

    private double scoreCreditEfficiency(double credit, double width) {
        if (width <= 0.0) {
            return 0.0;
        }
        return clamp01((credit / width) / 0.10);
    }

    private double scoreLiquidity(Option shortLeg, Option longLeg) {
        double baPct = Math.max(bidAskPct(shortLeg), bidAskPct(longLeg));
        double baScore = 1.0 - clamp01(baPct / SOFT_MAX_BID_ASK_PCT);

        int oiMin = Math.min(openInterest(shortLeg), openInterest(longLeg));
        double oiScore = oiMin <= 0 ? 0.5 : clamp01((double) oiMin / SOFT_MIN_OI);

        return (0.65 * baScore) + (0.35 * oiScore);
    }

    private double bidAskPct(Option o) {
        Double m = mid(o);
        if (m == null || m <= 0.0) {
            return 100.0;
        }
        return ((o.getAsk() - o.getBid()) / m) * 100.0;
    }

    private int openInterest(Option o) {
        try {
            return Math.max(0, o.getOpenInterest());
        } catch (Exception e) {
            return 0;
        }
    }

    private double clamp01(double v) {
        if (v < 0.0) {
            return 0.0;
        }
        if (v > 1.0) {
            return 1.0;
        }
        return v;
    }

    // Quantize to cents so 700/720 == 700.00/720.00 consistently.
    private static String pairKey(double s1, double s2) {
        double lo = Math.min(s1, s2);
        double hi = Math.max(s1, s2);
        long loC = Math.round(lo * 100.0);
        long hiC = Math.round(hi * 100.0);
        return loC + ":" + hiC;
    }

    private static class TestedLeg {
        private final double testedStrike;
        private final double testedDeltaAbs;

        private TestedLeg(double testedStrike, double testedDeltaAbs) {
            this.testedStrike = testedStrike;
            this.testedDeltaAbs = testedDeltaAbs;
        }
    }

    private static class ScoredCandidate {
        private final SpreadWithNumbers spread;
        private final double score;
        private final double shortStrike;
        private final double longStrike;

        private ScoredCandidate(SpreadWithNumbers spread, double score, double shortStrike, double longStrike) {
            this.spread = spread;
            this.score = score;
            this.shortStrike = shortStrike;
            this.longStrike = longStrike;
        }
    }
}