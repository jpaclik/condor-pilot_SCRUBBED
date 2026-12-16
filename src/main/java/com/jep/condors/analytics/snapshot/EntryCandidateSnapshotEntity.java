package com.jep.condors.analytics.snapshot;

import java.time.Instant;
import java.time.LocalDate;

import com.jep.condors.gex.data.GexBias;
import com.jep.condors.gex.data.GexContext;
import com.jep.condors.gex.open.SpreadTypeDecider;
import com.jep.condors.gex.search.StrategyDecisionResult;
import com.jep.condors.gex.search.TechnicalRegimeSnapshot;
import com.jep.condors.versioning.CondorLogicVersions;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

@Entity
@Table(name = "entry_candidate_snapshot")
@Getter @Setter
public class EntryCandidateSnapshotEntity {

	@PrePersist
	private void prePersist() {
	    if (logicVersion == null) {
	        logicVersion = CondorLogicVersions.LOGIC_VERSION;
	    }
	}

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	protected Long id;

	@Column(name = "user_id", nullable = false)
	private long userId;

	@Enumerated(EnumType.STRING)
	@Column(name = "candidate_source", nullable = false)
	private CandidateSource candidateSource;
	
    /* ===== Logic Versioning ===== */
    @Column(name = "logic_version", nullable = false, length = 32)
    private String logicVersion;

    @Column(name = "trading_window", length = 8)
    private String tradingWindow;   // "ECON", "GEX", or null (legacy/unknown)

	/* ===== Raw technical values at entry ===== */

	@Column(name = "underlying_price")
	private Double underlyingPrice;

	@Column(name = "sma_30")
	private Double sma30;

	@Column(name = "sma_200")
	private Double sma200;

    /* ===== Lifecycle metadata ===== */
	@Column(name = "run_id", nullable = false)
	private String runId;

    @Column(name = "position_id")
    private Long positionId;   // null until opened

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "opened_at")
    private Instant openedAt;
    
    @Column(name = "expiration")
    private LocalDate expiration;
    
    @Column(name = "entry_dte", nullable = false)
    private int entryDte;
    
    @Column(name = "open_order_id")
    private Long openOrderId;
    
    /* ===== Identity ===== */

    @Column(name = "symbol", nullable = false)
    private String symbol;

    @Column(name = "position_type", nullable = false)
    private String positionType;

    /* ===== GEX snapshot (IMMUTABLE) ===== */

    @Column(name = "signed_total_gex", nullable = false)
    private double signedTotalGex;

    @Enumerated(EnumType.STRING)
    @Column(name = "gex_bias", nullable = false, length = 12)
    private GexBias gexBias;
    
    @Column(name = "distance_to_put_wall")
    private Double distanceToPutWall;

    @Column(name = "distance_to_call_wall")
    private Double distanceToCallWall;

    @Column(name = "dominant_wall_side")
    private String dominantWallSide;

    @Column(name = "gex_regime_sticky")
    private boolean gexRegimeSticky;

    @Column(name = "gex_cluster_count")
    private int gexClusterCount;
    
    @Column
    private Double selectedGexScore;
    
    @Column(name = "gex_profile_available")
    private Boolean gexProfileAvailable;
    
    @Column(name = "placement_mode", length = 16)
    private String placementMode;

    @Column(name = "placement_policy_version", length = 32)
    private String placementPolicyVersion;

    @Column(name = "gex_regime_strength")
    private Double gexRegimeStrength;

    @Column(name = "entry_wall_strike")
    private Double entryWallStrike;

    @Column(name = "entry_expected_move")
    private Double entryExpectedMove;

    @Column(name = "entry_wall_confidence_side")
    private Double entryWallConfidenceSide;

    @Column(name = "put_wall_confidence")
    private Double putWallConfidence;

    @Column(name = "call_wall_confidence")
    private Double callWallConfidence;

    @Column(name = "entry_containment_dist_em")
    private Double entryContainmentDistEm;

    @Column(name = "entry_containment_score")
    private Double entryContainmentScore;

    @Column(name = "entry_policy_score")
    private Double entryPolicyScore;

    @Column(name = "entry_short_leg_align_score")
    private Double entryShortLegAlignScore;

    /* ===== Entry Greeks (IMMUTABLE) ===== */

    @Column(name = "entry_short_put_delta")
    private Double entryShortPutDelta;

    @Column(name = "entry_short_call_delta")
    private Double entryShortCallDelta;

    /** Bought (long) leg delta (~0.45 near-ATM) for DEBIT verticals — null for credit. ML feature. */
    @Column(name = "entry_long_leg_delta")
    private Double entryLongLegDelta;

    /* ===== Technical snapshot (IMMUTABLE) ===== */

    private String smaRegime;
    private String rsiBucket;
    private String ivrBucket;
    private String atrBucket;
    private String macdBucket;
    private String adxBucket;

    @Column(name = "sma_50")
    private Double sma50;

    /* ===== Scores (IMMUTABLE) ===== */

    @Column(name = "economic_score", nullable = false)
    private double economicScore;

    @Column(name = "structure_score", nullable = false)
    private double structureScore;

    @Column(name = "blended_score", nullable = false)
    private double blendedScore;
    
    /* ===== Risk normalization ===== */

    @Column(name = "spread_width", nullable = false)
    private double spreadWidth;
    
    /* ===== Machine Learning ===== */

    @Column
    private boolean earningsWithin14Days;

    @Column
    private boolean dividendWithin14Days;

    @Column
    private Long daysToEarnings;

    @Column
    private Long daysToDividend;

    /* ===== Knob snapshot ===== */

    // JSON map of resolved SearchKnobs values at the time this candidate was built.
    // Enables correlating knob settings with outcome labels for empirical tuning.
    @Column(columnDefinition = "TEXT")
    private String knobSnapshot;

    /* ===== Market-level regime context (IMMUTABLE) ===== */

    @Column(name = "market_regime_label", length = 32)
    private String marketRegimeLabel;

    @Column(name = "vix_percentile_bucket", length = 16)
    private String vixPercentileBucket;

    /* ===== Max pain (OI-weighted pin) — ML feature, captured at entry ===== */

    /** OI-weighted max-pain strike for this symbol+expiry at search time. Null when chain has no OI. */
    @Column(name = "max_pain_strike")
    private Double maxPainStrike;

    /** Direction-aware distance from spot to the pin (% of spot); positive = pin threatens the spread.
     *  See {@link com.jep.condors.gex.data.MaxPainCalculator#adversePullPct}. */
    @Column(name = "max_pain_adverse_pull_pct")
    private Double maxPainAdversePullPct;

    /**
     * Normalize the raw event-proximity encoding shared by {@link com.jep.condors.service.CompanyCalendarHelper}
     * (earnings) and {@link com.jep.condors.service.CompanyDividendsHelper} (ex-dividend) into an analysis-ready
     * value. Raw: {@code -1} = event today, {@code 0} = none/unknown, {@code >0} = days out. Normalized:
     * {@code null} = no known event, {@code 0} = today, {@code N} = N days out.
     */
    public static Long normalizeDaysToEvent(Long rawDaysToEvent) {
        if (rawDaysToEvent == null || rawDaysToEvent == 0L) {
            return null;
        }
        return rawDaysToEvent < 0L ? 0L : rawDaysToEvent;
    }

    public static EntryCandidateSnapshotEntity fromDecision(
            String runId,
            String symbol,
            SpreadTypeDecider.Result spreadDecision,
            double spot,
            GexContext gex,
            StrategyDecisionResult sdResult,
            int entryDte,
            LocalDate expiration,
            double economicScore,
            double structureScore,
            double blendedScore,
            CandidateSource source,
            double spreadWidth,
            Double shortPutDelta,
            Double shortCallDelta,

            String placementMode,
            String placementPolicyVersion,
            Double gexRegimeStrength,
            Double entryWallStrike,
            Double entryExpectedMove,
            Double entryWallConfidenceSide,
            Double entryContainmentDistEm,
            Double entryContainmentScore,
            Double entryPolicyScore,
            Double entryShortLegAlignScore
    ) {
        EntryCandidateSnapshotEntity e = fromDecision(
                runId, symbol, spreadDecision, spot, gex, sdResult, entryDte, expiration,
                economicScore, structureScore, blendedScore, source, spreadWidth, shortPutDelta, shortCallDelta
        );

        e.setPlacementMode(placementMode);
        e.setPlacementPolicyVersion(placementPolicyVersion);
        e.setGexRegimeStrength(gexRegimeStrength);

        e.setEntryWallStrike(entryWallStrike);
        e.setEntryExpectedMove(entryExpectedMove);
        e.setEntryWallConfidenceSide(entryWallConfidenceSide);

        e.setEntryContainmentDistEm(entryContainmentDistEm);
        e.setEntryContainmentScore(entryContainmentScore);
        e.setEntryPolicyScore(entryPolicyScore);
        e.setEntryShortLegAlignScore(entryShortLegAlignScore);

        return e;
    }

    // OLD version
    public static EntryCandidateSnapshotEntity fromDecision(
    	    String runId,
    	    String symbol,
    	    SpreadTypeDecider.Result spreadDecision,
    	    double spot,
    	    GexContext gex,
    	    StrategyDecisionResult sdResult,
    	    int entryDte,
    	    LocalDate expiration,
    	    double economicScore,
    	    double structureScore,
    	    double blendedScore,
    	    CandidateSource source,
    	    double spreadWidth,
    	    Double shortPutDelta,
    	    Double shortCallDelta
    	)
    {
        EntryCandidateSnapshotEntity e = new EntryCandidateSnapshotEntity();

        e.setRunId(runId);
        e.setPositionId(null);
        e.setCreatedAt(Instant.now());
        e.setEntryDte(entryDte);
        e.setExpiration(expiration);
        e.setSymbol(symbol);
        e.setPositionType(spreadDecision.decision.name());
        
        e.setCandidateSource(source);
        e.setSpreadWidth(spreadWidth);
        e.setEntryShortPutDelta(shortPutDelta);
        e.setEntryShortCallDelta(shortCallDelta);

        /* =========================
         * GEX snapshot
         * ========================= */

        e.setSignedTotalGex(gex.signedTotalGex());
        e.setGexBias(gex.bias());
        e.setDistanceToPutWall(gex.putWallDistanceRatioSigned());
        e.setDistanceToCallWall(gex.callWallDistanceRatioSigned());
        e.setDominantWallSide(gex.dominantSide().orElse("NONE"));
        e.setGexClusterCount(gex.clusterCount());
        e.setSelectedGexScore(gex.dominantWallConfidence());
        e.setPutWallConfidence(gex.putWallConfidence());
        e.setCallWallConfidence(gex.callWallConfidence());
        e.setGexProfileAvailable(false);


        /* =========================
         * Technical snapshot
         * ========================= */
		TechnicalRegimeSnapshot tech = sdResult.technicalRegime();
        e.setSmaRegime(tech.smaRegime());
        e.setRsiBucket(tech.rsiBucket());
        e.setIvrBucket(tech.ivrBucket());
        e.setAtrBucket(tech.atrBucket());
        e.setMacdBucket(tech.macdBucket());
        e.setAdxBucket(tech.adxBucket());
        e.setUnderlyingPrice(spot);
        e.setSma30(Double.isFinite(tech.sma30()) ? tech.sma30() : null);
        e.setSma50(Double.isFinite(tech.sma50()) ? tech.sma50() : null);
        e.setSma200(Double.isFinite(tech.sma200()) ? tech.sma200() : null);

        /* =========================
         * Scores
         * ========================= */

        e.setEconomicScore(clamp01(economicScore));
        e.setStructureScore(clamp01(structureScore));
        e.setBlendedScore(clamp01(blendedScore));
        
        /* =========================
         * Logic version
         * ========================= */

        e.setLogicVersion(CondorLogicVersions.LOGIC_VERSION);        
        return e;
    }
    
    public static String toVixBucket(Double vixPercentile) {
        if (vixPercentile == null) return null;
        if (vixPercentile < 0.33) return "LOW";
        if (vixPercentile < 0.66) return "MEDIUM";
        if (vixPercentile < 0.80) return "HIGH";
        return "EXTREME";
    }

    private static double clamp01(double v) {
        if (!Double.isFinite(v)) return 0.0;
        if (v < 0.0) return 0.0;
        if (v > 1.0) return 1.0;
        return v;
    }
}

