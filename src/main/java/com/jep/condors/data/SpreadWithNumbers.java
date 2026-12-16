package com.jep.condors.data;

import org.springframework.data.util.Pair;

import com.jep.tw.shared.data.tradier.Option;

import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Getter
@Setter
@AllArgsConstructor
@NoArgsConstructor
public class SpreadWithNumbers {
	private Pair<Option,Option> spread;
	private float shortDelta;
	private float spreadFee;
	private float maxLoss;
	private float rewardRiskRatio;
	
	private float normalizedCredit = 0;
	private float normalizedRewardRisk = 0;
	private float scoreCreditAndRiskReward = 0;
	private float scoreGex = 0;
	private float scoreComposite = 0;
	
	public SpreadWithNumbers( Pair<Option, Option> spread ) {
		this.spread = spread;
		shortDelta = spread.getFirst().getGreeks().getDelta();
		spreadFee = spread.getFirst().getBidAskFee() - spread.getSecond().getBidAskFee();
		maxLoss = (Math.abs( spread.getFirst().getStrike() - spread.getSecond().getStrike()) - spreadFee) * 100;
		rewardRiskRatio = ((spreadFee*100)/maxLoss)*100;
	}
	
	public static SpreadWithNumbers buildWithGexScore( Pair<Option, Option> spread, float scoreGex ) {
		SpreadWithNumbers swn = new SpreadWithNumbers( spread );
		swn.setScoreGex(scoreGex);
		return swn;
	}
	
	public String formattedString() {
		return String.format("%s %s/%s %s Fee=$%4.2f MaxLoss=%7.2f R/R=%4.1f%% nmlCredit=%5.3f nmlRR=%5.3f RoR Score=%5.3f GEX Score=%5.3f Composite Score=%5.3f", 
				this.spread.getFirst().getUnderlying(),
				this.spread.getFirst().formattedStrike(), 
				this.spread.getSecond().formattedStrike(), 
				this.spread.getFirst().isCall() ? "call" : "put",
				this.getSpreadFee(), 
				this.getMaxLoss(), 
				this.getRewardRiskRatio(),
				this.normalizedCredit,
				this.normalizedRewardRisk,
				this.scoreCreditAndRiskReward,
				this.scoreGex,
				this.scoreComposite);

	}
	
}