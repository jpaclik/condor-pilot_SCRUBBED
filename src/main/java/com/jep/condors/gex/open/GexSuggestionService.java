package com.jep.condors.gex.open;

import java.util.ArrayList;
import java.util.List;

import org.springframework.stereotype.Service;

import com.jep.condors.data.ScoredSpread;
import com.jep.condors.gex.open.SpreadTypeDecider.SpreadDecision;

import lombok.extern.slf4j.Slf4j;

@Service
@Slf4j
public class GexSuggestionService {

    public List<ScoredSpread> rankVerticalCandidatesWithPlacementMode(
            List<ScoredSpread> rows,
            double spot,
            long dte,
            double ivRank,
            SpreadDecision decision,
            double sideWallConfidence,
            Double wallStrike,
            PlacementModeDecision placementDecision
    ) {

    	if (rows == null || rows.isEmpty() || placementDecision == null) {
    	    return List.of();
    	}

    	boolean unanchored = placementDecision.mode() == PlacementMode.UNANCHORED;
    	if (!unanchored && wallStrike == null) {
    	    return List.of();
    	}
    	
        boolean isPut = decision == SpreadDecision.PUT_VERTICAL;
        boolean isCall = decision == SpreadDecision.CALL_VERTICAL;

        if (!isPut && !isCall) {
            return List.of();
        }

        int before = rows.size();

        List<ScoredSpread> sideFiltered = rows.stream()
                .filter(spread -> spread != null)
                .filter(spread -> {
                    boolean spreadIsCall = spread.isCall();
                    return isPut ? !spreadIsCall : spreadIsCall;
                })
                .toList();

        if (sideFiltered.isEmpty()) {
            log.debug("PLACEMENT_SIDE_FILTER_EMPTY decision={} before={}", decision, before);
            return List.of();
        }

        double expectedMove = computeExpectedMove(spot, ivRank, dte);
        if (expectedMove <= 0.0) {
            log.debug(
                    "PLACEMENT_ABORT expectedMove invalid symbol={} spot={} ivRank={} dte={} expectedMove={}",
                    sideFiltered.get(0).getSymbol(),
                    spot,
                    ivRank,
                    dte,
                    expectedMove
            );
            return List.of();
        }

        List<ScoredSpread> eligible = new ArrayList<>();

        for (ScoredSpread spread : sideFiltered) {

            double shortStrike = spread.getShortStrike();
            double economicScore = safe01(spread.getScoreComposite());
            double absDelta = Math.abs(spread.getShortDelta());

            ContainmentMetrics containment;
            double distEm;

            if (placementDecision.mode() == PlacementMode.UNANCHORED) {

                containment = new ContainmentMetrics(Double.NaN, expectedMove, 0.0, 0.5);
                distEm = 0.0; // neutral

            } else {

                containment = containment(
                        isPut,
                        shortStrike,
                        wallStrike,
                        expectedMove
                );

                distEm = containment.distEm();
            }
            
            double rawDistance = (placementDecision.mode() == PlacementMode.UNANCHORED)
                    ? Double.NaN
                    : (isPut
                        ? (wallStrike - shortStrike)
                        : (shortStrike - wallStrike));
            
            log.debug(
                    "PLACEMENT_GEOMETRY symbol={} decision={} shortStrike={} wallStrike={} expectedMove={} rawDistance={} distEm={}",
                    spread.getSymbol(),
                    decision,
                    shortStrike,
                    wallStrike,
                    fmt(expectedMove),
                    fmt(rawDistance),
                    fmt(distEm)
            );

            boolean structurallyValid;

            if (placementDecision.mode() == PlacementMode.UNANCHORED) {

                // No wall-based rejection, but hard delta cap — without structural backing, >0.30 is too aggressive
                structurallyValid = absDelta <= 0.30;

            } else {

                structurallyValid = isPut
                        ? shortStrike <= wallStrike
                        : shortStrike >= wallStrike;
            }

            if (!structurallyValid) {
                if (placementDecision.mode() == PlacementMode.UNANCHORED) {
                    log.debug(
                            "PLACEMENT_REJECT reason=DELTA_TOO_HIGH_UNANCHORED symbol={} decision={} strike={} absDelta={}",
                            spread.getSymbol(),
                            decision,
                            shortStrike,
                            fmt(absDelta)
                    );
                } else {
                    log.debug(
                            "PLACEMENT_REJECT reason=WRONG_SIDE_OF_WALL symbol={} decision={} strike={} wallStrike={}",
                            spread.getSymbol(),
                            decision,
                            shortStrike,
                            wallStrike
                    );
                }
                continue;
            }
            
            /*
             * Curve-first scoring (NO hard mode gating)
             */
            double containmentScore;

            if (placementDecision.mode() == PlacementMode.UNANCHORED) {
                containmentScore = 0.0; // no wall = no containment contribution
            } else {
                containmentScore = containment.containmentScore();
            }     
            
            double distanceFitScore;

            if (placementDecision.mode() == PlacementMode.UNANCHORED) {

                // OTM quality: bell curve centred at 10% — penalises both too-close (<5%) and too-far (>20%)
                double otmPct = spread.getOtmPercent();

                if (!Double.isFinite(otmPct) || otmPct <= 0.0) {
                    distanceFitScore = 0.0;
                } else {
                    distanceFitScore = clamp01(1.0 - Math.abs(otmPct - 0.10) / 0.10);
                }

            } else {

                distanceFitScore = distanceFitScore(placementDecision.mode(), distEm);
            }
            
            double deltaHarmonyScore = deltaHarmony(placementDecision.mode(), absDelta);
            log.debug(
                    "DELTA_HARMONY mode={} strike={} absDelta={} deltaScore={}",
                    placementDecision.mode(),
                    spread.getShortStrike(),
                    fmt(absDelta),
                    fmt(deltaHarmonyScore)
            );
            double wallConfScore = placementDecision.mode() == PlacementMode.UNANCHORED
                    ? 0.0
                    : safe01(sideWallConfidence);
            
            // Long leg protection: reward meaningful hedge delta (target ≥ 0.12)
            double longLegQuality = 0.0;
            if (spread.getLongLeg() != null && spread.getLongLeg().getGreeks() != null) {
                double longDeltaAbs = Math.abs(spread.getLongLeg().getGreeks().getDelta());
                longLegQuality = clamp01(longDeltaAbs / 0.12);
            }

            // Credit efficiency: credit / width, reward ≥ 15% of width collected
            double creditEfficiency = 0.0;
            double spreadWidth = computeWidth(spread);
            if (spreadWidth > 0.0) {
                double creditPerWidth = spread.getSpreadFee() / spreadWidth;
                creditEfficiency = clamp01((creditPerWidth - 0.08) / (0.25 - 0.08));
            }

            double policyScore;

            if (placementDecision.mode() == PlacementMode.UNANCHORED) {

                policyScore =
                        0.25 * distanceFitScore +   // OTM quality (bell curve at 10%)
                        0.20 * longLegQuality +      // long leg protection
                        0.20 * creditEfficiency +    // credit / width efficiency
                        0.25 * economicScore +       // greek-based composite
                        0.10 * deltaHarmonyScore;    // delta proximity (tie-breaker)

            } else {

                policyScore =
                        0.40 * distanceFitScore +
                        0.25 * containmentScore +
                        0.15 * wallConfScore +
                        0.10 * economicScore +
                        0.10 * deltaHarmonyScore;
            }
            
            policyScore *= lowQualityPenalty(spread, economicScore, distEm);
            policyScore = clamp01(policyScore);

            /*
             * Only reject truly bad candidates (not just slightly off)
             */
            if (policyScore < 0.05) {
                log.debug(
                        "PLACEMENT_REJECT reason=LOW_SCORE symbol={} strike={} distEm={} score={}",
                        spread.getSymbol(),
                        shortStrike,
                        fmt(distEm),
                        fmt(policyScore)
                );
                continue;
            }

            // Wall-proximity alignment: how close is the short strike to the dominant GEX wall,
            // discounted by how much buffer the spot price has above (put) or below (call) the wall.
            // Buffer is normalised by expected move so a $9 gap on a high-priced stock earns
            // proportionate credit rather than being penalised by a fixed 5% price threshold.
            double shortLegAlignment;
            if (placementDecision.mode() != PlacementMode.UNANCHORED
                    && Double.isFinite(wallStrike)
                    && expectedMove > 0.0) {
                double distToWall = Math.abs(shortStrike - wallStrike);
                double legScore = clamp01(1.0 - distToWall / (2.0 * expectedMove));
                // Full credit when spot is ≥0.3 EM above (put) or below (call) the wall.
                double spotBufferAbs = isPut ? (spot - wallStrike) : (wallStrike - spot);
                double bufferFactor = clamp01(spotBufferAbs / (0.30 * expectedMove));
                shortLegAlignment = clamp01(legScore * bufferFactor);
            } else {
                shortLegAlignment = 0.0;
            }

            spread.setShortLegAbsGex(Math.abs(distEm));
            spread.setShortLegGexScore(shortLegAlignment);

            spread.setPlacementMode(placementDecision.mode());
            spread.setPolicyScore(policyScore);
            spread.setContainmentDistEm(distEm);
            spread.setContainmentScore(containmentScore);
            spread.setWallStrike(containment.wallStrike());
            spread.setExpectedMove(containment.expectedMove());
            spread.setSideWallConfidence(sideWallConfidence);

            log.debug(
                    "PLACEMENT_DEBUG mode={} decision={} strike={} isCall={} wallStrike={} expectedMove={} distEm={} containmentScore={} distFit={} econ={} deltaHarmony={} policyScore={} wallConf={}",
                    placementDecision.mode(),
                    decision,
                    spread.getShortStrike(),
                    spread.isCall(),
                    spread.getWallStrike(),
                    spread.getExpectedMove(),
                    spread.getContainmentDistEm(),
                    spread.getContainmentScore(),
                    fmt(distanceFitScore),
                    fmt(economicScore),
                    fmt(deltaHarmonyScore),
                    fmt(spread.getPolicyScore()),
                    fmt(spread.getSideWallConfidence())
            );

            eligible.add(spread);
        }

        eligible.sort((left, right) -> Double.compare(
                right.getPolicyScore() == null ? 0.0 : right.getPolicyScore(),
                left.getPolicyScore() == null ? 0.0 : left.getPolicyScore()
        ));

        if (!eligible.isEmpty()) {
            ScoredSpread best = eligible.get(0);

            log.debug(
                    "PLACEMENT_SUMMARY symbol={} decision={} bestStrike={} bestDistEm={} bestScore={} mode={}",
                    best.getShortLeg() != null ? best.getShortLeg().getSymbol() : "unknown",
                    decision,
                    best.getShortStrike(),
                    fmt(best.getContainmentDistEm()),
                    fmt(best.getPolicyScore()),
                    best.getPlacementMode()
            );
        }

        return eligible;
    }

    private ContainmentMetrics containment(
            boolean isPut,
            double shortStrike,
            double wallStrike,
            double expectedMove
    ) {

        if (!Double.isFinite(expectedMove) || expectedMove <= 0.0) {
            return new ContainmentMetrics(wallStrike, expectedMove, 0.0, 0.0);
        }

        double distEm = isPut
                ? (wallStrike - shortStrike) / expectedMove
                : (shortStrike - wallStrike) / expectedMove;

        double score;

        if (!Double.isFinite(distEm)) {
            score = 0.0;
        } else if (distEm <= 0.0) {
            score = 0.0;
        } else if (distEm >= 2.0) {
            score = 1.0;
        } else {
            score = distEm / 2.0;
        }

        return new ContainmentMetrics(
                wallStrike,
                expectedMove,
                distEm,
                score
        );
    }

    private double distanceFitScore(PlacementMode mode, double distEm) {

        if (!Double.isFinite(distEm)) {
            return 0.0;
        }

        double target;
        double width;

        if (mode == PlacementMode.MEAN_REVERSION) {
            target = 0.25;
            width = 0.45;

        } else if (mode == PlacementMode.BUFFERED) {
            target = 0.85;
            width = 0.65;

        } else if (mode == PlacementMode.UNANCHORED) {

            // Flat preference: distance to wall should NOT dominate
            // Return a weak, broad score instead of a peaked curve

            if (distEm <= 0.0) {
                return 0.0;
            }

            // Soft linear ramp, capped
            return clamp01(distEm / 1.5);

        } else {
            return 0.0;
        }

        // Linear bell curve centered on target, drops to 0 at ±width
        double distFromTarget = Math.abs(distEm - target);
        if (distFromTarget >= width) {
            return 0.0;
        }
        return clamp01(1.0 - (distFromTarget / width));
    }
    
    private double deltaHarmony(PlacementMode mode, double absDelta) {

        if (!Double.isFinite(absDelta)) {
            return 0.0;
        }

        double target;
        double tolerance;

        if (mode == PlacementMode.MEAN_REVERSION) {
            target = 0.16;
            tolerance = 0.08;

        } else if (mode == PlacementMode.BUFFERED) {
            target = 0.20;
            tolerance = 0.10;

        } else if (mode == PlacementMode.UNANCHORED) {
            target = 0.25;
            tolerance = 0.12;

        } else {
            target = 0.18;
            tolerance = 0.10;
        }

        double effectiveDiff;

        if (mode == PlacementMode.UNANCHORED) {
            // Asymmetric: above target (too aggressive) penalised 2× faster than below
            double diffHigh = Math.max(0.0, absDelta - target);
            double diffLow  = Math.max(0.0, target - absDelta);
            effectiveDiff = (diffHigh * 2.0) + diffLow;
        } else {
            effectiveDiff = Math.abs(absDelta - target);
        }

        if (effectiveDiff >= tolerance) {
            return 0.0;
        }

        return clamp01(1.0 - (effectiveDiff / tolerance));
    }
    
    private double lowQualityPenalty(
            ScoredSpread spread,
            double economicScore,
            double distEm
    ) {

        double penalty = 1.0;

        double credit = spread.getSpreadFee();
        double width = computeWidth(spread);
        double creditPerWidth = width > 0.0 ? credit / width : 0.0;

        if (credit < 0.20) {
            penalty *= 0.80;
        }

        if (width >= 5.0 && credit < 0.35) {
            penalty *= 0.86;
        }

        if (width >= 10.0 && credit < 0.75) {
            penalty *= 0.86;
        }

        if (creditPerWidth < 0.08) {
            penalty *= 0.88;
        }

        if (economicScore < 0.16) {
            penalty *= 0.82;
        }

        return penalty;
    }

    private double computeExpectedMove(double spot, double ivRank, long dte) {

        if (!Double.isFinite(spot) || spot <= 0.0 || dte <= 0) {
            return 0.0;
        }

        double clippedIvr = Math.max(0.0, Math.min(100.0, ivRank));
        double impliedVol = 0.18 + (clippedIvr / 100.0) * 0.32;
        double time = dte / 365.0;

        return spot * impliedVol * Math.sqrt(time);
    }

    private double computeWidth(ScoredSpread spread) {
        if (spread == null || spread.getShortLeg() == null || spread.getLongLeg() == null) {
            return 0.0;
        }

        return Math.abs(
                spread.getShortLeg().getStrike() -
                spread.getLongLeg().getStrike()
        );
    }

    private double safe01(double value) {
        if (!Double.isFinite(value)) {
            return 0.0;
        }
        return Math.max(0.0, Math.min(1.0, value));
    }

    private static double clamp01(double value) {
        if (!Double.isFinite(value)) {
            return 0.0;
        }
        if (value < 0.0) {
            return 0.0;
        }
        if (value > 1.0) {
            return 1.0;
        }
        return value;
    }

    private String fmt(double value) {
        return String.format("%.3f", value);
    }
}