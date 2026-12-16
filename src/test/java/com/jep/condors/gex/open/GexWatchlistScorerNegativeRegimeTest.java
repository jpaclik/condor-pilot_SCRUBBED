package com.jep.condors.gex.open;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.jep.condors.gex.open.GexWatchlistScorer.GexSymbolRank;

class GexWatchlistScorerNegativeRegimeTest {

    private final GexWatchlistScorer scorer = new GexWatchlistScorer();

    private final Map<String, Double> prices = Map.of("BULL", 100.0, "BEAR", 200.0);
    private final Map<String, Double> regime = Map.of("BULL", 2_000_000.0, "BEAR", -2_000_000.0);
    private final Map<String, Double> putConf = Map.of("BULL", 0.5, "BEAR", 0.5);
    private final Map<String, Double> callConf = Map.of("BULL", 0.5, "BEAR", 0.5);

    private List<String> symbols(List<GexSymbolRank> ranks) {
        return ranks.stream().map(GexSymbolRank::getSymbol).toList();
    }

    @Test
    void dropsNegativeRegimeByDefault() {
        List<GexSymbolRank> ranks =
                scorer.scoreWatchlist(prices, regime, putConf, callConf, null, false);
        assertThat(symbols(ranks)).containsExactly("BULL");
    }

    @Test
    void fiveArgOverloadDropsNegativeRegime() {
        // back-compat path used by every credit caller — must stay byte-for-byte
        List<GexSymbolRank> ranks =
                scorer.scoreWatchlist(prices, regime, putConf, callConf, null);
        assertThat(symbols(ranks)).containsExactly("BULL");
    }

    @Test
    void retainsNegativeRegimeWhenAllowed() {
        List<GexSymbolRank> ranks =
                scorer.scoreWatchlist(prices, regime, putConf, callConf, null, true);
        assertThat(symbols(ranks)).containsExactlyInAnyOrder("BULL", "BEAR");
    }
}
