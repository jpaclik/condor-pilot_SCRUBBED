package com.jep.condors.analytics.learning.scan;

import java.time.LocalDateTime;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Entity
@Table(name = "learning_candidate_snapshot")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class LearningCandidateSnapshotEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /* ======================
     * Identity
     * ====================== */

    @Column(nullable = false)
    private String runId;          // LEARN-<uuid>

    @Column(nullable = false)
    private String symbol;

    @Column(nullable = false)
    private String expiration;

    @Column(nullable = false)
    private LocalDateTime scannedAt;

    /* ======================
     * Stage / outcome label
     * ====================== */

    // Example values: "PREFILTER"
    private String stage;

    @Column(name = "eligible_after_gates", nullable = false)
    private boolean eligibleAfterGates;

    // Compact categorical reasons for ML (e.g. "MISSING_IVR|EARNINGS|CORRELATION")
    @Column(length = 256)
    private String rejectionCodes;

    /* ======================
     * Missing data flags
     * ====================== */

    @Column(nullable = false)
    private boolean missingSpot;

    @Column(nullable = false)
    private boolean missingIvr;

    @Column(nullable = false)
    private boolean missingOptionChain;

    @Column(nullable = false)
    private boolean missingTech;

    /* ======================
     * Market context
     * ====================== */

    private int dte;
    private double underlyingPrice;

    private double ivr;
    private String ivrBucket;

    /* ======================
     * Technical context
     * ====================== */

    private String priceVsSma200;
    private String sma30VsSma200;
    private String rsiBucket;

    /* ======================
     * GEX context
     * ====================== */

    private String gexRegime;
    private boolean gexPositive;
    private int gexClusterCount;

    // NOTE: v1 learning uses wall confidence buckets here.
    // True distance-to-wall may replace or extend this in v2.
    private String nearestPutWallDist;
    private String nearestCallWallDist;

    /* ======================
     * BLOCKED-REASON VECTOR
     * ====================== */

    private boolean blockedByEarnings;
    private boolean blockedByDividend;
    private boolean blockedByRegime;
    private boolean blockedByCorrelation;
    private boolean blockedByLiquidity;
    private boolean blockedByStopCooldown;

    /* ======================
     * Scores
     * ====================== */

    private double rawOptimizerScore;
    private double normalizedScore;

    /* ======================
     * Meta
     * ====================== */

    private String systemVersion;

    /* ======================
     * Outcome enrichment
     * ====================== */

    // TRADED_WIN, TRADED_LOSS, NOT_TRADED — null until expiration has passed and outcome is linked
    private String outcomeLabel;

    private Long linkedPositionId;

    private Double realizedPlPercent;

    private LocalDateTime outcomeLinkedAt;
}
