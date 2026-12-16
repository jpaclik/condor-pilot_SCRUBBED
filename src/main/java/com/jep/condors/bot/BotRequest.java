package com.jep.condors.bot;

import lombok.Data;

@Data
public class BotRequest {

    private String name;
    private BotSearchProfile searchProfile;
    private double scoreThreshold = 0.62;
    private int maxOpenPositions = 10;
    private int maxPositionsPerSearch = 1;
    private int contractMultiplier = 1;
    /** Must be one of: 0, 5, 10, 15 */
    private int slippagePct = 0;
    /** Minimum consecutive runs above threshold before opening. Range: 1–5. */
    private int minPersistenceRuns = 2;

    /**
     * Comma-separated GEX bias allowlist (BULLISH, BEARISH, NEUTRAL).
     * Null or blank = no filter.
     */
    private String allowedGexBiases;
}
