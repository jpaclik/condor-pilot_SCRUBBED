package com.jep.condors.gex.search;

import java.util.Comparator;
import java.util.List;

import org.springframework.stereotype.Component;

import com.jep.condors.data.ScoredSpread;
import com.jep.tw.shared.data.tradier.Option;

import lombok.extern.slf4j.Slf4j;

@Component
@Slf4j
public class SpreadScoringService {

    /*
     * Purpose:
     * Produce a stable 0..1 economics score for vertical spreads that is realistic
     * for 35-45 DTE premium selling.
     *
     * Main improvements:
     * 1) Absolute credit matters now, not just credit/width.
     * 2) Reward/risk target is less harsh and more realistic.
     * 3) Theta remains useful, but no longer dominates weak premium.
     * 4) OTM and delta still matter as placement-quality signals.
     * 5) Tiny-credit trades are explicitly penalized.
     */

    private static final boolean SCORE_TRACE = true;

    private static final double MIN_WIDTH_FLOOR = 0.50;

    // ---------------------------------
    // Credit / profitability targets
    // ---------------------------------
    private static final double CREDIT_PER_WIDTH_TARGET = 0.12;
    private static final double CREDIT_PER_WIDTH_SLOPE = 0.035;

    private static final double ABS_CREDIT_TARGET_PER_WIDTH = 0.11;
    private static final double ABS_CREDIT_TARGET_FLOOR = 0.20;
    private static final double ABS_CREDIT_SLOPE = 0.12;

    /*
     * rewardRiskRatio in your ScoredSpread is effectively:
     * credit / maxLoss
     *
     * Old target 0.25 was too harsh for many valid verticals.
     */
    private static final double RR_TARGET = 0.12;
    private static final double RR_SLOPE = 0.045;

    private static final double THETA_PER_WIDTH_TARGET = 0.0045;
    private static final double THETA_PER_WIDTH_SLOPE = 0.0020;

    // ---------------------------------
    // OTM / Delta placement quality
    // ---------------------------------
    private static final double OTM_PEAK_PCT = 8.0;
    private static final double OTM_LEFT_PCT = 4.0;
    private static final double OTM_RIGHT_PCT = 14.0;
    private static final double OTM_FAR_RIGHT_PCT = 22.0;

    private static final double DELTA_TARGET_ABS = 0.18;
    private static final double DELTA_TOLERANCE = 0.12;

    // ---------------------------------
    // Bid-ask slippage quality
    // Ratio = short leg bid-ask width / spread credit collected
    // ---------------------------------
    private static final double SLIPPAGE_RATIO_CLEAN    = 0.20; // ≤20%  — no penalty
    private static final double SLIPPAGE_RATIO_MODERATE = 0.50; // ≤50%  — 12% penalty
    private static final double SLIPPAGE_RATIO_HEAVY    = 1.00; // ≤100% — 30% penalty
                                                                 //  >100% — 60% penalty

    public void scoreEconomicGreeksComposite(
            List<ScoredSpread> spreads,
            double spot,
            float wCredit,
            float wRewardRisk,
            float wTheta,
            float wOtm,
            float wDelta,
            long dte,
            double ivRank,
            double iv30,
            double hv30
    ) {

        if (spreads == null || spreads.isEmpty()) {
            return;
        }

        float weightSum = wCredit + wRewardRisk + wTheta + wOtm + wDelta;
        if (!(weightSum > 0.0001f)) {
            log.warn("ECON SCORE aborted — zero weight sum");
            return;
        }

        wCredit /= weightSum;
        wRewardRisk /= weightSum;
        wTheta /= weightSum;
        wOtm /= weightSum;
        wDelta /= weightSum;

        boolean haveSpot = Double.isFinite(spot) && spot > 0.0;

        if (SCORE_TRACE && log.isTraceEnabled()) {
            log.trace(
                    "ECON SCORE START — spreads={} spot={} weights[c={} rr={} th={} otm={} d={}]",
                    spreads.size(),
                    fmt(spot),
                    fmt(wCredit),
                    fmt(wRewardRisk),
                    fmt(wTheta),
                    fmt(wOtm),
                    fmt(wDelta)
            );
        }

        for (ScoredSpread spread : spreads) {

            if (spread == null) {
                continue;
            }

            double width = computeWidth(spread);
            double credit = computeCredit(spread);
            double rr = safeFinite(spread.getRewardRiskRatio());
            double shortDeltaAbs = Math.abs(safeFinite(spread.getShortDelta()));

            double otmPct = 0.0;
            if (haveSpot) {
                otmPct = computeOtmPercent(spot, spread.getShortStrike(), spread.isCall());
                spread.setOtmPercent((float) otmPct);
            }

            double thetaBenefit = computeNetThetaBenefit(spread);
            double thetaPerWidth = (width > 0.0) ? (thetaBenefit / width) : 0.0;
            double creditPerWidth = (width > 0.0) ? (credit / width) : 0.0;
            double slippagePenalty = computeSlippagePenalty(spread, credit);

            // ----------------------------
            // DTE-sensitive adjustments
            // ----------------------------
            double creditTargetAdj = creditTargetAdjustment(dte);
            double rrTargetAdj = rrTargetAdjustment(dte);
            double thetaTargetAdj = thetaTargetAdjustment(dte);

            // ----------------------------
            // Credit quality
            // ----------------------------
            double creditPerWidthScore = logistic01(
                    creditPerWidth,
                    CREDIT_PER_WIDTH_TARGET + creditTargetAdj,
                    CREDIT_PER_WIDTH_SLOPE
            );

            double absoluteCreditTarget = Math.max(
                    ABS_CREDIT_TARGET_FLOOR,
                    width * ABS_CREDIT_TARGET_PER_WIDTH
            );

            double absoluteCreditScore = logistic01(
                    credit,
                    absoluteCreditTarget,
                    ABS_CREDIT_SLOPE
            );

            /*
             * Blend normalized and absolute premium.
             * This is the big fix: tiny-credit spreads can no longer hide behind narrow width.
             */
            double creditScore =
                    0.55 * creditPerWidthScore +
                    0.45 * absoluteCreditScore;

            // ----------------------------
            // Profitability
            // ----------------------------
            double rrScore = logistic01(
                    rr,
                    RR_TARGET + rrTargetAdj,
                    RR_SLOPE
            );

            // ----------------------------
            // Theta efficiency
            // ----------------------------
            double thetaScore = logistic01(
                    thetaPerWidth,
                    THETA_PER_WIDTH_TARGET + thetaTargetAdj,
                    THETA_PER_WIDTH_SLOPE
            );

            // ----------------------------
            // Placement quality
            // ----------------------------
            double otmScore = haveSpot ? otmSweetSpot01(otmPct) : 0.0;
            double deltaScore = deltaBell01(shortDeltaAbs);

            // ----------------------------
            // Tiny-credit junk penalty
            // ----------------------------
            double junkPenalty = 1.0;

            if (credit < ABS_CREDIT_TARGET_FLOOR) {
                junkPenalty *= 0.85;
            }

            if (width >= 5.0 && credit < 0.35) {
                junkPenalty *= 0.88;
            }

            if (width >= 10.0 && credit < 0.75) {
                junkPenalty *= 0.88;
            }

            // ----------------------------
            // IVR quality multiplier
            // Rewards selling into elevated vol; penalizes thin-premium environments.
            // Thresholds mirror TechnicalSnapshotBuilder: LOW < 30, HIGH > 60.
            // ----------------------------
            double ivrMult;
            if (!Double.isFinite(ivRank)) {
                ivrMult = 1.00;
            } else if (ivRank < 30.0) {
                ivrMult = 0.90; // thin premium — 10% discount
            } else if (ivRank > 60.0) {
                ivrMult = 1.10; // rich premium — 10% reward
            } else {
                ivrMult = 1.00;
            }

            // ----------------------------
            // IV/HV ratio multiplier
            // Penalizes selling when IV is materially below recent realized vol —
            // the credit collected undercompensates for the stock's actual movement.
            // Thresholds: ratio < 0.70 = IV well below HV (hard discount);
            //             ratio < 0.85 = IV moderately below HV (soft discount);
            //             ratio >= 1.10 = IV above HV (modest reward).
            // ----------------------------
            double ivHvMult = 1.00;
            if (Double.isFinite(iv30) && Double.isFinite(hv30) && iv30 > 0.001 && hv30 > 0.001) {
                double ratio = iv30 / hv30;
                if (ratio >= 1.10) {
                    ivHvMult = 1.05;
                } else if (ratio < 0.70) {
                    ivHvMult = 0.85;
                } else if (ratio < 0.85) {
                    ivHvMult = 0.92;
                }
            }

            // ----------------------------
            // Composite
            // ----------------------------
            double composite =
                    (wCredit * creditScore) +
                    (wRewardRisk * rrScore) +
                    (wTheta * thetaScore) +
                    (wOtm * otmScore) +
                    (wDelta * deltaScore);

            composite = clamp01(composite * junkPenalty * ivrMult * ivHvMult * slippagePenalty);

            // ----------------------------
            // Persist
            // ----------------------------
            spread.setNormalizedCredit((float) clamp01(creditScore));
            spread.setNormalizedRewardRisk((float) clamp01(rrScore));
            spread.setNormalizedTheta((float) clamp01(thetaScore));

            double creditRrBlendDen = wCredit + wRewardRisk;
            double creditRrBlend = 0.0;

            if (creditRrBlendDen > 0.000001f) {
                creditRrBlend =
                        (wCredit / creditRrBlendDen) * creditScore +
                        (wRewardRisk / creditRrBlendDen) * rrScore;
            }

            spread.setScoreCreditAndRiskReward((float) clamp01(creditRrBlend));
            spread.setScoreTheta((float) clamp01(thetaScore));
            spread.setScoreComposite((float) composite);

            /*
             * expectedValue field is repurposed here as a compact economics proxy in dollars:
             * credit * composite
             *
             * Not true mathematical EV, but useful telemetry.
             */
            spread.setExpectedValue((float) (credit * composite * 100.0));

            if (SCORE_TRACE && log.isTraceEnabled()) {
                log.trace(
                        "DTE_SCAN sym={} type={} dte={} width={} credit={} c/w={} rr={} thetaB={} th/w={} otm%={} |Δ|={} :: scores[c={} rr={} th={} otm={} d={}] slip={} ivhv={} => econ={}",
                        getSymbol(spread),
                        spread.isCall() ? "CALL" : "PUT",
                        dte,
                        fmt(width),
                        fmt(credit),
                        fmt(creditPerWidth),
                        fmt(rr),
                        fmt(thetaBenefit),
                        fmt(thetaPerWidth),
                        fmt(otmPct),
                        fmt(shortDeltaAbs),
                        fmt(creditScore),
                        fmt(rrScore),
                        fmt(thetaScore),
                        fmt(otmScore),
                        fmt(deltaScore),
                        fmt(slippagePenalty),
                        fmt(ivHvMult),
                        fmt(composite)
                );
            }
        }

        if (SCORE_TRACE && log.isTraceEnabled()) {
            spreads.stream()
                    .filter(s -> s != null)
                    .sorted(Comparator.comparingDouble(ScoredSpread::getScoreComposite).reversed())
                    .limit(5)
                    .forEach(s -> log.trace(
                            "ECON TOP [{}] strike={} width={} credit={} rr={} otm%={} |Δ|={} econ={}",
                            s.isCall() ? "CALL" : "PUT",
                            fmt(s.getShortStrike()),
                            fmt(computeWidth(s)),
                            fmt(computeCredit(s)),
                            fmt(s.getRewardRiskRatio()),
                            fmt(s.getOtmPercent()),
                            fmt(Math.abs(s.getShortDelta())),
                            fmt(s.getScoreComposite())
                    ));
        }
    }

    private double creditTargetAdjustment(long dte) {
        if (dte <= 21) {
            return 0.015;
        }
        if (dte <= 35) {
            return 0.005;
        }
        if (dte <= 50) {
            return 0.000;
        }
        if (dte <= 70) {
            return -0.010;
        }
        return -0.015;
    }

    private double rrTargetAdjustment(long dte) {
        if (dte <= 21) {
            return 0.020;
        }
        if (dte <= 35) {
            return 0.010;
        }
        if (dte <= 50) {
            return 0.000;
        }
        if (dte <= 70) {
            return -0.010;
        }
        return -0.015;
    }

    private double thetaTargetAdjustment(long dte) {
        if (dte <= 21) {
            return 0.0010;
        }
        if (dte <= 35) {
            return 0.0005;
        }
        if (dte <= 50) {
            return 0.0000;
        }
        if (dte <= 70) {
            return -0.0005;
        }
        return -0.0010;
    }

    private double logistic01(double x, double center, double slope) {
        if (!Double.isFinite(x) || !Double.isFinite(center) || !Double.isFinite(slope) || slope <= 0.0) {
            return 0.0;
        }

        double z = (x - center) / slope;

        if (z > 40.0) {
            return 1.0;
        }
        if (z < -40.0) {
            return 0.0;
        }

        return 1.0 / (1.0 + Math.exp(-z));
    }

    private double otmSweetSpot01(double otmPct) {
        if (!Double.isFinite(otmPct)) {
            return 0.0;
        }

        if (otmPct <= OTM_LEFT_PCT) {
            double denom = Math.max(0.0001, OTM_PEAK_PCT - OTM_LEFT_PCT);
            return clamp01((otmPct - OTM_LEFT_PCT) / denom) * 0.80;
        }

        if (otmPct <= OTM_PEAK_PCT) {
            double denom = Math.max(0.0001, OTM_PEAK_PCT - OTM_LEFT_PCT);
            return clamp01((otmPct - OTM_LEFT_PCT) / denom);
        }

        if (otmPct <= OTM_RIGHT_PCT) {
            double denom = Math.max(0.0001, OTM_RIGHT_PCT - OTM_PEAK_PCT);
            double t = clamp01((otmPct - OTM_PEAK_PCT) / denom);
            return clamp01(1.0 - 0.25 * t);
        }

        double capped = Math.min(otmPct, OTM_FAR_RIGHT_PCT);
        double denom = Math.max(0.0001, OTM_FAR_RIGHT_PCT - OTM_RIGHT_PCT);
        double t = clamp01((capped - OTM_RIGHT_PCT) / denom);

        return clamp01(0.75 - 0.55 * t);
    }

    private double deltaBell01(double absDelta) {
        if (!Double.isFinite(absDelta)) {
            return 0.0;
        }

        double dist = Math.abs(absDelta - DELTA_TARGET_ABS);

        if (dist >= DELTA_TOLERANCE) {
            return 0.0;
        }

        return clamp01(1.0 - (dist / DELTA_TOLERANCE));
    }

    private double computeSlippagePenalty(ScoredSpread spread, double credit) {
        Option shortLeg = spread.getShortLeg();
        if (shortLeg == null || credit <= 0.0) {
            return 1.0;
        }
        double width = shortLeg.getAsk() - shortLeg.getBid();
        if (!Double.isFinite(width) || width <= 0.0) {
            return 1.0;
        }
        double ratio = width / credit;
        if (ratio <= SLIPPAGE_RATIO_CLEAN)    return 1.00; // ≤20%
        if (ratio <= SLIPPAGE_RATIO_MODERATE) return 0.88; // ≤50%
        if (ratio <= SLIPPAGE_RATIO_HEAVY)    return 0.70; // ≤100%
        return 0.40;                                       // >100% — slippage exceeds credit
    }

    private double computeWidth(ScoredSpread spread) {
        if (spread == null) {
            return MIN_WIDTH_FLOOR;
        }

        double shortStrike = safeFinite(spread.getShortStrike());
        double longStrike = shortStrike;

        Option longLeg = spread.getLongLeg();
        if (longLeg != null && Double.isFinite(longLeg.getStrike())) {
            longStrike = longLeg.getStrike();
        }

        double width = Math.abs(shortStrike - longStrike);

        if (!Double.isFinite(width) || width < MIN_WIDTH_FLOOR) {
            return MIN_WIDTH_FLOOR;
        }

        return width;
    }

    private double computeCredit(ScoredSpread spread) {
        if (spread == null) {
            return 0.0;
        }

        double fee = safeFinite(spread.getSpreadFee());
        if (fee < 0.0) {
            return 0.0;
        }

        return fee;
    }

    private double computeNetThetaBenefit(ScoredSpread spread) {
        if (spread == null) {
            return 0.0;
        }
        if (spread.getShortLeg() == null || spread.getShortLeg().getGreeks() == null) {
            return 0.0;
        }

        double shortTheta = safeFinite(spread.getShortLeg().getGreeks().getTheta());
        double longTheta = 0.0;

        if (spread.getLongLeg() != null && spread.getLongLeg().getGreeks() != null) {
            longTheta = safeFinite(spread.getLongLeg().getGreeks().getTheta());
        }

        double benefit = (-shortTheta) + longTheta;

        if (!Double.isFinite(benefit) || benefit <= 0.0) {
            return 0.0;
        }

        return benefit;
    }

    private double computeOtmPercent(double spot, double strike, boolean isCall) {
        if (!Double.isFinite(spot) || spot <= 0.0 || !Double.isFinite(strike)) {
            return 0.0;
        }

        double distance = isCall ? (strike - spot) : (spot - strike);
        return (distance / spot) * 100.0;
    }

    private String getSymbol(ScoredSpread spread) {
        if (spread == null || spread.getShortLeg() == null || spread.getShortLeg().getRootSymbol() == null) {
            return "";
        }
        return spread.getShortLeg().getRootSymbol();
    }

    private double safeFinite(double value) {
        return Double.isFinite(value) ? value : 0.0;
    }

    private double clamp01(double value) {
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