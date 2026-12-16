package com.jep.condors.gex.entry.regime;

import java.util.ArrayList;
import java.util.List;

import org.springframework.stereotype.Service;

@Service
public class RegimeFilterV1 {

    // SMA conflict only fires when the two MAs are diverging meaningfully (≥3% of price apart).
    // A smaller gap means the MAs are converging/flat and doesn't constitute a true regime conflict.
    private static final double SMA_CONFLICT_GAP_PCT = 0.03;

    public RegimeDecision evaluate(
            String symbol,
            String atrBucket,
            Double underlyingPrice,
            Double sma30,
            Double sma200
    ) {
        List<RegimeBlockReason> reasons = new ArrayList<>();

        // 1) ATR expansion
        if ("HIGH".equalsIgnoreCase(atrBucket)) {
            reasons.add(RegimeBlockReason.HIGH_ATR);
        }

        // 2) SMA regime conflict
        if (isSmaConflict(underlyingPrice, sma30, sma200)) {
            reasons.add(RegimeBlockReason.SMA_CONFLICT);
        }

        boolean allow = reasons.size() < 2;

        if (!allow) {
            return RegimeDecision.block(reasons);
        }
        return RegimeDecision.allow();
    }

    private boolean isSmaConflict(Double price, Double sma30, Double sma200) {
        if (price == null || sma30 == null || sma200 == null || price <= 0) {
            return false;
        }
        double min = Math.min(sma30, sma200);
        double max = Math.max(sma30, sma200);
        if ((max - min) / price < SMA_CONFLICT_GAP_PCT) {
            return false;
        }
        return price > min && price < max;
    }
}
