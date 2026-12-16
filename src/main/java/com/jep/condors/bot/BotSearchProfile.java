package com.jep.condors.bot;

import com.jep.condors.candidate.watch.WatcherGuards.TradingWindow;
import com.jep.condors.gex.search.stage.support.SearchProfile;

public enum BotSearchProfile {

    CONSERVATIVE,
    MODERATE,
    AGGRESSIVE;

    /** Maps this base profile to the window-specific SearchProfile variant. Returns null for NONE window. */
    public SearchProfile toSearchProfile(TradingWindow window) {
        return switch (window) {
            case ECON -> switch (this) {
                case CONSERVATIVE -> SearchProfile.ECON_CONSERVATIVE;
                case MODERATE     -> SearchProfile.ECON_MODERATE;
                case AGGRESSIVE   -> SearchProfile.ECON_AGGRESSIVE;
            };
            case GEX -> switch (this) {
                case CONSERVATIVE -> SearchProfile.GEX_CONSERVATIVE;
                case MODERATE     -> SearchProfile.GEX_MODERATE;
                case AGGRESSIVE   -> SearchProfile.GEX_AGGRESSIVE;
            };
            case NONE -> null;
        };
    }
}
