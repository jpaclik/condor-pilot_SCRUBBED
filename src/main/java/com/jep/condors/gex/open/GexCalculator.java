package com.jep.condors.gex.open;

import java.lang.reflect.Method;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.OptionalDouble;
import java.util.function.Predicate;
import java.util.function.ToDoubleFunction;
import java.util.function.ToLongFunction;

import com.jep.condors.data.ScoredSpread;
import com.jep.tw.shared.data.tradier.Option;

import lombok.NonNull;
import lombok.extern.slf4j.Slf4j;

/**
 * Computes GEX for the SHORT leg only (ScoredSpread.shortLeg).
 * Formula: | delta * gamma * openInterest * underlyingPrice |
 *
 * Also provides a signed "total GEX" across a full option chain:
 * Calls = +, Puts = - (sign comes from hedge direction).
 *
 * All helpers here are null-safe and tolerant of Float/Double, Integer/Long.
 */

@Slf4j
public class GexCalculator {
	
	public static <T> double computeTotalGexSigned(
	        List<T> chain,
	        double underlyingPrice,
	        ToDoubleFunction<T> gammaFn,
	        ToLongFunction<T> oiFn,
	        Predicate<T> isCallFn
	) {
	    if (chain == null || chain.isEmpty() || underlyingPrice <= 0.0d || !Double.isFinite(underlyingPrice)) {
	        return 0.0d;
	    }
	    double factor = 100.0d * underlyingPrice;
	    double total = 0.0d;

	    for (T row : chain) {
	        if (row == null) {
	            continue;
	        }
	        double gamma = 0.0d;
	        try {
	            gamma = gammaFn.applyAsDouble(row);
	        } catch (Exception e) {
	            // skip rows with missing greeks
	            continue;
	        }

	        long oi = oiFn.applyAsLong(row);
	        if (!Double.isFinite(gamma) || oi <= 0L) {
	            continue;
	        }

	        // Use |gamma| and put the sign into call/put
	        double gammaAbs = Math.abs(gamma);
	        double term = gammaAbs * oi * factor;

	        // Calls = +, Puts = −
	        total += isCallFn.test(row) ? term : -term;
	    }
	    return total;
	}
	

	/**
	 * Compute TOTAL GEX ($ notional) across the full option chain.
	 * Sign convention: Calls = +, Puts = -.
	 * Notional scaling uses 100 * underlyingPrice.
	 */
	public static double computeTotalGexNotional(@NonNull List<Option> chain, double underlyingPrice) {
	    if (chain == null || chain.isEmpty() || underlyingPrice <= 0.0d || !Double.isFinite(underlyingPrice)) {
	        return 0.0d;
	    }

	    double notionalFactor;
	    // Tradier gamma is per 1% change → use S^2 / 100; multiply by contract size (100)
	    notionalFactor = (underlyingPrice * underlyingPrice / 100.0d) * 100.0d; // == underlyingPrice^2

	    double total = 0.0d;
	    for (Option opt : chain) {
	        if (opt == null || opt.getGreeks() == null) {
	            continue;
	        }

	        Number gammaNum = opt.getGreeks().getGamma();
	        Number oiNum    = opt.getOpenInterest();
	        if (gammaNum == null || oiNum == null) {
	            continue;
	        }

	        double gamma = toDouble(gammaNum);
	        long oi      = (long) toDouble(oiNum);
	        if (!Double.isFinite(gamma) || oi <= 0L) {
	            continue;
	        }

	        // Use |gamma| and encode sign via call/put
	        double gammaAbs = Math.abs(gamma);
	        double perStrike = gammaAbs * oi * notionalFactor;

	        total += opt.isCall() ? perStrike : -perStrike;
	    }
	    return total;
	}
	
	public static double computeDangerThreshold(double maxAbsGex) {
	    double pct = maxAbsGex * 0.15;
	    return Math.max(pct, 500_000.0);
	}

    /**
     * Compute absolute GEX for the short leg of a single spread.
     * Uses ScoredSpread.shortLeg.
     */
    public double computeShortLegGexAbs(@NonNull ScoredSpread spread, double underlyingPrice) {
        Option shortLeg = spread.getShortLeg();
        if (shortLeg == null) {
            return 0.0d;
        }

        Number deltaNum = getDelta(shortLeg);
        Number gammaNum = getGamma(shortLeg);
        Number oiNum    = getOpenInterest(shortLeg);

        if (deltaNum == null || gammaNum == null || oiNum == null) {
            return 0.0d;
        }

        double delta = toDouble(deltaNum);
        double gamma = toDouble(gammaNum);
        double oi    = toDouble(oiNum);

        // |delta * gamma * OI * price|
        double gex = Math.abs(delta * gamma * oi * underlyingPrice);
        return Double.isFinite(gex) ? gex : 0.0d;
    }

    /**
     * Compute a normalized 0..1 "GEX score" for a spread's short leg,
     * based on the max |GEX| observed across the provided list.
     * If the entire list has zero GEX, returns 0.
     */
    public double computeShortLegGexScore(@NonNull ScoredSpread spread,
                                          @NonNull List<ScoredSpread> allSpreads,
                                          double underlyingPrice) {
        double myAbs = computeShortLegGexAbs(spread, underlyingPrice);
        double maxAbs = maxAbsGex(allSpreads, underlyingPrice);
        if (maxAbs <= 0.0d) {
            return 0.0d;
        }
        double score = myAbs / maxAbs;
        return clamp01(score);
    }

    /**
     * Returns the maximum absolute short-leg GEX in the list.
     */
    public double maxAbsGex(@NonNull List<ScoredSpread> spreads, double underlyingPrice) {
        OptionalDouble max = spreads.stream()
                .filter(Objects::nonNull)
                .mapToDouble(s -> computeShortLegGexAbs(s, underlyingPrice))
                .max();
        return max.isPresent() ? max.getAsDouble() : 0.0d;
    }
    
 // ===== GexCalculator helpers (JSON-informed, S² scaling) =====

    public static Map<Double, Double> gexByStrike(
            List<?> chain,
            LocalDate expiration,   // optional; will be best-effort matched if your Option exposes it
            double spot,
            int contractSize
    ) {
        Map<Double, Double> byStrike = new HashMap<>();
        if (chain == null || chain.isEmpty() || !Double.isFinite(spot) || spot <= 0.0d) {
            return byStrike;
        }

        // Tradier-style gamma per 1% move ⇒ notional = (S^2/100)*contractSize == S^2 if contractSize==100
        // We keep it explicit in case you ever change contractSize.
        final double notionalFactor = (spot * spot / 100.0d) * Math.max(1, contractSize);

        for (Object o : chain) {
            if (o == null) { 
                continue; 
            }

            // Optional expiration filter (best effort)
            if (expiration != null) {
                LocalDate optExp = tryGetExpiration(o);
                if (optExp != null && !expiration.equals(optExp)) { 
                    continue; 
                }
            }

            Double strike = tryGetStrike(o);
            if (strike == null || !Double.isFinite(strike)) { 
                continue; 
            }

            long oi = tryGetOpenInterest(o);
            if (oi <= 0L) { 
                continue; 
            }

            double gamma = tryGetGamma(o);
            if (!Double.isFinite(gamma) || gamma == 0.0d) { 
                continue; 
            }

            // Per-strike notional, signed by side
            double perStrike = gamma * oi * notionalFactor;
            boolean isCall = tryIsCall(o);
            double signed = isCall ? perStrike : -perStrike;

            byStrike.merge(strike, signed, Double::sum);
        }
        return byStrike;
    }

    // ===== helpers tailored to your JSON-backed Option shape =====
    // We keep them reflection-based so this compiles even if your Option getters differ slightly.
    // They now prioritize names your JSON implies: type/strike/open_interest/greeks.gamma.

    private static Double tryGetStrike(Object opt) {
        Double v = tryCallDouble(opt, "getStrike");
        if (v != null) { 
            return v; 
        }
        // occasional alternate names
        v = tryCallDouble(opt, "getStrikePrice");
        if (v != null) { 
            return v; 
        }
        return null;
    }

    private static long tryGetOpenInterest(Object opt) {
        Long v = tryCallLong(opt, "getOpenInterest"); // maps JSON open_interest
        if (v != null) { 
            return v; 
        }
        v = tryCallLong(opt, "getOi");
        if (v != null) { 
            return v; 
        }
        return 0L;
    }

    private static double tryGetGamma(Object opt) {
        // Most common: option.getGreeks().getGamma()
        Object greeks = tryCall(opt, "getGreeks");
        if (greeks != null) {
            Double g = tryCallDouble(greeks, "getGamma");
            if (g != null && Double.isFinite(g)) { 
                return g; 
            }
            // rare alternates
            g = tryCallDouble(greeks, "getGammaPercent");
            if (g != null && Double.isFinite(g)) { 
                return g; 
            }
        }
        // occasional flattening
        Double g = tryCallDouble(opt, "getGamma");
        if (g != null && Double.isFinite(g)) { 
            return g; 
        }
        return 0.0d;
    }

    private static boolean tryIsCall(Object opt) {
        // JSON has "type": CALL/PUT ⇒ expect getType()
        String s = tryCallString(opt, "getType");
        if (s == null) { 
            s = tryCallString(opt, "getOptionType"); 
        }
        if (s == null) { 
            s = tryCallString(opt, "getSide"); 
        }
        if (s != null) {
            String t = s.trim().toUpperCase(Locale.ROOT);
            if ("CALL".equals(t) || "C".equals(t)) { 
                return true; 
            }
            if ("PUT".equals(t) || "P".equals(t)) { 
                return false; 
            }
        }
        Boolean b = tryCallBoolean(opt, "isCall");
        if (b != null) { 
            return b.booleanValue(); 
        }
        // Fallback: assume PUT if unknown (conservative)
        return false;
    }

    private static LocalDate tryGetExpiration(Object opt) {
        // Try a few common names
        Object v = tryCall(opt, "getExpiration");
        if (v == null) { 
            v = tryCall(opt, "getExpirationDate"); 
        }
        if (v == null) { 
            v = tryCall(opt, "getExpDate"); 
        }
        if (v instanceof LocalDate) { 
            return (LocalDate) v; 
        }
        if (v instanceof java.time.LocalDateTime) { 
            return ((java.time.LocalDateTime) v).toLocalDate(); 
        }
        if (v instanceof String) {
            try { 
                return LocalDate.parse((String) v); 
            } catch (Exception ignored) {}
        }
        return null;
    }

    // ===== tiny reflection utilities (unchanged) =====
    private static Object tryCall(Object target, String method) {
        try {
            Method m = target.getClass().getMethod(method);
            return m.invoke(target);
        } catch (Exception ignored) {
            return null;
        }
    }
    private static Double tryCallDouble(Object target, String method) {
        Object v = tryCall(target, method);
        if (v instanceof Number) { 
            return ((Number) v).doubleValue(); 
        }
        if (v instanceof String) {
            try { 
                return Double.valueOf((String) v); 
            } catch (Exception ignored) {}
        }
        return null;
    }
    private static Long tryCallLong(Object target, String method) {
        Object v = tryCall(target, method);
        if (v instanceof Number) { 
            return ((Number) v).longValue(); 
        }
        if (v instanceof String) {
            try { 
                return Long.valueOf((String) v); 
            } catch (Exception ignored) {}
        }
        return null;
    }
    private static Boolean tryCallBoolean(Object target, String method) {
        Object v = tryCall(target, method);
        if (v instanceof Boolean) { 
            return (Boolean) v; 
        }
        return null;
    }
    private static String tryCallString(Object target, String method) {
        Object v = tryCall(target, method);
        return (v != null) ? String.valueOf(v) : null;
    }
    
    // ---- Helpers ----

    private static Number getDelta(Option opt) {
        if (opt == null || opt.getGreeks() == null) {
            return null;
        }
        return opt.getGreeks().getDelta(); // Float/Double
    }

    private static Number getGamma(Option opt) {
        if (opt == null || opt.getGreeks() == null) {
            return null;
        }
        return opt.getGreeks().getGamma(); // Float/Double
    }

    private static Number getOpenInterest(Option opt) {
        if (opt == null) {
            return null;
        }
        // Tradier / your DTO typically exposes Integer or Long
        return opt.getOpenInterest();
    }

    private static double toDouble(Number n) {
        return (n == null) ? 0.0d : n.doubleValue();
    }

    private static double clamp01(double v) {
        if (v < 0.0d) {
            return 0.0d;
        }
        if (v > 1.0d) {
            return 1.0d;
        }
        return v;
    }
    
    /**
     * Cluster contiguous strikes into GEX "walls".
     *
     * @param rows           rows (all PUTs or all CALLs)
     * @param minWallGex     minimum |GEX| needed for a strike to be in a wall
     * @param strikeIncrement expected spacing between strikes (e.g. $5)
     */
    public static List<GexCluster> clusterGexWalls(
            List<GexRow> rows,
            double unusedMinWallGex,      // ignored — dynamic threshold replaces it
            double strikeIncrement,
            double underlyingPrice
    ) {
        List<GexCluster> clusters = new ArrayList<>();
        if (rows == null || rows.isEmpty()) {
            return clusters;
        }

	     // 1) Compute max |GEX| for this chain
	     // ============================================================
	     double maxAbsGex = rows.stream()
	             .mapToDouble(r -> Math.abs(r.getSignedGex()))
	             .max()
	             .orElse(0.0);
	
	     if (maxAbsGex <= 0.0) {
	         return clusters;
	     }
	
	     // Also track total absolute GEX to estimate how dominant a wall is
	     double totalChainAbsGex = rows.stream()
	             .mapToDouble(r -> Math.abs(r.getSignedGex()))
	             .sum();

        // ============================================================
        // 2) Dynamic threshold:
        //      - 15% of max |GEX|
        //      - floor is intentionally low ($5K) — pctOfMax does the calibration
        // ============================================================
        double pctOfMax = 0.15;             // adjust if needed
        double floor = 5_000.0;            // low floor — dynamic pctOfMax threshold does the real work

        double minWallGex = Math.max(floor, pctOfMax * maxAbsGex);

        log.debug(
        	    "GEX THRESHOLD → maxAbs={}M  pct={}%%  floor={}M  final={}M",
        	    String.format("%.2f", maxAbsGex / 1_000_000.0),
        	    String.format("%.2f", pctOfMax * 100.0),
        	    String.format("%.2f", floor / 1_000_000.0),
        	    String.format("%.2f", minWallGex / 1_000_000.0)
        );

        // ============================================================
        // 3) Sort strikes ascending (cluster left → right)
        // ============================================================
        List<GexRow> sorted = rows.stream()
                .sorted(Comparator.comparingDouble(GexRow::getStrike))
                .toList();

        GexCluster current = null;

        // ============================================================
        // 4) Build clusters using dynamic threshold
        // ============================================================
        for (GexRow r : sorted) {
            double gexAbs = Math.abs(r.getSignedGex());

            if (gexAbs < minWallGex) {
                // Not part of a wall – end current cluster
                if (current != null) {
                    clusters.add(current);
                    current = null;
                }
                continue;
            }

            // Start a cluster?
            if (current == null) {
                current = new GexCluster(r);
                current.setStrikeIncrement(strikeIncrement);
            } else {
            	// Check strike contiguity (allow up to ±2 increments → rule B)
            	double gap = r.getStrike() - current.getHighStrike();
            	double maxGap = (strikeIncrement * 2.0) + 0.001;
            	if (gap <= maxGap) {
            	    current.add(r);
            	} else {
            	    // Break and start new
            	    clusters.add(current);
            	    current = new GexCluster(r);
            	    current.setStrikeIncrement(strikeIncrement);
            	}
            }
        }

        // Add last cluster
        if (current != null) {
            clusters.add(current);
        }

        // ============================================================
        // 5) Remove clusters of size 1, unless the single strike is
        //    dominant enough (≥12% of total chain GEX). Using 12%
        //    instead of 20% to handle stocks with distributed GEX
        //    (e.g. AMAT, semiconductors) where no single strike
        //    individually dominates but one still leads the pack.
        // ============================================================
        clusters.removeIf(c -> {
            if (c.getRows().size() != 1) return false;
            double share = totalChainAbsGex > 0 ? c.getTotalAbsGex() / totalChainAbsGex : 0.0;
            boolean remove = share < 0.12;
            if (remove) {
                log.debug(
                    "GEX SINGLE_STRIKE_PRUNE → strike={} absGex={}M share={} (< 0.12) → removed",
                    String.format("%.1f", c.getPeakStrike()),
                    String.format("%.2f", c.getTotalAbsGex() / 1_000_000.0),
                    String.format("%.3f", share)
                );
            }
            return remove;
        });

        log.debug("GEX AFTER_PRUNE → {} clusters remain", clusters.size());

        if (clusters.isEmpty()) {
            return clusters;
        }

        // ============================================================
        // 6) Compute dominance ratio + wall confidence
        // ============================================================

        // Sort clusters by total GEX (largest first)
        clusters.sort((a, b) -> Double.compare(
                b.getTotalAbsGex(),
                a.getTotalAbsGex()
        ));

        GexCluster dominant = clusters.get(0);
        GexCluster runnerUp = (clusters.size() > 1 ? clusters.get(1) : null);

        double domGex  = dominant.getTotalAbsGex();
        double nextGex = (runnerUp != null ? runnerUp.getTotalAbsGex() : 0.0);
        double ratio   = (nextGex > 0 ? domGex / nextGex : 2.0);

        // Additional guardrails:
        //  - require the dominant cluster to represent a meaningful share of chain GEX
        //  - require the cluster's total |GEX| to comfortably exceed the per-strike threshold
        double domShareOfChain = (totalChainAbsGex > 0.0 ? domGex / totalChainAbsGex : 0.0);
        log.debug(
            "GEX DOMINANCE → domStrike={} domGex={}M minWallGex*2={}M domShare={} ratio={}",
            String.format("%.1f", dominant.getPeakStrike()),
            String.format("%.2f", domGex / 1_000_000.0),
            String.format("%.2f", (minWallGex * 2.0) / 1_000_000.0),
            String.format("%.3f", domShareOfChain),
            String.format("%.2f", ratio)
        );
        if (domGex < (minWallGex * 2.0) || domShareOfChain < 0.12) {
            log.debug(
                "GEX GUARDRAIL_REJECT → domGex={}M < minWallGex*2={}M? {}  domShare={} < 0.12? {} → no wall",
                String.format("%.2f", domGex / 1_000_000.0),
                String.format("%.2f", (minWallGex * 2.0) / 1_000_000.0),
                domGex < (minWallGex * 2.0),
                String.format("%.3f", domShareOfChain),
                domShareOfChain < 0.12
            );
            return new ArrayList<>();
        }

        if (ratio < 1.15) {
            log.debug("GEX RATIO_REJECT → ratio={} < 1.15 → no wall", String.format("%.2f", ratio));
            return new ArrayList<>();
        }

        double wallStrength = domShareOfChain;   // continuous 0..1
        dominant.setWallConfidence( Math.max(0.0, Math.min(1.0, wallStrength)));
        
        // ============================================================
        // 7) Distance-from-spot filtering (5–25% band)
        // ============================================================
        double spot = underlyingPrice;

        List<GexCluster> filtered = new ArrayList<>();
        for (GexCluster c : clusters) {

            double peakStrike = c.getPeakStrike();
            double pctDist = Math.abs((peakStrike - spot) / spot);

            boolean withinBand = (pctDist >= 0.01 && pctDist <= 0.35);
            if (!withinBand) {
                continue;
            }

            // ========================================================
            // 8) Noise tolerance: allow small tails for medium walls
            // ========================================================
            int clusterWidth = c.getRows().size();
            double domWallStrength = dominant.getWallConfidence();

            boolean cleanEnough =
                   (clusterWidth <= 3)
                || (clusterWidth <= 6 && domWallStrength >= 0.40);
            
            if (!cleanEnough) {
                continue;
            }

            filtered.add(c);
        }

        if (filtered.isEmpty()) {
            return filtered;
        }

        // Ensure filtered clusters are sorted by totalAbsGex (dominant first)
        filtered.sort((a, b) -> Double.compare(b.getTotalAbsGex(), a.getTotalAbsGex()));

        // Re-apply wallConfidence to the dominant of the returned list
        GexCluster filteredDominant = filtered.get(0);
        double filteredDomGex = filteredDominant.getTotalAbsGex();
        double filteredDomShare = (totalChainAbsGex > 0.0 ? filteredDomGex / totalChainAbsGex : 0.0);
        filteredDominant.setWallConfidence(Math.max(0.0, Math.min(1.0, filteredDomShare)));

        return filtered;    
    }
    
}
