package com.jep.condors.gex.entry.regime;

import java.util.List;

public record RegimeDecision(
        boolean allowEntry,
        List<RegimeBlockReason> reasons
) {
    public static RegimeDecision allow() {
        return new RegimeDecision(true, List.of());
    }

    public static RegimeDecision block(List<RegimeBlockReason> reasons) {
        return new RegimeDecision(false, List.copyOf(reasons));
    }
}
