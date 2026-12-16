package com.jep.condors.analytics.outcome;

import java.time.Instant;

import com.jep.condors.gex.data.GexBias;
import com.jep.condors.gex.data.GexContext;
import com.jep.condors.gex.defence.EdgeLossSeverity;
import com.jep.condors.gex.open.PositionMode;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Data;
import lombok.NoArgsConstructor;

@Entity
@Table(name = "position_outcome")
@Data
@NoArgsConstructor
public class PositionOutcomeEntity {

    /* ============================================================
     * Identity & Classification
     * ============================================================ */

    @Id
    @Column(name = "position_id", nullable = false)
    private Long positionId;

    @Column(name = "user_id", nullable = false)
    private long userId;

    @Column(name = "underlying_symbol", nullable = false, length = 12)
    private String underlyingSymbol;

    @Enumerated(EnumType.STRING)
    @Column(name = "strategy_type", nullable = false, length = 16)
    private StrategyType strategyType;
    
    @Column(name = "logic_version", nullable = false, length = 32)
    private String logicVersion;
    
    @Column(name = "outcome_version", nullable = false, length = 16)
    private String outcomeVersion;

    @Column(name = "trading_window", length = 8)
    private String tradingWindow;

    /* ============================================================
     * Entry Characteristics (Immutable)
     * ============================================================ */

    @Column(name = "entry_timestamp", nullable = false)
    private Instant entryTimestamp;

    @Column(name = "entry_dte", nullable = false)
    private int entryDte;

    @Column(name = "spread_width", nullable = false)
    private double spreadWidth;

    @Column(name = "contracts", nullable = false)
    private int contracts;

    @Column(name = "initial_credit", nullable = false)
    private double initialCredit;

    @Column(name = "max_risk", nullable = false)
    private double maxRisk;

    /** CREDIT (default) or DEBIT — drives the max_risk basis in post-processing. */
    @Enumerated(EnumType.STRING)
    @Column(name = "position_mode", length = 8)
    private PositionMode positionMode = PositionMode.CREDIT;

    /* ============================================================
     * Exit Outcome
     * ============================================================ */

    @Column(name = "exit_timestamp", nullable = false)
    private Instant exitTimestamp;

    @Column(name = "time_in_trade_minutes", nullable = false)
    private int timeInTradeMinutes;

    @Column(name = "realized_pl_dollars", nullable = false)
    private double realizedPlDollars;

    @Column(name = "realized_pl_percent", nullable = false)
    private double realizedPlPercent;

    @Enumerated(EnumType.STRING)
    @Column(name = "exit_reason", nullable = false, length = 24)
    private ExitReason exitReason;

    /* ============================================================
     * Roll & Defense Statistics
     * ============================================================ */

    @Column(name = "roll_count", nullable = false)
    private int rollCount;

    @Column(name = "max_delta_breach")
    private Double maxDeltaBreach;

    @Column(name = "max_gamma_exposure")
    private Double maxGammaExposure;

    /* ============================================================
     * Entry Snapshot — Scores
     * ============================================================ */

    @Column(name = "economic_score", nullable = false)
    private double economicScore;

    @Column(name = "structure_score", nullable = false)
    private double structureScore;

    @Column(name = "blended_score", nullable = false)
    private double blendedScore;
    
    @Column(name = "composite_score", nullable = false)
    private double compositeScore;
    
    /* ============================================================
     * Entry Snapshot — GEX
     * ============================================================ */

    @Column(name = "signed_total_gex", nullable = false)
    private double signedTotalGex;

    @Enumerated(EnumType.STRING)
    @Column(name = "gex_bias", nullable = false, length = 12)
    private GexBias gexBias;

    @Column(name = "distance_to_put_wall")
    private Double distanceToPutWall;

    @Column(name = "distance_to_call_wall")
    private Double distanceToCallWall;
    
    /* ============================================================
     * Entry Snapshot — GEX (Extended Canonical)
     * ============================================================ */

    @Column(name = "put_wall_confidence")
    private Double putWallConfidence;

    @Column(name = "call_wall_confidence")
    private Double callWallConfidence;

    @Column(name = "cluster_count")
    private Integer clusterCount;

    @Column(name = "regime_sticky")
    private Boolean regimeSticky;    

    /* ============================================================
     * Entry Snapshot — Technical Regime
     * ============================================================ */

    @Enumerated(EnumType.STRING)
    @Column(name = "sma_regime", nullable = false, length = 16)
    private SmaRegime smaRegime;

    @Enumerated(EnumType.STRING)
    @Column(name = "rsi_bucket", nullable = false, length = 16)
    private RsiBucket rsiBucket;

    @Enumerated(EnumType.STRING)
    @Column(name = "ivr_bucket", nullable = false, length = 16)
    private IvrBucket ivrBucket;

    @Enumerated(EnumType.STRING)
    @Column(name = "atr_percentile_bucket", nullable = false, length = 16)
    private AtrPercentileBucket atrPercentileBucket;

    @Column(name = "vix_percentile_bucket", length = 16)
    private String vixPercentileBucket;

    /* ============================================================
     * Entry Snapshot — Greeks
     * ============================================================ */

    @Column(name = "short_put_delta")
    private Double shortPutDelta;

    @Column(name = "short_call_delta")
    private Double shortCallDelta;

    /* ============================================================
     * Risk Flags
     * ============================================================ */

    @Column(name = "earnings_within_trade", nullable = false)
    private boolean earningsWithinTrade;

    @Column(name = "dividend_within_trade", nullable = false)
    private boolean dividendWithinTrade;
    
    /* ============================================================
     * Position's edge is lost
     * ============================================================ */
    
    @Column(name = "edge_lost")
    private Boolean edgeLost;

    @Enumerated(EnumType.STRING)
    @Column(name = "edge_loss_severity", length = 16)
    private EdgeLossSeverity edgeLossSeverity;

    @Column(name = "edge_loss_reason", length = 64)
    private String edgeLossReason;
    
    /* ============================================================
     * Post-Processing Metadata
     * ============================================================ */

    @Column(name = "post_processed", nullable = false)
    private boolean postProcessed = false;

    @Column(name = "post_processed_at")
    private Instant postProcessedAt;

    /* ============================================================
     * Derived Outcome Flags (learning-grade)
     * ============================================================ */

    /**
     * Position exited early relative to its expected lifecycle
     * (currently defined as < ~35% of a nominal 30D trade duration).
     */
    @Column(name = "early_exit")
    private Boolean earlyExit;

    /**
     * Exit was driven by defensive logic rather than natural expiration
     * or profit-taking (e.g. STOP_LOSS or detected loss of edge).
     */
    @Column(name = "defensive_exit")
    private Boolean defensiveExit;

    /**
     * Position reached roll exhaustion — repeated roll recommendations
     * combined with multiple executed rolls without recovery.
     */
    @Column(name = "roll_exhausted")
    private Boolean rollExhausted;

    /**
     * Total minutes the position spent at WARN risk level or higher
     * across its monitored lifetime.
     */
    @Column(name = "minutes_in_warn")
    private Integer minutesInWarn;

    /**
     * Total minutes the position spent specifically in DANGER risk state.
     */
    @Column(name = "minutes_in_danger")
    private Integer minutesInDanger;

    /**
     * Minutes from trade entry until the first transition into WARN.
     * Null if WARN was never reached.
     */
    @Column(name = "first_warn_minutes_from_entry")
    private Integer firstWarnMinutes;

    /**
     * Minutes from trade entry until the first transition into DANGER.
     * Null if DANGER was never reached.
     */
    @Column(name = "first_danger_minutes_from_entry")
    private Integer firstDangerMinutes;

    /**
     * Minutes from trade entry until the system first detected
     * a structural loss of edge.
     */
    @Column(name = "minutes_to_edge_loss")
    private Integer minutesToEdgeLoss;

    /**
     * Worst (most severe) edge-loss severity observed during the
     * lifetime of the position.
     */
    @Enumerated(EnumType.STRING)
    @Column(name = "max_edge_loss_severity", length = 16)
    private EdgeLossSeverity maxEdgeLossSeverity;

    /**
     * Number of times the system's recommended action (PUT/CALL)
     * changed over the life of the position.
     * High values indicate noisy or unstable decision logic.
     */
    @Column(name = "decision_flip_count")
    private Integer decisionFlipCount;

    /**
     * System recommended a defensive action (ROLL or CLOSE),
     * but no corresponding execution was observed.
     * Useful for distinguishing logic issues from execution constraints.
     */
    @Column(name = "action_recommended_but_not_executed")
    private Boolean actionRecommendedButNotExecuted;

    /* ============================================================
     * Profit Target Execution Telemetry
     * ============================================================ */

    /**
     * Timestamp when hitTargetProfit was first detected for this position.
     * Null if the position closed for reasons other than profit target.
     */
    @Column(name = "profit_target_triggered_at")
    private Instant profitTargetTriggeredAt;

    /**
     * Actual close cost per contract minus the spread mark at trigger time.
     * Negative = filled better than mid (favorable slippage).
     * Null if position did not exit via profit target.
     */
    @Column(name = "fill_mid_delta")
    private Double fillMidDelta;

    /* ============================================================
     * Defense Quality Scoring
     * ============================================================ */

    /**
     * Composite score (0–100) representing how well the system
     * managed risk for this position, independent of P/L.
     */
    @Column(name = "defense_quality_score")
    private Integer defenseQualityScore;

    /**
     * Human-readable explanation of why defense quality was
     * penalized (ordered by severity).
     */
    @Column(name = "defense_quality_breakdown", length = 512)
    private String defenseQualityBreakdown;
    
    public void applyGexSnapshot(GexContext gex) {

        this.signedTotalGex = gex.signedTotalGex();

        this.gexBias = gex.bias();
        this.distanceToPutWall = gex.putWallDistanceRatioSigned();
        this.distanceToCallWall = gex.callWallDistanceRatioSigned();

        this.putWallConfidence = gex.putWallConfidence();
        this.callWallConfidence = gex.callWallConfidence();

        this.clusterCount = gex.clusterCount();
        this.regimeSticky = gex.regimeSticky();
    }

}
