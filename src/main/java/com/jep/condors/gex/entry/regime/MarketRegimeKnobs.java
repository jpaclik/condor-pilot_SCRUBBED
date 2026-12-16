package com.jep.condors.gex.entry.regime;

import java.util.List;

import org.springframework.stereotype.Component;

import com.jep.condors.gex.search.stage.support.KnobProfileDirection;
import com.jep.condors.gex.search.stage.support.KnobProvider;
import com.jep.condors.gex.search.stage.support.TuningKnobDefinition;

@Component
public final class MarketRegimeKnobs implements KnobProvider {

    private static final String STAGE = "market-regime";

    private MarketRegimeKnobs() {}

    public static final TuningKnobDefinition<Double> VIX_BLOCK_SPOT =
        TuningKnobDefinition.doubleKnob(
            STAGE,
            "vixBlockSpot",
            "VIX spot threshold for chaotic regime",
            List.of(30.0, 32.0, 35.0, 40.0),
            35.0,
            KnobProfileDirection.LOWER_IS_MORE_CONSERVATIVE
        );

    public static final TuningKnobDefinition<Double> VIXP_CALM_MAX =
        TuningKnobDefinition.doubleKnob(
            STAGE,
            "vixPercentileCalmMax",
            "Maximum VIX percentile considered calm",
            List.of(0.50, 0.60, 0.70),
            0.60,
            KnobProfileDirection.LOWER_IS_MORE_CONSERVATIVE
        );

    public static final TuningKnobDefinition<Double> VIXP_VOLATILE_MIN =
        TuningKnobDefinition.doubleKnob(
            STAGE,
            "vixPercentileVolatile",
            "VIX percentile considered volatile",
            List.of(0.70, 0.75, 0.80),
            0.75,
            KnobProfileDirection.LOWER_IS_MORE_CONSERVATIVE
        );

    public static final TuningKnobDefinition<Double> VIXP_CHAOTIC_MIN =
        TuningKnobDefinition.doubleKnob(
            STAGE,
            "vixPercentileChaotic",
            "VIX percentile considered chaotic",
            List.of(0.85, 0.90, 0.95),
            0.90,
            KnobProfileDirection.LOWER_IS_MORE_CONSERVATIVE
        );

    public static final TuningKnobDefinition<Double> PREMIUM_GOOD =
        TuningKnobDefinition.doubleKnob(
            STAGE,
            "premiumGood",
            "Minimum volatility premium for selling options",
            List.of(1.05, 1.10, 1.20),
            1.10,
            KnobProfileDirection.HIGHER_IS_MORE_CONSERVATIVE
        );

    public static final TuningKnobDefinition<Double> PREMIUM_THIN =
        TuningKnobDefinition.doubleKnob(
            STAGE,
            "premiumThin",
            "Volatility premium considered thin",
            List.of(0.85, 0.90, 0.95),
            0.95,
            KnobProfileDirection.HIGHER_IS_MORE_CONSERVATIVE
        );

    public static final TuningKnobDefinition<Double> GEX_STRONG_ABS =
        TuningKnobDefinition.doubleKnob(
            STAGE,
            "gexStrongAbs",
            "Absolute GEX required for strong regime",
            List.of(1_000_000.0, 2_000_000.0, 3_000_000.0),
            3_000_000.0,
            KnobProfileDirection.HIGHER_IS_MORE_CONSERVATIVE
        );

    public static final TuningKnobDefinition<Double> WALL_STRONG =
        TuningKnobDefinition.doubleKnob(
            STAGE,
            "wallStrong",
            "Wall confidence threshold",
            List.of(0.50, 0.60, 0.65, 0.75),
            0.65,
            KnobProfileDirection.HIGHER_IS_MORE_CONSERVATIVE
        );

    public static final TuningKnobDefinition<Double> BREADTH_STRONG =
    	    TuningKnobDefinition.doubleKnob(
    	        STAGE,
    	        "breadthStrong",
    	        "Breadth considered strong",
    	        List.of(0.60, 0.65, 0.70),
    	        0.65,
    	        KnobProfileDirection.HIGHER_IS_MORE_CONSERVATIVE
    	    );
    
    public static final TuningKnobDefinition<Double> BREADTH_WEAK =
    	    TuningKnobDefinition.doubleKnob(
    	        STAGE,
    	        "breadthWeak",
    	        "Breadth considered weak",
    	        List.of(0.25, 0.30, 0.35),
    	        0.30,
    	        KnobProfileDirection.LOWER_IS_MORE_CONSERVATIVE
    	    );
    
    public static final TuningKnobDefinition<Double> IV_SKEW_STRONG =
        TuningKnobDefinition.doubleKnob(
            STAGE,
            "ivSkewStrong",
            "Put/call IV skew ratio (putIV/callIV at ~5% OTM) that restricts the expensive side",
            List.of(1.15, 1.20, 1.30),
            1.20,
            KnobProfileDirection.LOWER_IS_MORE_CONSERVATIVE
        );

    public static final TuningKnobDefinition<Double> SMA_FLAT_PCT =
        TuningKnobDefinition.doubleKnob(
            STAGE,
            "smaFlatPct",
            "SMA30 vs SMA200 flatness threshold",
            List.of(0.003, 0.005, 0.01),
            0.005,
            KnobProfileDirection.LOWER_IS_MORE_CONSERVATIVE
        );
    
    public static final TuningKnobDefinition<Double> VIX_UNLOCK_SPOT =
    	    TuningKnobDefinition.doubleKnob(
    	        STAGE,
    	        "vixUnlockSpot",
    	        "VIX level where chaotic regime unlocks spreads again",
    	        List.of(26.0, 28.0, 30.0),
    	        28.0,
    	        KnobProfileDirection.HIGHER_IS_MORE_CONSERVATIVE
    	    );

    public static final TuningKnobDefinition<Double> SPY_INTRADAY_DROP_BLOCK =
            TuningKnobDefinition.doubleKnob(
                    STAGE,
                    "spyIntradayDropBlock",
                    "SPY intraday decline (as a positive fraction) that triggers chaotic regime. " +
                    "E.g. 0.02 blocks entry when SPY is down ≥2% from prior close. " +
                    "0.0 disables the check.",
                    List.of(0.0, 0.015, 0.020, 0.025, 0.030),
                    0.020,
                    KnobProfileDirection.LOWER_IS_MORE_CONSERVATIVE
            );

}