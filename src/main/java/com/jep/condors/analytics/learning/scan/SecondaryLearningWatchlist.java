package com.jep.condors.analytics.learning.scan;

import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import org.springframework.stereotype.Service;

@Service
public class SecondaryLearningWatchlist {

    /*
     * ================================================================
     *  PURPOSE
     *  --------
     *  This watchlist exists ONLY for learning / labeling.
     *  Symbols here may be:
     *   - Too volatile
     *   - Earnings-prone
     *   - Marginally liquid
     *
     *  Never use this list for live trading decisions.
     * ================================================================
     */

    // ----------------------------------------------------------------
    //  BROAD MARKET & STYLE ETFS
    // ----------------------------------------------------------------
    private static final String[] MARKET_ETFS = {
        "DIA","RSP","MDY","IJR","IWC",
        "VT","ACWI","VTI","VOO"
    };

    // ----------------------------------------------------------------
    //  VOLATILITY / DERIVATIVE PRODUCTS
    // ----------------------------------------------------------------
    private static final String[] VOLATILITY_PRODUCTS = {
        "VXX","UVXY","SVXY"
    };

    // ----------------------------------------------------------------
    //  ADDITIONAL SECTOR ETFS
    // ----------------------------------------------------------------
    private static final String[] EXTENDED_SECTOR_ETFS = {
        "XOP","XME","XRT","XHB","XSD",
        "KRE","IYR","ITA","TAN","ICLN"
    };

    // ----------------------------------------------------------------
    //  HIGH-BETA / STORY STOCKS
    // ----------------------------------------------------------------
    private static final String[] HIGH_BETA_NAMES = {
        "COIN","MARA","RIOT","AFRM","SOFI",
        "HOOD","SNOW","RBLX","DKNG","UPST",
        "CVNA","PLUG","CHPT","LCID","RIVN"
    };

    // ----------------------------------------------------------------
    //  OLD LEADERS / REGIME SHIFTERS
    // ----------------------------------------------------------------
    private static final String[] FORMER_LEADERS = {
        "INTC","CSCO","PYPL","XYZ","BIDU",
        "JD","PDD","ROKU","ZM","DOCU"
    };

    // ----------------------------------------------------------------
    //  COMMODITY / RATE SENSITIVES
    // ----------------------------------------------------------------
    private static final String[] COMMODITY_RATE = {
        "GLD","SLV","USO","UNG",
        "TLT","IEF","SHY","HYG","LQD"
    };

    // ----------------------------------------------------------------
    //  FINANCIAL & MACRO LEVERS
    // ----------------------------------------------------------------
    private static final String[] MACRO_NAMES = {
        "BLK","BX","KKR","APO","COF",
        "AXP","ALLY","USB","PNC"			// Tradier doesn't support DFS - removed it
    };

    // ----------------------------------------------------------------
    //  COMBINED SECONDARY LEARNING LIST
    // ----------------------------------------------------------------
    private static final List<String> secondarySymbols = Arrays.asList(
        concat(
            MARKET_ETFS,
            VOLATILITY_PRODUCTS,
            EXTENDED_SECTOR_ETFS,
            HIGH_BETA_NAMES,
            FORMER_LEADERS,
            COMMODITY_RATE,
            MACRO_NAMES
        )
    );

    private static String[] concat(String[]... arrays) {
        return Arrays.stream(arrays)
                .flatMap(Arrays::stream)
                .distinct()
                .toArray(String[]::new);
    }

    /**
     * Returns a deterministic, de-duplicated list suitable for learning scans.
     */
    public List<String> getSecondaryLearningSymbols() {
        Set<String> ordered = new LinkedHashSet<>(secondarySymbols);
        return List.copyOf(ordered);
    }
}
