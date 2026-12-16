package com.jep.condors.gex.search.stage.buildspreads;

import java.util.ArrayList;
import java.util.List;

import org.springframework.stereotype.Component;

import com.jep.condors.data.ScoredSpread;
import com.jep.tw.shared.data.tradier.Greeks;
import com.jep.tw.shared.data.tradier.Option;

import lombok.extern.slf4j.Slf4j;

@Component
@Slf4j
public class SpreadStructureFilter {

    public List<ScoredSpread> enforceWidthCredit(
            List<ScoredSpread> candidates,
            double minAbsoluteCredit,
            double minCreditPerWidth,
            double minSpreadWidth
    ) {

        List<ScoredSpread> filtered = new ArrayList<>();

        for (ScoredSpread s : candidates) {

            if (s == null || s.getShortLeg() == null || s.getLongLeg() == null) {
                continue;
            }

            double width = Math.abs(
                    s.getShortLeg().getStrike()
                    - s.getLongLeg().getStrike()
            );

            boolean widthAllowed =
                    Math.abs(width - 2.5) < 0.25 ||
                    Math.abs(width - 5.0) < 0.25 ||
                    Math.abs(width - 10.0) < 0.25;

            if (!widthAllowed) {
                continue;
            }

            if (width < minSpreadWidth - 0.25) {
                continue;
            }

            double credit = s.getSpreadFee();

            if (credit < minAbsoluteCredit) {
                continue;
            }

            double creditPerWidth = credit / width;

            if (creditPerWidth < minCreditPerWidth) {
                continue;
            }

            filtered.add(s);
        }

        return filtered;
    }
    
    public List<ScoredSpread> enforceOtmFilter(
            List<ScoredSpread> candidates,
            double spot,
            double minOtmPct
    ) {

        List<ScoredSpread> filtered = new ArrayList<>();

        for (ScoredSpread s : candidates) {

            if (s == null || s.getShortLeg() == null) {
                continue;
            }

            double shortStrike = s.getShortLeg().getStrike();

            double otmPct = calcOtmPct(spot, shortStrike, s.isCall());

            if (otmPct < minOtmPct) {
                continue;
            }

            filtered.add(s);
        }

        return filtered;
    }
    
    private double calcOtmPct(double spot, double strike, boolean isCall) {

        if (spot <= 0.0) {
            return 0.0;
        }

        double distance = isCall
                ? (strike - spot)
                : (spot - strike);

        return (distance / spot) * 100.0;
    }

    public List<ScoredSpread> enforceShortDeltaFilter(
            List<ScoredSpread> candidates,
            double maxShortDelta
    ) {
        if (maxShortDelta <= 0.0) {
            return candidates;
        }

        List<ScoredSpread> filtered = new ArrayList<>();

        for (ScoredSpread s : candidates) {

            if (s == null || s.getShortLeg() == null) {
                continue;
            }

            Greeks greeks = s.getShortLeg().getGreeks();
            if (greeks == null) {
                filtered.add(s);  // no data — let through, same as enforceGreeksFilter
                continue;
            }

            double absDelta = Math.abs(greeks.getDelta());

            if (absDelta > maxShortDelta) {
                log.debug("DELTA_FILTER rejected {} {} shortStrike={} delta={} > max={}",
                        s.getShortLeg().getUnderlying(),
                        s.isCall() ? "CALL" : "PUT",
                        s.getShortStrike(),
                        String.format("%.3f", absDelta),
                        maxShortDelta);
                continue;
            }

            filtered.add(s);
        }

        return filtered;
    }

    /**
     * Enforces hard filters on theta and theta/vega ratio.
     *
     * minShortTheta: rejects spreads where the short leg decays too slowly.
     *   Measured as |shortLeg.theta|. Pass 0.0 to disable.
     *
     * minThetaVegaRatio: rejects "vol risk traps" where you earn little decay
     *   relative to your vega exposure.
     *   Computed as: netThetaBenefit / netVega
     *     netThetaBenefit = |shortTheta| - |longTheta|  (decay earned per day)
     *     netVega         = shortVega - longVega         (net vega exposure)
     *   Pass 0.0 to disable.
     */
    public List<ScoredSpread> enforceGreeksFilter(
            List<ScoredSpread> candidates,
            double minShortTheta,
            double minThetaVegaRatio
    ) {

        boolean checkTheta     = minShortTheta    > 0.0;
        boolean checkThetaVega = minThetaVegaRatio > 0.0;

        if (!checkTheta && !checkThetaVega) {
            return candidates;
        }

        List<ScoredSpread> filtered = new ArrayList<>();

        for (ScoredSpread s : candidates) {

            if (s == null || s.getShortLeg() == null) {
                continue;
            }

            Greeks shortGreeks = s.getShortLeg().getGreeks();
            if (shortGreeks == null) {
                continue;
            }

            double absShortTheta = Math.abs(shortGreeks.getTheta());

            if (checkTheta && absShortTheta < minShortTheta) {
                continue;
            }

            if (checkThetaVega) {

                Option longLeg = s.getLongLeg();
                double absLongTheta = (longLeg != null && longLeg.getGreeks() != null)
                        ? Math.abs(longLeg.getGreeks().getTheta())
                        : 0.0;

                double netThetaBenefit = absShortTheta - absLongTheta;

                double shortVega = shortGreeks.getVega();
                double longVega  = (longLeg != null && longLeg.getGreeks() != null)
                        ? longLeg.getGreeks().getVega()
                        : 0.0;

                double netVega = shortVega - longVega;

                if (netVega <= 0.0 || netThetaBenefit <= 0.0) {
                    // No usable signal — let it through; other filters will handle it.
                    filtered.add(s);
                    continue;
                }

                double ratio = netThetaBenefit / netVega;

                if (ratio < minThetaVegaRatio) {
                    continue;
                }
            }

            filtered.add(s);
        }

        return filtered;
    }
}
