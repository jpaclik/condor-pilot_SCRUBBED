package com.jep.condors.analytics.outcome.postprocess;

public interface PositionOutcomePostProcessor {

    /**
     * Post-process a single already-recorded position outcome.
     * Idempotent: safe to call multiple times.
     */
    void postProcess(long positionId);

    /**
     * Post-process all outcomes that have not yet been processed.
     * Intended for batch or startup execution.
     */
    void postProcessAllUnprocessed(long userId);
}
