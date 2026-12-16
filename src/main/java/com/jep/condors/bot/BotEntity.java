package com.jep.condors.bot;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Entity
@Table(name = "bot")
@Getter @Setter
@NoArgsConstructor
public class BotEntity {

    public static final long BOT_USER_ID_BASE = 700L;

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** FK to user_profile.id — the owner of this bot. */
    @Column(name = "user_profile_id", nullable = false)
    private Long userProfileId;

    @Column(name = "name", nullable = false, length = 64)
    private String name;

    @Enumerated(EnumType.STRING)
    @Column(name = "search_profile", nullable = false, length = 16)
    private BotSearchProfile searchProfile;

    /** Minimum blended score required to open a position. Range: 0.55–0.65. */
    @Column(name = "score_threshold", nullable = false)
    private double scoreThreshold = 0.62;

    /** Maximum total open positions allowed at any time. Range: 5–20. */
    @Column(name = "max_open_positions", nullable = false)
    private int maxOpenPositions = 10;

    /** Maximum positions to open from a single search run. Range: 1–3. */
    @Column(name = "max_positions_per_search", nullable = false)
    private int maxPositionsPerSearch = 1;

    /**
     * Multiplier applied to the search-recommended contract count.
     * Range: 1–3. E.g. recommendation=2, multiplier=3 → 6 contracts opened.
     */
    @Column(name = "contract_multiplier", nullable = false)
    private int contractMultiplier = 1;

    /**
     * Simulated slippage as a percentage below mid-price.
     * Allowed values: 0, 5, 10, 15.
     * Opening credit = mid × (1 - slippagePct / 100.0).
     */
    @Column(name = "slippage_pct", nullable = false)
    private int slippagePct = 0;

    /** Whether this bot is currently active. Defaults to false on creation. */
    @Column(name = "active", nullable = false)
    private boolean active = false;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    /** Set when active is first flipped to true. Not reset on deactivation. */
    @Column(name = "activated_at")
    private Instant activatedAt;

    /**
     * Count of distinct calendar days this bot has executed during an ECON or GEX window.
     * Incremented by the scheduler — one increment per new calendar day with at least one run.
     */
    @Column(name = "window_days_active", nullable = false)
    private int windowDaysActive = 0;

    /**
     * The date of the most recent scheduler run for this bot (used to detect new calendar days
     * for windowDaysActive increment logic).
     */
    @Column(name = "last_run_date")
    private java.time.LocalDate lastRunDate;

    /**
     * Minimum number of consecutive 30-min scheduler runs a candidate must appear above
     * the score threshold before this bot will open a position.
     * 1 = open immediately (no anti-spike guard), 2+ = require prior sightings.
     * Resets to 0 if the candidate drops below threshold between runs.
     */
    @Column(name = "min_persistence_runs", nullable = false, columnDefinition = "INT NOT NULL DEFAULT 2")
    private int minPersistenceRuns = 2;

    /**
     * Comma-separated GEX bias values this bot will open positions in.
     * Allowed tokens: BULLISH, BEARISH, NEUTRAL.
     * Null or blank = no filter (all biases accepted).
     * Example: "NEUTRAL" — bot only opens in NEUTRAL GEX regimes.
     */
    @Column(name = "allowed_gex_biases", length = 64)
    private String allowedGexBiases;

    /** Virtual userId for this bot: 700 + id. Used for position tracking and defense. */
    public long userId() {
        if (id == null) throw new IllegalStateException("Bot id not yet assigned");
        return BOT_USER_ID_BASE + id;
    }
}
