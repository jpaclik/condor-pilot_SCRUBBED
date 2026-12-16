package com.jep.condors.analytics.learning;

import com.jep.condors.gex.data.GexBias;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Entity
@Table(name = "position_learning_record")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class PositionLearningRecord {

    @Id
    @Column(name = "position_id")
    private Long positionId;

    @Column(name = "user_id", nullable = false)
    private long userId;

    /* ======================
     * Identity & Lifecycle
     * ====================== */

    private String symbol;

    private int dteAtOpen;
    private int dteAtClose;
    private int daysHeld;

    /* ======================
     * Structure at Entry
     * ====================== */

    private int putWidth;
    private int callWidth;

    private double netCredit;
    private double maxLoss;
    private double rewardRiskRatio;

    private double shortPutDeltaAtOpen;
    private double shortCallDeltaAtOpen;

    /* ======================
     * Tech Context at Entry
     * ====================== */

    private String smaRegimeAtOpen;
    private String rsiBucketAtOpen;
    private String ivrBucketAtOpen;
    private String atrPercentileBucket;

    private String priceVsSma200;
    private String sma30VsSma200;

    /* ======================
     * GEX Context at Entry
     * ====================== */

    @Enumerated(EnumType.STRING)
    @Column(name = "gex_regime_at_open", length = 12)
    private GexBias gexRegimeAtOpen;    
    
    private boolean gexRegimeSticky;

    private String dominantPutWallDist;
    private String dominantCallWallDist;

    private String putWallStrength;
    private String callWallStrength;

    private int gexClusterCount;

    /* ======================
     * Lifecycle Path Flags
     * ====================== */

    private boolean touchedPutSide;
    private boolean touchedCallSide;

    private boolean breachedPutWall;
    private boolean breachedCallWall;

    private boolean deltaExceededThreshold;
    private boolean gexRegimeFlipped;

    private double maxDrawdownPct;

    /* ======================
     * Defense Summary
     * ====================== */

    private int rollCountTotal;
    private int rollCountPut;
    private int rollCountCall;

    private String firstDefenseType;
    private String firstDefenseTrigger;
    private int firstDefenseDte;

    private double totalRollCredit;
    private double largestSingleRollCredit;

    private boolean closedEarly;

    /* ======================
     * Outcome
     * ====================== */

    private String outcomeType;
    private double pnlAbs;
    private double pnlPctOfCredit;

    private boolean expiredWorthless;
    private boolean maxLossHit;
    private boolean profitTargetHit;

    /* ======================
     * Regret / Evaluation
     * ====================== */

    private boolean shouldHaveRolledEarlier;
    private boolean rolledTooEarly;
    private boolean heldTooLong;

    private double profitLeftOnTablePct;
    private int regretScore;

    /* ======================
     * Meta
     * ====================== */

    private String systemVersion;
    private String scoringModelVersion;
    private String tradingWindow;
    
    /* ======================
     * Entry Scores
     * ====================== */
    
    private double economicScore;
    private double structureScore;
    private double blendedScore;
}
