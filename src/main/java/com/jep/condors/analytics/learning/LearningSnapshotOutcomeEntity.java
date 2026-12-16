package com.jep.condors.analytics.learning;

import java.time.Instant;
import java.time.LocalDateTime;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Entity
@Table(
    name = "learning_snapshot_outcome",
    uniqueConstraints = @UniqueConstraint(columnNames = {"snapshot_id", "shadow_trade_id"})
)
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class LearningSnapshotOutcomeEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "user_id", nullable = false)
    private long userId;

    /* ======================
     * Source references
     * ====================== */

    @Column(name = "snapshot_id", nullable = false)
    private Long snapshotId;

    @Column(name = "shadow_trade_id", nullable = false)
    private Long shadowTradeId;

    /* ======================
     * Trade identity
     * ====================== */

    @Column(nullable = false)
    private String symbol;

    @Column(nullable = false)
    private String expiration;

    @Column(nullable = false)
    private String strategy;

    @Column(nullable = false)
    private LocalDateTime scannedAt;

    @Column(nullable = false)
    private Instant alertedAt;

    private Instant resolvedAt;

    private int dte;

    /* ======================
     * Meta
     * ====================== */

    @Column(name = "trading_window", length = 8)
    private String tradingWindow;

    /* ======================
     * Snapshot features (inputs)
     * ====================== */

    private String ivrBucket;
    private String gexRegime;
    private String sma30VsSma200;
    private String priceVsSma200;
    private String rsiBucket;

    private double rawOptimizerScore;
    private double normalizedScore;

    /* ======================
     * Shadow trade labels (outputs)
     * ====================== */

    private String shadowTradeOutcome;

    private Double finalPnlPct;
    private Double maxProfitPct;
    private Double maxDrawdownPct;

    private Boolean wouldHaveHitProfitTarget;
    private Boolean wouldHaveHitStopLoss;
    private Boolean wouldHaveRequiredRoll;
}
