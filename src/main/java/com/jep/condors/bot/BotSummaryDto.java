package com.jep.condors.bot;

import lombok.Builder;
import lombok.Data;

@Data
@Builder
public class BotSummaryDto {

    private Long id;
    private Long userProfileId;
    private String name;
    private BotSearchProfile searchProfile;
    private double scoreThreshold;
    private int maxOpenPositions;
    private int maxPositionsPerSearch;
    private int contractMultiplier;
    private int slippagePct;
    private boolean active;
    private int minPersistenceRuns;
    private String allowedGexBiases;
    /** Computed userId for this bot: 700 + id. Used by the UI to construct ?userId=N URLs. */
    private long botUserId;

    /** "ECON Window" | "GEX Window" | "Dormant" | "Inactive" */
    private String currentState;

    private int openPositions;

    /** e.g. "AGGRESSIVE | ≥0.62 | Max:10 | 1x | 0% slip" */
    private String configSummary;

    private int calendarDays;
    private int windowDays;

    private double totalPlDollars;
    private int positionsOpened;
    private int positionsClosed;

    /** 0.0–1.0, or null when no closed positions exist yet. */
    private Double winRate;

    private Double maxProfit;
    private Double maxDrawdown;
}
