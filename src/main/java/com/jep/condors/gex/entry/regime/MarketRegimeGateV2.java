package com.jep.condors.gex.entry.regime;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

import org.springframework.stereotype.Service;

import com.jep.condors.gex.open.SpreadTypeDecider.SpreadDecision;

@Service
public class MarketRegimeGateV2 {

    public MarketRegimeDecision evaluate(
            MarketSnapshotV2 m,
            MarketRegimeConfig cfg) {

        Objects.requireNonNull(m);
        Objects.requireNonNull(cfg);

        List<String> reasons = new ArrayList<>();

        Double vix3m = m.vixThreeMonth();
        double vixSpotRaw = nz(m.vixSpot());
        boolean tsInverted = vix3m != null && isFinite(vix3m) && vixSpotRaw > vix3m + 3.0;

        if (!isFinitePositive(m.spyPrice())) {
            reasons.add("Missing SPY price");
            return MarketRegimeDecision.blockAll(
                    MarketRegimeLabel.UNKNOWN,
                    reasons,
                    null,
                    vix3m,
                    tsInverted);
        }

        double vixSpot = vixSpotRaw;
        double vixP = clamp01(nz(m.vixPercentile()));

        double premium = nz(m.volPremium());
        double absGex = Math.abs(nz(m.signedTotalGex()));
        double putConf = nz(m.putWallConfidence());
        double callConf = nz(m.callWallConfidence());

        // IV skew: putMidIV / callMidIV at ~5% OTM. Null means data unavailable → no restriction.
        boolean strongPutSkew  = m.putCallIvSkew() != null && m.putCallIvSkew() >= cfg.ivSkewStrong();
        boolean strongCallSkew = m.putCallIvSkew() != null && m.putCallIvSkew() <= (1.0 / cfg.ivSkewStrong());

        // -------------------------------------------------
        // CHAOTIC REGIME (VIX + intraday SPY drop)
        // -------------------------------------------------

        boolean chaosBySpot = vixSpot >= cfg.vixBlockSpot();
        boolean chaosByPct = vixP >= cfg.vixPercentileChaotic();
        boolean unlock = vixSpot <= cfg.vixUnlockSpot();

        double spyChangePct = m.spyIntradayChangePct() != null ? m.spyIntradayChangePct() : 0.0;
        boolean chaosByIntradayDrop = cfg.spyIntradayDropBlock() > 0.0
                && spyChangePct <= -cfg.spyIntradayDropBlock();

        if ((chaosBySpot || chaosByPct || chaosByIntradayDrop) && !unlock) {

            if (chaosBySpot || chaosByPct) {
                reasons.add("CHAOTIC: VIX=" + round(vixSpot) + " pct=" + round(vixP));
            }
            if (chaosByIntradayDrop) {
                reasons.add("CHAOTIC: SPY intraday drop=" + round(spyChangePct * 100) + "%");
            }

            if (absGex < cfg.gexStrongAbs()) {
                reasons.add("Weak GEX");
                return MarketRegimeDecision.blockAll(
                        MarketRegimeLabel.CHAOTIC,
                        reasons,
                        vixP,
                        vix3m,
                        tsInverted);
            }

            Trend trend = trendSpy(m);

            boolean allowPut = trend == Trend.UP;
            boolean allowCall = trend == Trend.DOWN;

            if (trend == Trend.FLAT) {
                reasons.add("Flat/unknown trend — both sides blocked");
            } else {
                reasons.add("Directional hedge only");
            }

            return new MarketRegimeDecision(
                    allowPut,
                    allowCall,
                    false,
                    MarketRegimeLabel.CHAOTIC,
                    safeReasons(reasons),
                    vixP,
                    vix3m,
                    tsInverted);
        }

        // -------------------------------------------------
        // RANGE-BOUND / IC REGIME
        // -------------------------------------------------

        boolean strongWalls =
                putConf >= cfg.wallStrong()
                        && callConf >= cfg.wallStrong();

        boolean gexStrong =
                absGex >= cfg.gexStrongAbs();

        boolean calmVol =
                vixP <= cfg.vixPercentileCalmMax();

        boolean richPremium =
                premium >= cfg.premiumGood();

        boolean rangeBound =
                isRangeBoundSpy(m, cfg);

        if (rangeBound && strongWalls && gexStrong && calmVol && richPremium) {

            reasons.add("Range bound");
            reasons.add("Strong walls");
            reasons.add("GEX strong");
            reasons.add("Premium rich");

            return MarketRegimeDecision.allowAll(
                    MarketRegimeLabel.RANGE_BOUND,
                    reasons,
                    vixP,
                    vix3m,
                    tsInverted);
        }

        // -------------------------------------------------
        // TREND REGIMES
        // -------------------------------------------------

        Trend trend = trendSpy(m);

        double breadthAbove = clamp01(nz(m.breadthAboveSma200Pct()));
        double breadthUp = clamp01(nz(m.breadthUptrendPct()));

        boolean breadthStrong =
                breadthUp >= cfg.breadthStrong()
                        && breadthAbove >= cfg.breadthStrong();

        boolean breadthWeak =
                breadthAbove <= cfg.breadthWeak();

        boolean tightenOpposite =
                vixP >= cfg.vixPercentileVolatile()
                        || premium <= cfg.premiumThin();

        if (trend == Trend.UP && breadthStrong) {

            reasons.add("Uptrend");
            reasons.add("Breadth strong");

            // High put skew = more premium for put sellers — do not restrict puts in an uptrend.
            // Calls are restricted when vol is elevated (selling against the trend in high VIX).
            boolean allowCalls = !tightenOpposite;
            boolean allowPuts  = true;

            if (tightenOpposite) reasons.add("Volatile → tighten calls");
            if (strongPutSkew)   reasons.add("High put skew (premium opportunity)");

            return MarketRegimeDecision.allowPutBias(
                    MarketRegimeLabel.STABLE_POSITIVE,
                    reasons,
                    allowCalls,
                    allowPuts,
                    vixP,
                    vix3m,
                    tsInverted);
        }

        if (trend == Trend.DOWN && breadthWeak) {

            reasons.add("Downtrend");
            reasons.add("Breadth weak");

            // High call skew = more premium for call sellers — do not restrict calls in a downtrend.
            // Puts are restricted when vol is elevated (selling against the trend in high VIX).
            boolean allowPuts  = !tightenOpposite;
            boolean allowCalls = true;

            if (tightenOpposite) reasons.add("Volatile → tighten puts");
            if (strongCallSkew)  reasons.add("High call skew (premium opportunity)");

            return MarketRegimeDecision.allowCallBias(
                    MarketRegimeLabel.STABLE_NEGATIVE,
                    reasons,
                    allowPuts,
                    allowCalls,
                    vixP,
                    vix3m,
                    tsInverted);
        }

        // -------------------------------------------------
        // MIXED REGIME
        // -------------------------------------------------

        reasons.add("Mixed regime");

        return new MarketRegimeDecision(
                true,
                true,
                false,
                MarketRegimeLabel.MIXED,
                safeReasons(reasons),
                vixP,
                vix3m,
                tsInverted);
    }

    private boolean isRangeBoundSpy(
            MarketSnapshotV2 m,
            MarketRegimeConfig cfg) {

        boolean smaFlat = false;
        if (isFinite(m.spySma30()) && isFinite(m.spySma200()) && isFinitePositive(m.spyPrice())) {
            double diffPct = Math.abs(m.spySma30() - m.spySma200()) / m.spyPrice();
            smaFlat = diffPct < cfg.smaFlatPct();
        }

        double breadth =
                clamp01(nz(m.breadthUptrendPct()));

        boolean balancedBreadth =
                breadth > 0.35 && breadth < 0.65;

        return smaFlat || balancedBreadth;
    }

    private Trend trendSpy(MarketSnapshotV2 m) {

        if (!isFinite(m.spySma30())
                || !isFinite(m.spySma200()))
            return Trend.FLAT;

        if (m.spySma30() > m.spySma200())
            return Trend.UP;

        if (m.spySma30() < m.spySma200())
            return Trend.DOWN;

        return Trend.FLAT;
    }

    private static double nz(Double v) {
        return (v == null || !Double.isFinite(v)) ? 0.0 : v;
    }

    private static boolean isFinite(Double v) {
        return v != null && Double.isFinite(v);
    }

    private static boolean isFinitePositive(Double v) {
        return isFinite(v) && v > 0;
    }

    private static double clamp01(double v) {
        return Math.max(0, Math.min(1, v));
    }

    private static double round(double v) {
        return Math.round(v * 100.0) / 100.0;
    }

    private static List<String> safeReasons(List<String> reasons) {
        return Collections.unmodifiableList(
                new ArrayList<>(reasons));
    }

    private enum Trend {
        UP, DOWN, FLAT
    }

    public enum MarketRegimeLabel {
        RANGE_BOUND,
        STABLE_POSITIVE,
        STABLE_NEGATIVE,
        CHAOTIC,
        MIXED,
        UNKNOWN
    }

    public record MarketRegimeDecision(
            boolean allowPutSpreads,
            boolean allowCallSpreads,
            boolean allowIronCondors,
            MarketRegimeLabel regimeLabel,
            List<String> reasons,
            Double vixPercentile,
            Double vix3m,
            boolean termStructureInverted) {

        public boolean allows(SpreadDecision d) {

            if (d == SpreadDecision.PUT_VERTICAL)
                return allowPutSpreads;

            if (d == SpreadDecision.CALL_VERTICAL)
                return allowCallSpreads;

            if (d == SpreadDecision.IRON_CONDOR)
                return allowIronCondors;

            return false;
        }

        public static MarketRegimeDecision blockAll(
                MarketRegimeLabel label,
                List<String> reasons,
                Double vixPercentile,
                Double vix3m,
                boolean termStructureInverted) {

            return new MarketRegimeDecision(
                    false, false, false,
                    label,
                    safeReasons(reasons),
                    vixPercentile,
                    vix3m,
                    termStructureInverted);
        }

        public static MarketRegimeDecision allowAll(
                MarketRegimeLabel label,
                List<String> reasons,
                Double vixPercentile,
                Double vix3m,
                boolean termStructureInverted) {

            return new MarketRegimeDecision(
                    true, true, true,
                    label,
                    safeReasons(reasons),
                    vixPercentile,
                    vix3m,
                    termStructureInverted);
        }

        public static MarketRegimeDecision allowPutBias(
                MarketRegimeLabel label,
                List<String> reasons,
                boolean allowCalls,
                boolean allowPuts,
                Double vixPercentile,
                Double vix3m,
                boolean termStructureInverted) {

            return new MarketRegimeDecision(
                    allowPuts,
                    allowCalls,
                    false,
                    label,
                    safeReasons(reasons),
                    vixPercentile,
                    vix3m,
                    termStructureInverted);
        }

        public static MarketRegimeDecision allowCallBias(
                MarketRegimeLabel label,
                List<String> reasons,
                boolean allowPuts,
                boolean allowCalls,
                Double vixPercentile,
                Double vix3m,
                boolean termStructureInverted) {

            return new MarketRegimeDecision(
                    allowPuts,
                    allowCalls,
                    false,
                    label,
                    safeReasons(reasons),
                    vixPercentile,
                    vix3m,
                    termStructureInverted);
        }
    }
}