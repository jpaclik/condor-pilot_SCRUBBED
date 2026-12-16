package com.jep.condors.gex.search.stage;

import java.io.Serializable;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import com.jep.condors.ai.dto.AiExplanation;
import com.jep.condors.data.ScoredSpread;
import com.jep.condors.data.expertpanel.ExpertActivitySummary;
import com.jep.condors.gex.data.GexContext;
import com.jep.condors.gex.entry.regime.MarketRegimeGateV2;
import com.jep.condors.gex.open.GexCluster;
import com.jep.condors.gex.open.GexWatchlistScorer.GexSymbolRank;
import com.jep.condors.gex.open.UiSpreadCandidateRow;
import com.jep.condors.gex.search.SingleSpreadRankedResult;
import com.jep.condors.gex.search.TechnicalRegimeSnapshot;
import com.jep.condors.gex.search.stage.support.SearchKnobs;
import com.jep.condors.gex.search.stage.support.StageResult;
import com.jep.tw.shared.data.AccountContext;
import com.jep.tw.shared.data.tradier.OptionChainsResponse;

import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
public class SearchLedger implements Serializable {

	private static final long serialVersionUID = 1L;
	private UUID searchId;

	private AccountContext accountContext = AccountContext.PAPER;
	
    private MarketRegimeGateV2.MarketRegimeDecision marketRegimeDecision;			// Stage 1

    private List<String> filteredWatchlist;											// Stage 2
    private Map<String, Map<String, Set<String>>> existingPositions;				// Stage 2 → reused by Stage 8 (side → exps)
    private Set<String> fullyBlockedPositionSymbols = new HashSet<>();				// Stage 2 → reused by Stage 4 (both sides covered)
    
    private Map<String, Double> underlyingPrices;									// Stage 3
    private Map<String, Long>   earningsBySymbol;
    private Map<String, Long>   exDividendBySymbol;
    private Map<String, Double> ivrBySymbol;
    private Map<String, Double> iv30BySymbol;
    private Map<String, Double> hv30BySymbol;
    private Map<String, OptionChainsResponse> optionChainsBySymbol;
    private Map<String, GexContext> gexBySymbol;
    private Map<String, List<GexCluster>> putClustersBySymbol;
    private Map<String, List<GexCluster>> callClustersBySymbol;
    private Map<String, Double> totalGexBySymbol;
    private Map<String, Double> putWallConfBySymbol;
    private Map<String, Double> callWallConfBySymbol;
    private Map<String, TechnicalRegimeSnapshot> techSnapshotBySymbol = new HashMap<>(); // Stage 5
    
    private List<GexSymbolRank> filteredGexSymbols;									// Stage 4
    private Map<String, Double>  wallStabilityScoreBySymbol  = new HashMap<>();		// Stage 4 — GEX wall alignment gate
    private Map<String, Boolean> priceInsideWallsBySymbol    = new HashMap<>();		// Stage 4 — GEX wall alignment gate

    private Set<String> techDataWarningSymbols = new HashSet<>();					// Stage 5 — symbols with no OHLC data from Tradier

    private List<SingleSpreadRankedResult> rankedSpreads;							// Stage 5
    private Map<String, List<ScoredSpread>> spreadsBySymbolRaw = new HashMap<>();
    private Map<String, List<ScoredSpread>> spreadsBySymbolFiltered = new HashMap<>();
    private Map<String, List<ScoredSpread>> spreadsBySymbolRanked = new HashMap<>();
    private Map<String, List<ScoredSpread>> spreadsBySymbolChosen = new HashMap<>();
    private Map<Long, AiExplanation> aiExplanationBySnapshotId = new HashMap<>();
    
    private Map<String, ExpertActivitySummary> expertActivityBySymbol = new HashMap<>(); // Stage 3

    private List<UiSpreadCandidateRow> uiRows;										// Stage 6 - also stored in StageResult.data
    
    private String expirationDate;			// Date string
    private long dte;						// DTE
    private LocalDate expirationDateLdt;	// In LocalDate form
    
    private List<String> stagesCompleted;
    private Map<String, Long> stageDurations;
    private Map<String, StageResult> stageResults;
    
    private Map<String, Long> searchFunnel = new LinkedHashMap<>();
    
    private SearchKnobs knobs;

     public SearchLedger() {
        initForNewSearch();
    }

    /**
     * Reset all state for a new search session.
     */
    public void initForNewSearch() {

        searchId = UUID.randomUUID();

        stagesCompleted = new ArrayList<>();
        stageDurations = new HashMap<>();
        stageResults = new HashMap<>();

        underlyingPrices = new HashMap<>();
        earningsBySymbol = new HashMap<>();
        exDividendBySymbol = new HashMap<>();
        ivrBySymbol = new HashMap<>();
        iv30BySymbol = new HashMap<>();
        hv30BySymbol = new HashMap<>();
        optionChainsBySymbol = new HashMap<>();

        gexBySymbol = new HashMap<>();
        putClustersBySymbol = new HashMap<>();
        callClustersBySymbol = new HashMap<>();

        totalGexBySymbol = new HashMap<>();
        putWallConfBySymbol = new HashMap<>();
        callWallConfBySymbol = new HashMap<>();

        wallStabilityScoreBySymbol = new HashMap<>();
        priceInsideWallsBySymbol   = new HashMap<>();
        techDataWarningSymbols     = new HashSet<>();
        techSnapshotBySymbol       = new HashMap<>();

        // Stage 5
        rankedSpreads = new ArrayList<>();
        spreadsBySymbolRaw.clear();
        spreadsBySymbolFiltered.clear();
        spreadsBySymbolRanked.clear();
        spreadsBySymbolChosen.clear();
        
        uiRows = new ArrayList<>();
        expertActivityBySymbol = new HashMap<>();

        filteredWatchlist = new ArrayList<>();
        fullyBlockedPositionSymbols = new HashSet<>();

        knobs = null;
    }
    
    public void mergeFunnel(Map<String, Long> stageFunnel) {

        if (stageFunnel == null) {
            return;
        }

        for (Map.Entry<String, Long> e : stageFunnel.entrySet()) {
            searchFunnel.put(e.getKey(), e.getValue());
        }
    }
    
    public Map<String, Integer> spreadCountsForSymbol(String symbol) {
        Map<String, Integer> m = new HashMap<>();

        m.put("raw", spreadsBySymbolRaw.getOrDefault(symbol, List.of()).size());
        m.put("filtered", spreadsBySymbolFiltered.getOrDefault(symbol, List.of()).size());
        m.put("ranked", spreadsBySymbolRanked.getOrDefault(symbol, List.of()).size());
        m.put("chosen", spreadsBySymbolChosen.getOrDefault(symbol, List.of()).size());

        return m;
    }
    
    public Map<String, Long> getSearchFunnel() {
        return searchFunnel;
    }
}
