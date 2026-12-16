package com.jep.condors.gex.profile;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

import com.jep.condors.data.ScoredSpread;

final class GexRowLimiter {

    private GexRowLimiter() {}

    static List<ScoredSpread> limitBySide(List<ScoredSpread> rows, int perSide) {
        if (rows == null || rows.isEmpty()) return List.of();

        List<ScoredSpread> calls = new ArrayList<>();
        List<ScoredSpread> puts  = new ArrayList<>();

        for (ScoredSpread r : rows) {
            if ("CALL".equalsIgnoreCase(r.getSide())) {
                calls.add(r);
            } else {
                puts.add(r);
            }
        }

        // Nearest-the-money selection:
        // - PUTS: take highest strikes (closest to ATM on the put side)
        // - CALLS: take lowest strikes (closest to ATM on the call side)
        Comparator<ScoredSpread> byShortStrikeAsc =
    	    Comparator.comparing(
    	        (ScoredSpread s) -> s.getShortLeg() == null ? (Double) null : s.getShortLeg().getStrike(),
    	        Comparator.nullsLast(Double::compareTo)
    	    );

    	puts.sort(byShortStrikeAsc.reversed()); // high → low
    	calls.sort(byShortStrikeAsc);           // low  → high

        int pEnd = Math.min(perSide, puts.size());
        int cEnd = Math.min(perSide, calls.size());

        List<ScoredSpread> out = new ArrayList<>(pEnd + cEnd);
        out.addAll(puts.subList(0, pEnd));
        out.addAll(calls.subList(0, cEnd));
        return out;
    }
}
