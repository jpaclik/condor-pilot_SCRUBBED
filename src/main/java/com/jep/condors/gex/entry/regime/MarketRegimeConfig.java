package com.jep.condors.gex.entry.regime;

import com.jep.condors.gex.search.stage.support.SearchKnobs;

public record MarketRegimeConfig(

        double vixBlockSpot,
        double vixUnlockSpot,
        double vixPercentileCalmMax,
        double vixPercentileVolatile,
        double vixPercentileChaotic,

        double ivSkewStrong,

        double premiumGood,
        double premiumThin,

        double gexStrongAbs,
        double wallStrong,

        double breadthStrong,
        double breadthWeak,

        double smaFlatPct,

        double spyIntradayDropBlock     // positive fraction; 0.0 = disabled

) {

    public static MarketRegimeConfig from(SearchKnobs knobs) {

        return new MarketRegimeConfig(

            knobs.get(MarketRegimeKnobs.VIX_BLOCK_SPOT),
            knobs.get(MarketRegimeKnobs.VIX_UNLOCK_SPOT),
            knobs.get(MarketRegimeKnobs.VIXP_CALM_MAX),
            knobs.get(MarketRegimeKnobs.VIXP_VOLATILE_MIN),
            knobs.get(MarketRegimeKnobs.VIXP_CHAOTIC_MIN),

            knobs.get(MarketRegimeKnobs.IV_SKEW_STRONG),

            knobs.get(MarketRegimeKnobs.PREMIUM_GOOD),
            knobs.get(MarketRegimeKnobs.PREMIUM_THIN),

            knobs.get(MarketRegimeKnobs.GEX_STRONG_ABS),
            knobs.get(MarketRegimeKnobs.WALL_STRONG),

            knobs.get(MarketRegimeKnobs.BREADTH_STRONG),
            knobs.get(MarketRegimeKnobs.BREADTH_WEAK),

            knobs.get(MarketRegimeKnobs.SMA_FLAT_PCT),

            knobs.get(MarketRegimeKnobs.SPY_INTRADAY_DROP_BLOCK)
        );
    }

}