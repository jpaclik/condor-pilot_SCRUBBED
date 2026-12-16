package com.jep.condors.gex.open;

import java.util.Comparator;
import java.util.List;

import org.springframework.stereotype.Component;

import com.jep.condors.data.ScoredSpread;
import com.jep.tw.shared.data.tradier.Option;

/**
 * Constructs a DEBIT vertical (directional) candidate from a live option chain.
 *
 * Inverts the credit structure: BUY the near-ATM leg (~0.45 delta, the directional
 * engine) and SELL a further-OTM leg (~0.20 delta, toward the GEX wall / target).
 *   - CALL debit (bull call): bought strike below sold strike.
 *   - PUT  debit (bear put):  bought strike above sold strike.
 *
 * The resulting {@link ScoredSpread} carries shortLeg = sold/far, longLeg = bought/near,
 * shortDelta = sold-leg delta, and a DEBIT-framed rewardRiskRatio = (width - debit) / debit
 * so {@link SpreadTypeDecider#scoreDebitVertical} reads it correctly.
 *
 * Plain @Component with no dependencies — Spring-injectable and directly new-able in tests.
 */
@Component
public class DebitVerticalBuilder {

    /** Bought (near-ATM) leg target delta — the directional engine. */
    public static final double TARGET_BOUGHT_DELTA = 0.45;
    /** Sold (far-OTM) leg target delta — the profit target near the wall. */
    public static final double TARGET_SOLD_DELTA = 0.20;

    public ScoredSpread build(List<Option> chain, boolean isCall, double spot) {
        if (chain == null || chain.isEmpty() || !Double.isFinite(spot) || spot <= 0.0) {
            return null;
        }

        // Bought leg: near ATM, delta closest to TARGET_BOUGHT_DELTA, on the requested side.
        Option bought = closestByDelta(chain, isCall, TARGET_BOUGHT_DELTA, null);
        if (bought == null) {
            return null;
        }
        final double boughtStrike = bought.getStrike();

        // Sold leg: further OTM than the bought leg, delta closest to TARGET_SOLD_DELTA.
        // CALL debit -> sold strike above bought; PUT debit -> sold strike below bought.
        Option sold = closestByDelta(chain, isCall, TARGET_SOLD_DELTA,
                o -> isCall ? o.getStrike() > boughtStrike : o.getStrike() < boughtStrike);
        if (sold == null) {
            return null;
        }

        double debit = midpoint(bought) - midpoint(sold);
        double width = Math.abs(sold.getStrike() - boughtStrike);
        if (!(debit > 0.0) || !(width > 0.0) || debit >= width) {
            return null; // no profit possible if debit >= width or net is not a debit
        }

        double rr = (width - debit) / debit;

        ScoredSpread s = new ScoredSpread();
        s.setCall(isCall);
        s.setSide(isCall ? "CALL" : "PUT");
        s.setShortLeg(sold);
        s.setLongLeg(bought);
        s.setShortStrike(sold.getStrike());
        s.setShortDelta(sold.getGreeks() != null ? sold.getGreeks().getDelta() : 0f);
        // Sign convention: negative spreadFee = debit paid (Phase 3 accounting builds on this).
        s.setSpreadFee((float) -debit);
        s.setMaxLoss((float) (debit * 100.0)); // debit max loss = premium paid, in dollars
        s.setRewardRiskRatio((float) rr);
        s.setExpectedMove(null);
        return s;
    }

    private interface StrikeConstraint {
        boolean ok(Option o);
    }

    private Option closestByDelta(List<Option> chain, boolean isCall, double targetDelta, StrikeConstraint constraint) {
        return chain.stream()
                .filter(o -> o != null && o.getGreeks() != null)
                .filter(o -> {
                    Boolean side = detectCall(o);
                    return side != null && side == isCall;
                })
                .filter(o -> {
                    float d = o.getGreeks().getDelta();
                    return !Float.isNaN(d) && !Float.isInfinite(d) && Math.abs(d) > 0.001;
                })
                .filter(o -> constraint == null || constraint.ok(o))
                .min(Comparator.comparingDouble(o ->
                        Math.abs(Math.abs(o.getGreeks().getDelta()) - targetDelta)))
                .orElse(null);
    }

    private Boolean detectCall(Option opt) {
        String t = opt.getOptionType();
        if (t != null) {
            String u = t.trim().toUpperCase();
            if ("CALL".equals(u) || "C".equals(u)) return true;
            if ("PUT".equals(u) || "P".equals(u)) return false;
        }
        return null;
    }

    private double midpoint(Option opt) {
        float bid = opt.getBid();
        float ask = opt.getAsk();
        if (bid > 0 && ask > 0) return (bid + ask) / 2.0;
        if (ask > 0) return ask;
        if (bid > 0) return bid;
        float last = opt.getLast();
        return last > 0 ? last : 0.0;
    }
}
