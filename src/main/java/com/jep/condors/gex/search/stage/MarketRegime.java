package com.jep.condors.gex.search.stage;

import org.springframework.stereotype.Component;

import com.jep.condors.econ.EconCalendarService;
import com.jep.condors.gex.entry.regime.MarketRegimeConfig;
import com.jep.condors.gex.entry.regime.MarketRegimeGateV2.MarketRegimeDecision;
import com.jep.condors.gex.entry.regime.MarketRegimeService;
import com.jep.condors.gex.search.stage.buildspreads.BuildSpreadKnobs;
import com.jep.condors.gex.search.stage.support.AbstractSearchStage;
import com.jep.condors.gex.search.stage.support.KnobProvider;
import com.jep.condors.gex.search.stage.support.StageResult;

import lombok.RequiredArgsConstructor;

@Component
@RequiredArgsConstructor
public class MarketRegime extends AbstractSearchStage implements KnobProvider {

    private final MarketRegimeService marketRegimeService;
    private final EconCalendarService econCalendarService;

	@Override
	public String stageKey() {
		return "market-regime";
	}
	
	@Override
    public String stageTitle() {
        return "Market Regime";
    }

	@Override
	protected void executeStage(SearchLedger ledger, StageResult result) throws Exception {
		// Clear any previous results
		ledger.setMarketRegimeDecision(null);

		MarketRegimeConfig config = MarketRegimeConfig.from(ledger.getKnobs());
		MarketRegimeDecision marketDecision = marketRegimeService.getMarketRegimeDecision(ledger.getExpirationDate(), config);
		ledger.setMarketRegimeDecision(marketDecision);

        String oneLiner = String.format(
    	    "label=%s allowPut=%s allowCall=%s allowIC=%s reasons=%s",
    	    marketDecision.regimeLabel(),
    	    marketDecision.allowPutSpreads(),
    	    marketDecision.allowCallSpreads(),
    	    marketDecision.allowIronCondors(),
    	    marketDecision.reasons()
    	);
        buildOneLineLog( result, stageKey(), oneLiner);
        result.setSummary(oneLiner);

        result.diagnostic("regimeLabel", marketDecision.regimeLabel().name());
        result.diagnostic("allowPut", marketDecision.allowPutSpreads());
        result.diagnostic("allowCall", marketDecision.allowCallSpreads());
        result.diagnostic("allowIC", marketDecision.allowIronCondors());
        result.diagnostic("reasons", marketDecision.reasons());
        result.diagnostic("vix3m", marketDecision.vix3m());
        result.diagnostic("termStructureInverted", marketDecision.termStructureInverted());

        // Surface the CPI-blackout state (decided later in FilterCpiBlackout, order 7) so the
        // regime banner can stop recommending entries while the blackout suppresses candidates.
        // Reuses the single-source-of-truth decision helper — no threshold duplicated here.
        double cpiBlackoutDays = ledger.getKnobs().get(BuildSpreadKnobs.CPI_BLACKOUT_DAYS);
        long daysUntilCpi = cpiBlackoutDays >= 1.0 ? econCalendarService.daysUntilNext("CPI") : -1L;
        result.diagnostic("cpiBlackout", FilterCpiBlackout.shouldBlackout(cpiBlackoutDays, daysUntilCpi));
        result.diagnostic("daysUntilCpi", daysUntilCpi);

        if (!marketDecision.allowPutSpreads()
                && !marketDecision.allowCallSpreads()
                && !marketDecision.allowIronCondors()) {
        	result.setSummary("MARKET_REGIME_BLOCK_ALL — no strategies allowed");
        	result.setFailed(true);
        }
	}

	@Override
	public int stageOrder() {
		return 1;
	}

}
