package com.jep.condors.gex.data;

import java.util.List;

import com.jep.tw.shared.data.tradier.Option;

/**
 * Max pain (the OI-weighted "pin"): the strike at which the total payoff to option holders is minimized —
 * i.e. where the most open interest expires worthless. Single source of truth shared by the GEX wall
 * dashboard ({@code GexProfileService}) and the search-time entry snapshot so the captured feature matches
 * what the dashboard shows.
 */
public final class MaxPainCalculator {

    private MaxPainCalculator() {}

    /** OI-weighted max-pain strike from a live option chain. Null when the chain is empty or carries no OI. */
    public static Double strike(List<Option> chain) {
        if (chain == null || chain.isEmpty()) return null;

        List<Float> strikes = chain.stream()
                .map(Option::getStrike)
                .filter(Double::isFinite)
                .distinct()
                .sorted()
                .toList();

        if (strikes.isEmpty()) return null;

        double bestStrike = strikes.get(0);
        double bestPain = Double.POSITIVE_INFINITY;

        for (double p : strikes) {
            double pain = 0.0;
            for (Option opt : chain) {
                int oi = Math.max(0, opt.getOpenInterest());
                if (oi == 0) continue;

                Boolean isCall = isCallOption(opt);
                if (isCall == null) continue;

                double k = opt.getStrike();
                double payoff = isCall ? Math.max(0.0, p - k) : Math.max(0.0, k - p);
                pain += payoff * oi;
            }
            if (pain < bestPain) {
                bestPain = pain;
                bestStrike = p;
            }
        }
        return bestPain == Double.POSITIVE_INFINITY ? null : bestStrike;
    }

    /**
     * Direction-aware distance from spot to the max-pain pin, as a percent of spot, signed so that
     * POSITIVE means the pin sits on the side that THREATENS the spread (a pull toward the short strike):
     * for a PUT spread the pin BELOW spot (downside pull); for a CALL spread the pin ABOVE spot (upside
     * pull). Negative = the pin pulls away from the short strike (favorable). Null if inputs are missing.
     */
    public static Double adversePullPct(Double spot, Double maxPainStrike, boolean isCall) {
        if (spot == null || maxPainStrike == null || spot <= 0.0) return null;
        return isCall
                ? (maxPainStrike - spot) / spot * 100.0
                : (spot - maxPainStrike) / spot * 100.0;
    }

    private static Boolean isCallOption(Option opt) {
        String t = opt.getOptionType();
        if (t != null) {
            String u = t.trim().toUpperCase();
            if ("CALL".equals(u) || "C".equals(u)) return true;
            if ("PUT".equals(u)  || "P".equals(u)) return false;
        }
        String sym = opt.getSymbol();
        if (sym != null) {
            for (int i = sym.length() - 1; i >= 0; i--) {
                char ch = sym.charAt(i);
                if (ch == 'C') return true;
                if (ch == 'P') return false;
                if (Character.isDigit(ch)) continue;
            }
        }
        return null;
    }
}
