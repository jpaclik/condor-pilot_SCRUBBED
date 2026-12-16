package com.jep.condors.analytics.shadow;

import java.time.Instant;
import java.time.LocalDate;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;

import lombok.Getter;
import lombok.Setter;

@Entity
@Table(
    name = "shadow_trade",
    indexes = {
        @Index(name = "idx_shadow_trade_candidate", columnList = "entry_candidate_snapshot_id"),
        @Index(name = "idx_shadow_trade_symbol_exp", columnList = "symbol, expiration"),
        @Index(name = "idx_shadow_trade_alerted_at", columnList = "alerted_at"),
        @Index(name = "idx_shadow_trade_outcome", columnList = "outcome")
    }
)
@Getter
@Setter
public class ShadowTradeEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "user_id", nullable = false)
    private long userId;

    /* ======================
     * Anchor to candidate
     * ====================== */

    @Column(name = "entry_candidate_snapshot_id", nullable = false)
    private Long entryCandidateSnapshotId;

    @Column(name = "logic_version", nullable = false, length = 128)
    private String logicVersion;

    /* ======================
     * Trade identity
     * ====================== */

    @Column(name = "symbol", nullable = false, length = 16)
    private String symbol;

    @Column(name = "expiration", nullable = false)
    private LocalDate expiration;

    @Column(name = "strategy", nullable = false, length = 16)
    private String strategy; // IC, PUT_VERTICAL, CALL_VERTICAL

    @Column(name = "short_put_strike")
    private Double shortPutStrike;

    @Column(name = "long_put_strike")
    private Double longPutStrike;

    @Column(name = "short_call_strike")
    private Double shortCallStrike;

    @Column(name = "long_call_strike")
    private Double longCallStrike;

    @Column(name = "spread_width")
    private Double spreadWidth;

    @Column(name = "entry_dte")
    private Integer entryDte;

    /* ======================
     * Alert context
     * ====================== */

    @Column(name = "alerted_at", nullable = false)
    private Instant alertedAt;

    @Column(name = "alert_score")
    private Double alertScore; // unified / composite score at alert time

    @Column(name = "confidence_score")
    private Double confidenceScore; // optional, future use

    /* ======================
     * Shadow lifecycle
     * ====================== */

    @Enumerated(EnumType.STRING)
    @Column(name = "state", nullable = false, length = 16)
    private ShadowTradeState state;

    @Column(name = "resolved_at")
    private Instant resolvedAt;

    @Enumerated(EnumType.STRING)
    @Column(name = "outcome", length = 24)
    private ShadowTradeOutcome outcome;

    /* ======================
     * Outcome metrics
     * ====================== */

    @Column(name = "max_profit_pct")
    private Double maxProfitPct;

    @Column(name = "max_drawdown_pct")
    private Double maxDrawdownPct;

    @Column(name = "final_pnl_pct")
    private Double finalPnlPct;

    // P&L (% of credit) at the first cycle the drawdown breached the stop threshold — i.e. what a
    // mechanical stop would have locked in. Recorded as an observation while the trade keeps running
    // to expiry, so final_pnl_pct can independently capture the held-to-expiry outcome.
    @Column(name = "stop_point_pnl_pct")
    private Double stopPointPnlPct;

    @Column(name = "would_have_hit_profit_target")
    private Boolean wouldHaveHitProfitTarget;

    @Column(name = "would_have_hit_stop_loss")
    private Boolean wouldHaveHitStopLoss;

    @Column(name = "would_have_required_roll")
    private Boolean wouldHaveRequiredRoll;

}
