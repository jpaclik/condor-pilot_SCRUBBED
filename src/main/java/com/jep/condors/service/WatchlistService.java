package com.jep.condors.service;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.springframework.stereotype.Service;

import lombok.extern.slf4j.Slf4j;

@Service
@Slf4j
public class WatchlistService {

	private static final Map<String, String> SYMBOL_GROUP = Map.ofEntries(
		    Map.entry("AAPL", "MEGA_CAP_TECH"),
		    Map.entry("MSFT", "MEGA_CAP_TECH"),
		    Map.entry("NVDA", "SEMIS"),
		    Map.entry("XOM", "ENERGY"),
		    Map.entry("JPM", "FINANCIALS")
		);

    /*
     * ================================================================
     *  CORE HIGH-LIQUIDITY UNDERLYINGS (THE “BIG 20”)
     * ================================================================
     */
    private static final String[] MEGA_CAP_TECH = {
        "AAPL","ADBE","AMD","AMZN","AVGO","GOOGL",
        "META","MSFT","NFLX","NVDA","TSLA",
        "TSM"
    };

    private static final String[] HIGH_LIQUIDITY_ETFS = {
        "QQQ","SPY","IWM","SMH","GDX","EEM","MDY","GLD"
    };

    private static final String[] LARGE_CAP_BLUE_CHIPS = {
        "COST","KO","MCD","NKE","PEP","PG","SBUX","TGT","V","WMT","KSS","MO"
    };

    private static final String[] PREMIUM_UNDERLYINGS = {
        "HD","LOW","DIA","TLT","IBB",
        "CRM","IBM","SLB","HAL","BAC"
    };

    private static final String[] DISCRETIONARY_TECH = {
        "AMAT","MU","ORCL","PLTR","TXN","ARM","UBER","QS","ETSY","ENPH"
    };

    private static final String[] CYCLICALS = {
        "BA","CAT","DE","HON","OXY","XOM","LMT","RTX"
    };

    private static final String[] ENERGY = {
        "CVX","DVN","XLE"
    };

    private static final String[] FINANCIALS = {
        "AXP","C","GS","JPM",
        "MA","MS","CME","SCHW",
        "BAC","WFC","KRE"
    };

    private static final String[] HEALTHCARE = {
        "ABBV","JNJ","LLY","MRK","PFE","UNH"
    };

    private static final String[] UTILITIES = {
        "DUK","SO","NEE"
    };

    private static final String[] TELECOM = {
        "T","VZ"
    };

    private static final String[] REITS = {
        "O","SPG","AMT","IYR"
    };

    private static final String[] SECTOR_ETFS = {
        "XLF","XLK","XLV","XLI","XLB","XLU","XLP"
    };

    private static final String[] FIXED_INCOME_ETFS = {
        "TBT","HYG"
    };

    private static final String[] MID_CAP_MISC = {
        "PCG"
    };

    // ================================================================
    //  COMBINED WATCHLIST
    // ================================================================
    private static final List<String> hardcodedWatchlist = Arrays.asList(
        concat(
            MEGA_CAP_TECH,
            HIGH_LIQUIDITY_ETFS,
            LARGE_CAP_BLUE_CHIPS,
            PREMIUM_UNDERLYINGS,
            DISCRETIONARY_TECH,
            CYCLICALS,
            ENERGY,
            FINANCIALS,
            HEALTHCARE,
            UTILITIES,
            TELECOM,
            REITS,
            SECTOR_ETFS,
            FIXED_INCOME_ETFS,
            MID_CAP_MISC
        )
    );

    private static String[] concat(String[]... arrays) {
        return Arrays.stream(arrays)
                .flatMap(Arrays::stream)
                .distinct()
                .toArray(String[]::new);
    }


    // ======================================================================
    //  NEW SECTION — STATIC CORRELATION GROUPS
    //  (minimal set; feel free to expand later)
    // ======================================================================
    private static final Map<String, List<String>> CORRELATION_GROUPS = new HashMap<>();

    static {
        // Mega-cap tech cluster
        CORRELATION_GROUPS.put("AAPL", Arrays.asList("MSFT","NVDA","AMD","META","GOOGL","QQQ","SMH"));
        CORRELATION_GROUPS.put("MSFT", Arrays.asList("AAPL","NVDA","META","GOOGL","QQQ","ADBE","CRM"));
        CORRELATION_GROUPS.put("NVDA", Arrays.asList("AAPL","AMD","MU","MSFT","QQQ","SMH","TSM","TXN"));
        CORRELATION_GROUPS.put("META", Arrays.asList("AAPL","GOOGL","AMZN"));
        CORRELATION_GROUPS.put("GOOGL", Arrays.asList("AAPL","META","MSFT","QQQ"));
        CORRELATION_GROUPS.put("ADBE", Arrays.asList("MSFT","CRM","NOW"));

        // Semis cluster
        CORRELATION_GROUPS.put("AMD", Arrays.asList("NVDA","MU","TSM","SMH","QQQ"));
        CORRELATION_GROUPS.put("MU", Arrays.asList("NVDA","AMD","TSM","SMH"));
        CORRELATION_GROUPS.put("TXN", Arrays.asList("NVDA","AMAT","SMH"));

        // ETF clusters
        CORRELATION_GROUPS.put("QQQ", Arrays.asList("AAPL","MSFT","NVDA","META","GOOGL","SMH","XLK"));
        CORRELATION_GROUPS.put("SPY", Arrays.asList("QQQ","IWM"));
        CORRELATION_GROUPS.put("SMH", Arrays.asList("NVDA","AMD","MU","TSM","TXN","QQQ","XLK"));
        CORRELATION_GROUPS.put("XLK", Arrays.asList("QQQ","SMH","AAPL","MSFT","NVDA"));

        // Payments/financials cluster
        CORRELATION_GROUPS.put("V", Arrays.asList("MA","AXP"));
        CORRELATION_GROUPS.put("MA", Arrays.asList("V","AXP"));
        CORRELATION_GROUPS.put("AXP", Arrays.asList("V","MA"));

        // Banks cluster
        CORRELATION_GROUPS.put("JPM", Arrays.asList("BAC","C","GS","MS","WFC","XLF"));
        CORRELATION_GROUPS.put("WFC", Arrays.asList("JPM","BAC","C","GS","MS","XLF"));

        // Healthcare cluster
        CORRELATION_GROUPS.put("LLY", Arrays.asList("UNH","ABBV","PFE","JNJ","XLV"));

        // Industrials cluster
        CORRELATION_GROUPS.put("CAT", Arrays.asList("DE","HON","BA"));
        CORRELATION_GROUPS.put("HON", Arrays.asList("CAT","DE","BA"));

        // Consumer staples
        CORRELATION_GROUPS.put("KO", Arrays.asList("PEP"));
        CORRELATION_GROUPS.put("PEP", Arrays.asList("KO"));

        // Gold (GLD and GDX are both gold-driven)
        CORRELATION_GROUPS.put("GLD", Arrays.asList("GDX"));

        // Defense cluster (LMT, RTX, BA all move on same geopolitical/defense budget drivers)
        CORRELATION_GROUPS.put("LMT", Arrays.asList("RTX", "BA"));
        CORRELATION_GROUPS.put("RTX", Arrays.asList("LMT", "BA"));

        // Consumer staples (XLP is the ETF wrapper for KO/PEP/PG/WMT/COST/MO)
        CORRELATION_GROUPS.put("XLP", Arrays.asList("KO", "PEP", "PG", "WMT", "COST", "MO"));
        CORRELATION_GROUPS.put("MO", Arrays.asList("XLP"));

        // Fixed income / rates (TLT already in watchlist; TBT is 2x inverse TLT — same rate driver)
        CORRELATION_GROUPS.put("TLT", Arrays.asList("TBT", "IYR", "HYG"));
        CORRELATION_GROUPS.put("TBT", Arrays.asList("TLT"));
        CORRELATION_GROUPS.put("HYG", Arrays.asList("TLT"));

        // Regional banks cluster
        CORRELATION_GROUPS.put("KRE", Arrays.asList("XLF", "JPM", "BAC", "WFC", "C", "GS", "MS"));

        // Real estate ETF (rate-sensitive; groups with REIT names and TLT)
        CORRELATION_GROUPS.put("IYR", Arrays.asList("O", "SPG", "AMT", "TLT"));

        // Mid-cap equity ETF
        CORRELATION_GROUPS.put("MDY", Arrays.asList("IWM", "SPY"));

        // Autos
        CORRELATION_GROUPS.put("TSLA", Arrays.asList("RIVN","NIO","F"));

        // China
        CORRELATION_GROUPS.put("BABA", Arrays.asList("FXI","BIDU"));
        
        Map<String, List<String>> expanded = new HashMap<>();

        CORRELATION_GROUPS.forEach((k, v) -> {
            expanded.computeIfAbsent(k, x -> new ArrayList<>()).addAll(v);
            for (String other : v) {
                expanded.computeIfAbsent(other, x -> new ArrayList<>()).add(k);
            }
        });

        expanded.replaceAll((k, v) -> v.stream().distinct().toList());
        CORRELATION_GROUPS.clear();
        CORRELATION_GROUPS.putAll(expanded);
    }
    
    public List<String> filterAgainstOpenPositions(
            List<String> rankedSymbols,
            Set<String> openPositionSymbols
    ) {
        if (rankedSymbols == null || rankedSymbols.isEmpty()
                || openPositionSymbols == null || openPositionSymbols.isEmpty()) {
            return rankedSymbols;
        }

        List<String> result = new ArrayList<>();

        for (String candidate : rankedSymbols) {

            boolean blocked = false;

            for (String open : openPositionSymbols) {

                if (isCorrelated(candidate, open)) {
                    log.info(
                        "OPEN-POSITION CORRELATION: {} blocked due to open {}",
                        candidate,
                        open
                    );
                    blocked = true;
                    break;
                }
            }

            if (!blocked) {
                result.add(candidate);
            }
        }

        return result;
    }

    private boolean isCorrelated(String a, String b) {
        if (a.equals(b)) {
            return true;
        }

        List<String> aCorr = CORRELATION_GROUPS.get(a);
        if (aCorr != null && aCorr.contains(b)) {
            return true;
        }

        List<String> bCorr = CORRELATION_GROUPS.get(b);
        return bCorr != null && bCorr.contains(a);
    }

    // ======================================================================
    //  CORRELATION FILTER
    //  Input: ranked list of symbols (high → low)
    //  Output: diversified list where correlated symbols are removed
    // ======================================================================
//    public List<String> filterCorrelatedSymbols(List<String> rankedSymbols) {
//        if (rankedSymbols == null || rankedSymbols.isEmpty()) {
//            return rankedSymbols;
//        }
//
//        Set<String> kept = new LinkedHashSet<>();
//        Set<String> blocked = new LinkedHashSet<>();
//
//        for (String symbol : rankedSymbols) {
//
//            if (blocked.contains(symbol)) {
//                continue; // skip correlated symbol
//            }
//
//            kept.add(symbol);
//
//            List<String> correlated = CORRELATION_GROUPS.get(symbol);
//            if (correlated != null) {
//                correlated.stream()
//                    .filter(rankedSymbols::contains)
//                    .forEach(blocked::add);
//            }
//       }
//
//        return new ArrayList<>(kept);
//    }
    
    public Map<String, String> explainCorrelationBlocks(List<String> rankedSymbols) {
        Map<String, String> blockedBy = new HashMap<>();
        Set<String> rankedSet = new LinkedHashSet<>(rankedSymbols);

        for (String symbol : rankedSymbols) {
            if (blockedBy.containsKey(symbol)) {
                continue;
            }

            List<String> correlated = CORRELATION_GROUPS.get(symbol);
            if (correlated != null) {
                for (String c : correlated) {
                    if (rankedSet.contains(c)) {
                        blockedBy.putIfAbsent(c, symbol);
                    }
                }
            }
        }
        return blockedBy;
    }


    // ======================================================================
    //  EXISTING PUBLIC API
    // ======================================================================
    public List<String> getWatchlist(long userId, String watchlistName) {
        return hardcodedWatchlist;
    }
    
    public List<String> getCorrelatedSymbols(String symbol) {
        return CORRELATION_GROUPS.getOrDefault(symbol, List.of());
    }

}
