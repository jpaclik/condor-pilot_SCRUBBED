package com.jep.condors.gex.open;

import java.text.DecimalFormat;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

import org.springframework.stereotype.Service;

import com.jep.condors.gex.open.SpreadTypeDecider.SpreadDecision;
import lombok.Builder;
import lombok.Getter;
import lombok.extern.slf4j.Slf4j;

/**
 * Watchlist-level GEX ranking.
 *
 * Stage 3 version:
 * - Does NOT require callClustersBySymbol / putClustersBySymbol.
 * - Uses regime (total GEX) + wall confidence (put/call) to score symbols.
 */
@Service
@Slf4j
public class GexWatchlistScorer {

    public List<GexSymbolRank> scoreWatchlist(
            Map<String, Double> underlyingPrices,
            Map<String, Double> regimeBySymbol,
            Map<String, Double> putWallConfidenceBySymbol,
            Map<String, Double> callWallConfidenceBySymbol
    ) {
        return scoreWatchlist(underlyingPrices, regimeBySymbol, putWallConfidenceBySymbol, callWallConfidenceBySymbol, null);
    }

    public List<GexSymbolRank> scoreWatchlist(
            Map<String, Double> underlyingPrices,
            Map<String, Double> regimeBySymbol,
            Map<String, Double> putWallConfidenceBySymbol,
            Map<String, Double> callWallConfidenceBySymbol,
            SpreadDecision preferredSide
    ) {
        return scoreWatchlist(underlyingPrices, regimeBySymbol, putWallConfidenceBySymbol,
                callWallConfidenceBySymbol, preferredSide, false);
    }

    /**
     * @param allowNegativeRegime when true, symbols with negative signed total GEX (bearish
     *        bias) are retained instead of dropped. Bearish names are the only source of
     *        PUT_DEBIT candidates, so the debit hybrid mode needs them to reach the build
     *        stage. Defaults to false (credit behavior) for every other caller, keeping
     *        live/credit ranking byte-for-byte unchanged.
     */
    public List<GexSymbolRank> scoreWatchlist(
            Map<String, Double> underlyingPrices,
            Map<String, Double> regimeBySymbol,
            Map<String, Double> putWallConfidenceBySymbol,
            Map<String, Double> callWallConfidenceBySymbol,
            SpreadDecision preferredSide,
            boolean allowNegativeRegime
    ) {
        List<GexSymbolRank> rows = new ArrayList<>();

        double maxAbsRegime = regimeBySymbol.values().stream()
                .filter(v -> v != null)
                .mapToDouble(v -> Math.abs(v))
                .max()
                .orElse(0.0);

        for (String symbol : underlyingPrices.keySet()) {

            Double spotObj = underlyingPrices.get(symbol);
            if (spotObj == null) {
                continue;
            }
            double spot = spotObj.doubleValue();
            if (!Double.isFinite(spot) || spot <= 0.0) {
                continue;
            }

            double regime = regimeBySymbol.getOrDefault(symbol, 0.0);

            // Existing rule: drop negative regimes (bearish bias). Exception: the debit
            // hybrid mode (allowNegativeRegime) keeps them, because a PUT_DEBIT redirect
            // can only originate from a bearish symbol. Downstream math already handles a
            // negative regime (regimeNorm clamps low; strength/proxy/bonus use abs).
            if (regime < 0.0 && !allowNegativeRegime) {
                continue;
            }
            if (regime < 0.0) {
                log.debug("GEX scorer: retaining bearish {} (regime={}) for debit-mode redirect",
                        symbol, String.format("%.1f", regime));
            }

            // Normalize regime into 0..1 with neutral midpoint at 0.5
            double regimeNorm = (maxAbsRegime > 0.0)
                    ? clamp01(0.5 + 0.5 * (regime / maxAbsRegime))
                    : 0.5;

            double putConf = safe01(putWallConfidenceBySymbol.get(symbol));
            double callConf = safe01(callWallConfidenceBySymbol.get(symbol));

            // Direction-aware wall confidence: weight the side relevant to the session's
            // dominant spread type. PUT session → put wall matters more; CALL → call wall.
            double wallConf;
            if (preferredSide == SpreadDecision.PUT_VERTICAL) {
                wallConf = clamp01(0.70 * putConf + 0.30 * callConf);
            } else if (preferredSide == SpreadDecision.CALL_VERTICAL) {
                wallConf = clamp01(0.30 * putConf + 0.70 * callConf);
            } else {
                wallConf = Math.max(putConf, callConf);
            }

            // Proxy for wall magnitude when clusters are not provided:
            // use |totalGex| as a strength hint (not a per-wall value, but stable and available).
            double absGexProxy = Math.abs(regime);

            // Stage 3 composite:
            double regimeStrength =
                    (maxAbsRegime > 0.0)
                    ? clamp01(Math.abs(regime) / maxAbsRegime)
                    : 0.0;

            double structurePenalty =
                    (wallConf < 0.15)
                    ? 0.70
                    : 1.0;

            double score = clamp01(
                    (0.45 * regimeNorm)
                  + (0.45 * wallConf)
                  + (0.10 * regimeStrength)
            );
            score *= structurePenalty;
            
            double stabilityBonus =
                    (Math.abs(regime) > 6_000_000)
                    ? 0.05
                    : 0.0;

            score = clamp01(score + stabilityBonus);
            
            rows.add(GexSymbolRank.builder()
                    .symbol(symbol)
                    .spot(spot)
                    .peakShortStrike(Double.NaN)   // not available without clusters
                    .absGex(absGexProxy)           // proxy
                    .normAbsGex(0.0)
                    .wallSharpness(0.0)            // not available without clusters
                    .distPct(0.0)                  // not available without clusters
                    .wallConf(wallConf)
                    .score(score)
                    .build());
        }

        rows.sort(Comparator.comparingDouble(GexSymbolRank::getScore).reversed());
        
        if (log.isDebugEnabled()) {
            log.debug("GEX WATCHLIST RANKING (top {})", Math.min(10, rows.size()));
            log.debug(GexSymbolRank.logHeader());

            rows.stream()
                .limit(10)
                .forEach(r -> log.debug(r.toString()
                    + String.format(" wallConf=%.3f", r.getWallConf())
                ));
        }

        return rows;
    }

    private static double safe01(Double v) {
        if (v == null || !Double.isFinite(v)) {
            return 0.0;
        }
        return clamp01(v.doubleValue());
    }

    private static double clamp01(double v) {
        return (v < 0.0d) ? 0.0d : (v > 1.0d ? 1.0d : v);
    }

    @Getter
    @Builder(toBuilder = true)
    public static class GexSymbolRank {
        private final String symbol;
        private final double spot;
        private final double peakShortStrike;
        private final double absGex;
        private final double normAbsGex;
        private final double wallSharpness;
        private final double distPct;
        private final double wallConf;
        private final double score;

        private static final DecimalFormat DF2 = new DecimalFormat("0.00");
        private static final DecimalFormat DF3 = new DecimalFormat("0.000");
        private static final DecimalFormat DF6 = new DecimalFormat("0.000000");

        public static String logHeader() {
            return String.format(
                    "%-6s %10s %10s %14s %8s %8s %8s %8s",
                    "SYM", "SPOT", "PEAK_K", "|GEX|", "GEX_N",
                    "SHARP", "DIST%", "SCORE"
            );
        }

        @Override
        public String toString() {
            return String.format(
                    "%-6s %10s %10s %14s %8s %8s %8s %8s",
                    symbol,
                    DF2.format(spot),
                    Double.isFinite(peakShortStrike) ? DF2.format(peakShortStrike) : "NaN",
                    DF6.format(absGex),
                    DF3.format(normAbsGex),
                    DF3.format(wallSharpness),
                    DF2.format(distPct * 100.0),
                    DF3.format(score)
            );
        }
    }
}
