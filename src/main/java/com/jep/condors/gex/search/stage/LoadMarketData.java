package com.jep.condors.gex.search.stage;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import org.springframework.stereotype.Component;

import com.jep.condors.data.expertpanel.ExpertPanelRepository;
import com.jep.condors.gex.data.GexContext;
import com.jep.condors.gex.data.GexFullAnalysis;
import com.jep.condors.gex.open.GexCluster;
import com.jep.condors.gex.search.GexAnalysisService;
import com.jep.condors.gex.search.stage.support.AbstractSearchStage;
import com.jep.condors.gex.search.stage.support.KnobProvider;
import com.jep.condors.gex.search.stage.support.StageFunnel;
import com.jep.condors.gex.search.stage.support.StageResult;
import com.jep.tw.shared.data.tasty.metrics.MarketMetricsResponse;
import com.jep.tw.shared.data.tradier.OptionChainsResponse;
import com.jep.tw.shared.data.tradier.quotes.Quote;
import com.jep.tw.shared.service.tasty.GetMarketMetrics;
import com.jep.tw.shared.service.tradier.marketdata.CachedOptionChainService;
import com.jep.tw.shared.service.tradier.marketdata.GetQuotes;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Component
@RequiredArgsConstructor
@Slf4j
public class LoadMarketData extends AbstractSearchStage implements KnobProvider {

    private final CachedOptionChainService cachedOptionChainService;
    private final GetQuotes getQuotes;
    private final GetMarketMetrics getMarketMetrics;
    private final GexAnalysisService gexAnalysisService;
    private final ExpertPanelRepository expertPanelRepository;

	@Override
	public String stageKey() {
		return "load-market-data";
	}

	@Override
    public String stageTitle() {
        return "Load Market Data";
    }

	@Override
	public int stageOrder() {
		return 3;
	}

    private record VolMetrics(double ivRank, double iv30, double hv30) {}

    private record PreloadResult(
            String symbol,
            double spot,
            double ivRank,
            double iv30,
            double hv30,
            GexContext gex,
            List<GexCluster> putClusters,
            List<GexCluster> callClusters,
            OptionChainsResponse optionChains
    ) {}

	@Override
	protected void executeStage(SearchLedger ledger, StageResult result) throws Exception {
		// Clear any previous results
		ledger.getUnderlyingPrices().clear();
		ledger.getIvrBySymbol().clear();
		ledger.getIv30BySymbol().clear();
		ledger.getHv30BySymbol().clear();
		ledger.getGexBySymbol().clear();
		ledger.getPutClustersBySymbol().clear();
		ledger.getCallClustersBySymbol().clear();
		ledger.getTotalGexBySymbol().clear();
		ledger.getPutWallConfBySymbol().clear();
		ledger.getCallWallConfBySymbol().clear();
		ledger.getOptionChainsBySymbol().clear();

		StageFunnel funnel = new StageFunnel();

		try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {

		    List<Future<PreloadResult>> tasks = new ArrayList<>();

		    for (String symbol : ledger.getFilteredWatchlist()) {

		        tasks.add(executor.submit(() -> {

		            funnel.symbolsSubmitted.incrementAndGet();

		            try {

		                OptionChainsResponse optionChains =
		                        cachedOptionChainService.getOptionChains(symbol, ledger.getExpirationDate());

		                if (optionChains == null
		                        || optionChains.getOptions() == null
		                        || optionChains.getOptions().getOption() == null) {

		                    funnel.optionChainsNull.incrementAndGet();
		                    return null;
		                }

		                Quote quote = getQuotes.getSingleQuote(symbol);

		                if (quote == null) {
		                    funnel.quoteNull.incrementAndGet();
		                    return null;
		                }

		                double spot = quote.getLast();
		                if (!Double.isFinite(spot) || spot <= 0.0) {
		                    funnel.quoteNull.incrementAndGet();
		                    return null;
		                }
		                VolMetrics vol = fetchVolMetrics(symbol);

		                GexFullAnalysis full = gexAnalysisService.analyzeFull(symbol, optionChains, spot, ledger.getKnobs());

		                if (full == null || full.gex() == null) {
		                    funnel.gexNull.incrementAndGet();
		                    return null;
		                }

		                return new PreloadResult(
		                        symbol,
		                        spot,
		                        vol.ivRank(),
		                        vol.iv30(),
		                        vol.hv30(),
		                        full.gex(),
		                        full.putClusters(),
		                        full.callClusters(),
		                        optionChains
		                );

		            } catch (Exception ex) {

		                funnel.taskExceptions.incrementAndGet();
		                log.warn("Preload failure for {}", symbol, ex);
		                return null;
		            }
		        }));
		    }

		    for (Future<PreloadResult> f : tasks) {

		        PreloadResult r = f.get();   // let InterruptedException propagate

		        if (r == null) {
		            funnel.tasksNull.incrementAndGet();
		            continue;
		        }

		        funnel.tasksOk.incrementAndGet();

		        ledger.getUnderlyingPrices().put(r.symbol(), r.spot());
		        ledger.getIvrBySymbol().put(r.symbol(), r.ivRank());
		        ledger.getIv30BySymbol().put(r.symbol(), r.iv30());
		        ledger.getHv30BySymbol().put(r.symbol(), r.hv30());

		        ledger.getGexBySymbol().put(r.symbol(), r.gex());
		        ledger.getPutClustersBySymbol().put(r.symbol(), r.putClusters());
		        ledger.getCallClustersBySymbol().put(r.symbol(), r.callClusters());

		        ledger.getTotalGexBySymbol().put(r.symbol(), r.gex().signedTotalGex());
		        ledger.getPutWallConfBySymbol().put(r.symbol(), r.gex().putWallConfidence());
		        ledger.getCallWallConfBySymbol().put(r.symbol(), r.gex().callWallConfidence());
		        ledger.getOptionChainsBySymbol().put(r.symbol(), r.optionChains());
		    }
		}
		ledger.setExpertActivityBySymbol(expertPanelRepository.loadRecentActivity(ledger.getExpirationDate()));

		result.diagnostic("symbolsLoaded", ledger.getUnderlyingPrices().size());
        result.diagnostic("symbolsSubmitted", funnel.symbolsSubmitted.get());
        result.diagnostic("optionChainsNull", funnel.optionChainsNull.get());
        result.diagnostic("quoteNull", funnel.quoteNull.get());
        result.diagnostic("gexNull", funnel.gexNull.get());

        result.diagnostic("tasksOk", funnel.tasksOk.get());
        result.diagnostic("tasksNull", funnel.tasksNull.get());
        result.diagnostic("taskExceptions", funnel.taskExceptions.get());

        int preloadSubmittedCount = funnel.symbolsSubmitted.get();
        int preloadOkCount = funnel.tasksOk.get();

        if (preloadOkCount == 0 && preloadSubmittedCount > 0) {
            log.warn("LoadMarketData: all {} submitted symbols failed to load — no market data available for this run",
                    preloadSubmittedCount);
        }

        result.funnel("submitted", preloadSubmittedCount);
        result.funnel("loaded", preloadOkCount);

        String oneLiner =
                "symbols=" + funnel.symbolsSubmitted.get() +
                " chainsNull=" + funnel.optionChainsNull.get() +
                " quoteNull=" + funnel.quoteNull.get() +
                " gexNull=" + funnel.gexNull.get() +
                " tasksOk=" + funnel.tasksOk.get() +
                " tasksNull=" + funnel.tasksNull.get() +
                " taskExceptions=" + funnel.taskExceptions.get();
        buildOneLineLog(result, stageKey(), oneLiner);

        result.setSummary(
            "loaded=" + funnel.tasksOk.get() +
            " skipped=" + funnel.tasksNull.get() +
            " errors=" + funnel.taskExceptions.get()
        );
	}

    private VolMetrics fetchVolMetrics(String symbol) {
        MarketMetricsResponse metricsResponse = getMarketMetrics.getMarketMetrics(symbol);
        if (metricsResponse != null
                && metricsResponse.getData() != null
                && metricsResponse.getData().getItems() != null
                && !metricsResponse.getData().getItems().isEmpty()
                && metricsResponse.getData().getItems().get(0) != null) {
            var item = metricsResponse.getData().getItems().get(0);
            double ivRank = item.getImpliedVolatilityIndexRank();
            // Tasty API inconsistently returns IVR as 0–1 decimal or 0–100 integer.
            // Normalize to 0–1 so estimateExpectedMove() produces correct IV proxy values.
            if (ivRank > 1.5) {
                ivRank = ivRank / 100.0;
            }
            return new VolMetrics(ivRank, item.getImpliedVolatility30Day(), item.getHistoricalVolatility30Day());
        }
        return new VolMetrics(0.0, 0.0, 0.0);
    }
}
