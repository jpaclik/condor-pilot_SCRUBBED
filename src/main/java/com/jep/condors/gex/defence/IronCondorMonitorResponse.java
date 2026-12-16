package com.jep.condors.gex.defence;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.jep.condors.analytics.snapshot.PositionGexSnapshotEntity;
import com.jep.condors.analytics.snapshot.PositionTechSnapshotEntity;
import com.jep.condors.data.SpreadWithNumbers;
import com.jep.condors.gex.data.GexBias;
import com.jep.condors.gex.open.PositionMode;
import com.jep.condors.versioning.CondorLogicVersions;
import com.jep.tw.shared.data.tasty.positions.PositionItem;
import com.jep.tw.shared.data.tradier.Option;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Transient;
import lombok.Getter;
import lombok.Setter;
import lombok.extern.slf4j.Slf4j;

@Entity
@Getter
@Setter
@Slf4j
public class IronCondorMonitorResponse {
	
	@PrePersist
	private void prePersist() {
	    if (capturedAt == null) {
	        capturedAt = Instant.now();
	    }
	    if (logicVersion == null || logicVersion.isBlank()) {
	        logicVersion = CondorLogicVersions.LOGIC_VERSION;
	    }

	    if (overallRisk == null) {
	        overallRisk = RiskLevel.OK;
	    }
	    if (putRisk == null) {
	        putRisk = RiskLevel.OK;
	    }
	    if (callRisk == null) {
	        callRisk = RiskLevel.OK;
	    }
	    if (positionMode == null) {
	        positionMode = PositionMode.CREDIT;
	    }
	}
	
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
	protected Long id;
    
    @Column(nullable = false)
    private Instant capturedAt;
    
    @Column(name = "logic_version", nullable = false, length = 32)
    private String logicVersion;
	
	private String timestamp;
	private String underlyingSymbol;
	private String expDate;
	private int numberContracts;
	private int dte;
	private float currentUnderlyingPrice;
	private int positionId;
	
	@Transient
	@JsonProperty("legs")
	private List<PositionItem> legs;

	/** Next monthly expiration (≥21 DTE) available for date rolls. Null if none found. */
	@Transient
	private String nextExpDate;
    
	private boolean hasCallSpread;
	private boolean hasPutSpread;
	
	@Transient
	private SpreadWithNumbers rollToPutSpread;		// Best spread to roll to - from VerticalSpreadScorer
	@Transient
	private SpreadWithNumbers rollToCallSpread;
	@Transient
	private List<SpreadWithNumbers> rollToPutSpreadCandidates;
	@Transient
	private List<SpreadWithNumbers> rollToCallSpreadCandidates;
	
	private String spreadDecisionPut;				// N/A, HOLD, ROLL, PROFIT_TARGET or CLOSE
	private String spreadDecisionCall;				// N/A, HOLD, ROLL, PROFIT_TARGET or CLOSE
	
    private boolean hitTargetProfit;
    private double currentProfitDollars;			// For the contract
    private double currentProfitPct;
    private double currentPositionValue;			// Per share
    private Double riskPctOfOpeningCredit;
    
    private Boolean edgeLost;
    private EdgeLossSeverity edgeLossSeverity;
    private String edgeLossReason;
    private Instant edgeLostAt;
    
    // === PROFIT TARGET EXECUTION TRACKING ===
    private Instant lastProfitCloseAttemptAt;
    private int profitCloseAttemptCount;

    private boolean profitTargetExecutionEscalated;

    /** Timestamp when hitTargetProfit was first detected. Null until first trigger. */
    private Instant profitTargetTriggeredAt;

    /** Per-contract spread mark value (currentPositionValue) at the moment profitTargetTriggeredAt was stamped. */
    private Double profitTargetMidAtTrigger;

    // === EMERGENCY CLOSE TRACKING ===
    /** True if this position's emergency close escalated to MARKET mode after 90 s. */
    private boolean emergencyMarketEscalated;

	// Current position Options. A condor will have all four populated.
	// A vertical spread will only have two populated, and the other two null.
    @Transient
	private Option longPutOption;
    @Transient
	private Option shortPutOption;
    @Transient
	private Option shortCallOption;
    @Transient
	private Option longCallOption;

    // Call Leg Metrics
    private double deltaCall;					// Greeks for the short leg
    private double thetaCall;
    private double gammaCall;
    private double vegaCall;
    private double otmPercentCall;
    private double spreadValueCall;
    private double bidAskPercentCall;
    private int openInterestCall;
    private double gammaChangeCall;

    // Put Leg Metrics
    private double deltaPut;					// Greeks for the short leg
    private double thetaPut;
    private double gammaPut;
    private double vegaPut;
    private double otmPercentPut;
    private double spreadValuePut;
    private double bidAskPercentPut;
    private int openInterestPut;
    private double gammaChangePut;

    public enum ExitTrigger {
        NONE,
        CAPITAL,
        PROFIT_TARGET,
        STOP_LOSS,
        RISK,
        /** Position was closed via the manual Emergency Close panel (panic exit). */
        EMERGENCY,
        /**
         * A high-impact macro event (FOMC or CPI) falls within 3 days of expiration
         * and DTE ≤ 14 — the defense closes the position proactively before the
         * event can gap through the short strikes with no time left to recover.
         */
        ECON_EVENT,
        /**
         * Position is profitable and at or below 21 DTE — close regardless of P&L%.
         * Avoids accelerating gamma exposure when there is no longer time to recover
         * from a move against the position.
         */
        DTE_GATE
    }

    public enum RiskLevel {
        OK,
        INFO,
        WARN,
        DANGER
    }
    
    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private ExitTrigger exitTrigger = ExitTrigger.NONE;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private RiskLevel putRisk = RiskLevel.OK;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private RiskLevel callRisk = RiskLevel.OK;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private RiskLevel overallRisk = RiskLevel.OK;

    /**
     * CREDIT (default, existing behavior) or DEBIT. Set to DEBIT by the debit monitor seam
     * (AnalyzeTastyPositions) so debit decisions persist on the shared response table.
     * Column is nullable in DDL so Hibernate update mode does not fail on pre-existing rows;
     * code defaults it to CREDIT in prePersist and at field init.
     */
    @Enumerated(EnumType.STRING)
    @Column(name = "position_mode", length = 8)
    private PositionMode positionMode = PositionMode.CREDIT;

    public Optional<EdgeLossResult> evaluateEdgeLoss(
            SpreadType spreadType,
            PositionTechSnapshotEntity tech,
            PositionGexSnapshotEntity gex
    ) {
        if (spreadType == null) {
            return Optional.empty();
        }

        // Current deltas — live response is authoritative; tech snapshot is not used here
        // (tech snapshot stores entry-time values, not live greeks).
        Float shortCallDelta = this.hasCallSpread ? (float) this.deltaCall : null;
        Float shortPutDelta  = this.hasPutSpread  ? (float) this.deltaPut  : null;

        // Entry deltas — from the immutable tech snapshot recorded at open.
        Float entryShortCallDelta = tech != null ? toFloatOrNull(tech.getShortCallDelta()) : null;
        Float entryShortPutDelta  = tech != null ? toFloatOrNull(tech.getShortPutDelta())  : null;

        String dominantWallSide = null;
        Double distanceToCallWall = null;
        Double distanceToPutWall = null;
        Double signedTotalGex = null;
        GexBias gexBias = null;

        if (gex != null) {
            // Adjust getter names if your entity differs
            dominantWallSide = gex.getDominantWallSide();
            distanceToCallWall = gex.getDistanceToCallWall();
            distanceToPutWall = gex.getDistanceToPutWall();
            signedTotalGex = gex.getSignedTotalGex();
            gexBias = gex.getGexBias();
        }

        String smaRegime = null;
        String ivrBucket = null;
        if (tech != null) {
            // Adjust getter names if your entity differs
            smaRegime = tech.getSmaRegime();
            ivrBucket = tech.getIvrBucket();
        }

        EdgeLostHeuristics.Inputs inputs = new EdgeLostHeuristics.Inputs(
                spreadType,
                shortCallDelta,
                shortPutDelta,
                entryShortCallDelta,
                entryShortPutDelta,
                hasCallSpread ? otmPercentCall : null,
                hasPutSpread ? otmPercentPut : null,
                currentProfitPct,
                dominantWallSide,
                distanceToCallWall,
                distanceToPutWall,
                signedTotalGex,
                gexBias,
                smaRegime,
                ivrBucket
        );

        Optional<EdgeLossResult> result = EdgeLostHeuristics.edgeLost(inputs);

        if (result.isEmpty()) {
            this.edgeLost = false;
            this.edgeLossSeverity = null;
            this.edgeLossReason = null;
            // DO NOT clear edgeLostAt — persistence matters
            return Optional.empty();
        }

        result.ifPresent(r -> {
            // FIRST time edge flips → stamp it
            if (this.edgeLost == null || !this.edgeLost) {
                this.edgeLostAt = Instant.now();
            }

            this.edgeLost = r.edgeLost();
            this.edgeLossSeverity = r.severity();
            this.edgeLossReason = r.reason();

            log.warn(
                "EDGE LOST {} posId={} type={} severity={} reason={}",
                underlyingSymbol,
                positionId,
                spreadType,
                r.severity(),
                r.reason()
            );
        });

        return result;
    }

    private static Float toFloatOrNull(Object v) {
        if (v == null) {
            return null;
        }
        if (v instanceof Float f) {
            return f;
        }
        if (v instanceof Double d) {
            return d.floatValue();
        }
        if (v instanceof Number n) {
            return n.floatValue();
        }
        return null;
    }
    
    public String actionNeededSummary() {
		return String.format("%s - PUT spread: %s, CALL spread: %s \n", underlyingSymbol, spreadDecisionPut, spreadDecisionCall );
    }

    public boolean closePutSide() {
        return spreadDecisionPut != null &&
            (spreadDecisionPut.startsWith("CLOSE") || spreadDecisionPut.startsWith("PROFIT_TARGET"));
    }
    
    public boolean closeCallSide() {
    	return spreadDecisionCall != null && 
    		(spreadDecisionCall.startsWith("CLOSE") ||  spreadDecisionCall.startsWith("PROFIT_TARGET"));
    }
    
    public boolean actionNeeded() {
        return overallRisk.ordinal() >= RiskLevel.WARN.ordinal() || hitTargetProfit;
    }

    public boolean callSideChallenged() {
        return callRisk.ordinal() >= RiskLevel.WARN.ordinal();
    }

    public boolean putSideChallenged() {
        return putRisk.ordinal() >= RiskLevel.WARN.ordinal();
    }
}
