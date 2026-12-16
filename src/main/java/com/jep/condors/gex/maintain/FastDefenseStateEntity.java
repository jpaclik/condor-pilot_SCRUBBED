package com.jep.condors.gex.maintain;

import java.time.Instant;
import java.time.LocalDate;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * Persists fast-defense state across restarts.
 * Mirrors the fields of FastDefenseState plus lastAlertSentAt from ManageTextAlerts.
 *
 * Written on every FastDefenseStateRepository.save() call.
 * Loaded into the in-memory cache on application startup.
 */
@Entity
@Table(name = "fast_defense_state")
@Data
@NoArgsConstructor
public class FastDefenseStateEntity {

    /** Matches the positionId used throughout the defense system. */
    @Id
    @Column(name = "position_id")
    private int positionId;

    @Column(name = "user_id", nullable = false)
    private long userId;

    // ── Escalation timer ──────────────────────────────────────────────────────

    /** When the position first entered WARN or worse. Null = not currently in WARN window. */
    @Column(name = "warn_since")
    private Instant warnSince;

    /** When DANGER was last cleared. Drives the downgrade hysteresis cooloff. */
    @Column(name = "danger_cleared_at")
    private Instant dangerClearedAt;

    // ── Roll tracking ─────────────────────────────────────────────────────────

    /** Timestamp of the last roll action. Drives cooldown enforcement. */
    @Column(name = "last_roll_at")
    private Instant lastRollAt;

    /** Number of rolls executed on rollDate. Drives daily cap enforcement. */
    @Column(name = "rolls_today")
    private int rollsToday;

    /** Trading date associated with rollsToday. Resets counter on date change. */
    @Column(name = "roll_date")
    private LocalDate rollDate;

    // ── Edge loss confirmation ────────────────────────────────────────────────

    /** Two-step edge-loss confirmation flag. True = first sighting seen. */
    @Column(name = "edge_loss_seen_once")
    private boolean edgeLossSeenOnce;

    // ── Text alert throttling ─────────────────────────────────────────────────

    /** Last time a text alert was sent for this position. From ManageTextAlerts. */
    @Column(name = "last_alert_sent_at")
    private Instant lastAlertSentAt;

    // ── Bookkeeping ───────────────────────────────────────────────────────────

    @Column(name = "updated_at")
    private Instant updatedAt;
}
