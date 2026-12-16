package com.jep.condors.data;

import com.jep.condors.gex.open.PlacementMode;
import com.jep.tw.shared.data.tradier.Option;

import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/*
 * This object contains a spread - short and long leg Options. When created with the two options, the first set of
 * attribute values are calculated. When this spread is considered with other spreads for the underlying symbol,
 * scores across the spreads are normalized (0..1) and those values can be stored in the normalizedXYZ attributes.
 * Then later, final scores can be stored in the scoreXYZ attributes to be shown to the user.
 */
@Getter
@Setter
@NoArgsConstructor
public class ScoredSpread {
    private String side;       // "CALL" or "PUT"
    private Integer sideOrder; // CALL=1, PUT=0 (for sorting halves)
    
	// Defines the spread
	private boolean isCall;
	private Option shortLeg;
	private Option longLeg;
	
	// Data to support scoring
	private float shortStrike;
	private float shortDelta;
	private float spreadFee;
	private float maxLoss;
	private float rewardRiskRatio;
	private float expectedValue;
	
	// Normalized (0..1) across candidate spreads
	private float normalizedCredit;
	private float normalizedRewardRisk;
	private float normalizedTheta;
	
	// Calculated scores for this spread
	private float scoreCreditAndRiskReward;
	private float scoreTheta;
	private float scoreComposite;
	
	// Distance safety metrics (computed at build time)
	private float otmPercent;
	
    // Calculated GEX values 
    private Double gexSigned; 		// Δ * Γ * OI * spot (signed). Positive for call walls, negative for put walls.
    private Double gexScore;		// A composite or scaled GEX factor that feeds into your credit-optimization engine.
    // ===== Structural GEX (UI + defense logic) =====
    private Double shortLegAbsGex;      // |gamma * OI * spot|
    private Double shortLegGexScore;    // 0..1 normalized vs strongest strike

	// ===== Placement / Containment telemetry (Policy C) =====

	// Which mode selected for this row: "MEAN_REVERSION" or "BUFFERED"
	private PlacementMode  placementMode;

	// Score produced by the placement policy (0..1). Used for ranking within a
	// side.
	private Double policyScore;

	// Distance from wall in expected-move units (EM). Positive means more buffer.
	private Double containmentDistEm;

	// 0..1 derived from containmentDistEm (your containment() helper)
	private Double containmentScore;

	// Wall/structure reference used to compute containment
	private Double wallStrike;
	private Double expectedMove;
	private Double sideWallConfidence;

	public void updateWithLongLeg( Option longLeg ) {
		this.longLeg = longLeg;
		shortStrike = shortLeg.getStrike();
		shortDelta = shortLeg.getGreeks().getDelta();
		spreadFee = shortLeg.getBidAskFee() - longLeg.getBidAskFee();
		maxLoss = (Math.abs( shortLeg.getStrike() - longLeg.getStrike()) - spreadFee) * 100;
		// maxLoss is already dollars
		rewardRiskRatio = (float) ((spreadFee * 100.0) / maxLoss);   // 0.20 means 20% of maxLoss collected	}
	}
	
	public String getSymbol() {
	    return this.getShortLeg().getSymbol();
	}
	
	@Override
	public String toString() {
	    return formattedToString();
	}

	/**
	 * Produces a formatted summary of this spread, including legs and scores.
	 */
	public String formattedToString() {
	    String shortLegStr = (shortLeg != null) ? shortLeg.quickSummary() : "null";
	    String longLegStr  = (longLeg  != null) ? longLeg.quickSummary()  : "null";

	    return String.format(
	    	"%s | Short: %-25s | Long: %-25s | Δ: %6.3f | Fee: %6.2f | MaxLoss: %7.2f | R/R: %5.2f | EV: %6.2f | gexSigned: %10.4f | shortLegAbsGex: %5.2f| shortLegGexScore: %5.2f",	        
	    	(isCall ? "CALL" : "PUT "),
	        shortLegStr,
	        longLegStr,
	        shortDelta,
	        spreadFee,
	        maxLoss,
	        rewardRiskRatio,
	        expectedValue,
	        gexSigned != null ? gexSigned : 0.0,
	    	shortLegAbsGex != null ? shortLegAbsGex : 0,
	    	shortLegGexScore != null ? shortLegGexScore : 0
	        		
	    );
	}
	
}