package com.jep.condors.candidate.watch;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Entity
@Table(
    name = "exceptional_candidate_alert",
    indexes = {
        @Index(name = "idx_exceptional_alert_entry_snap", columnList = "entry_candidate_snapshot_id"),
        @Index(name = "idx_exceptional_alert_symbol_strategy", columnList = "symbol,strategy"),
        @Index(name = "idx_exceptional_alert_alerted_at", columnList = "alerted_at")
    }
)
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class ExceptionalCandidateAlertEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "user_id", nullable = false)
    private long userId;

    /* ======================
     * Join anchors
     * ====================== */

    @Column(name = "entry_candidate_snapshot_id", nullable = false)
    private Long entryCandidateSnapshotId;

    @Column(nullable = false, length = 16)
    private String symbol;

    @Column(nullable = false, length = 16)
    private String strategy;

    /* ======================
     * Scores
     * ====================== */

    @Column(nullable = false)
    private double rawCompositeScore;

    @Column(nullable = false)
    private double boostedScore;

    /* ======================
     * Persistence context
     * ====================== */

    @Column(nullable = false)
    private int persistenceCount;

    @Column(nullable = false)
    private int requiredPersistence;

    /* ======================
     * Timing
     * ====================== */

    @Column(nullable = false)
    private Instant firstSeenAt;

    @Column(nullable = false)
    private Instant lastSeenAt;

    @Column(name = "alerted_at", nullable = false)
    private Instant alertedAt;

    @Column(nullable = false)
    private int dteAtAlert;

    /* ======================
     * Meta
     * ====================== */

    @Column(nullable = false, length = 32)
    private String systemVersion;

    @Column(nullable = false, length = 16)
    private String alertVersion;
}

