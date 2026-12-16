package com.jep.condors.gex.search.stage.support;

/**
 * The three knob profiles seeded by {@link KnobProfileInitializer}.
 * Pass to {@link com.jep.condors.gex.search.stage.StagedSearchOrch} to
 * control how aggressively candidates are filtered and scored.
 */
public enum SearchProfile {

    // Window-neutral profiles (conservative/aggressive axis applies to all knobs)
    CONSERVATIVE,
    MODERATE,
    AGGRESSIVE,

    // Econ window (35-45 DTE): econ-heavy scoring; gex reduced (0.25) vs GEX window (0.30)
    ECON_CONSERVATIVE,
    ECON_MODERATE,
    ECON_AGGRESSIVE,

    // GEX window (post-monthly expiration, Wed+7 trading days): gex-elevated scoring (gex=0.35, econ=0.20)
    GEX_CONSERVATIVE,
    GEX_MODERATE,
    GEX_AGGRESSIVE;

    /** Returns the profile name as stored in the database (matches KnobProfileInitializer). */
    public String profileName() {
        return name();
    }
}
