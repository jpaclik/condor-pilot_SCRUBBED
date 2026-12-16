package com.jep.condors.analytics.learning;

import com.jep.condors.analytics.outcome.ExitReason;
import com.jep.condors.analytics.outcome.PositionOutcomeEntity;

public final class RegretHeuristics {

    private RegretHeuristics() {
    }

    /**
     * v1 scoring: 0 (no regret) .. 100 (high regret)
     * Keep it simple and deterministic; refine later once PLRs exist.
     */
    public static int score(PositionOutcomeEntity outcome) {

        int score = 0;

        // Losing money is regretful
        if (outcome.getRealizedPlDollars() < 0) {
            score += 40;
        }

        // Certain exit reasons imply elevated regret / danger
        ExitReason reason = outcome.getExitReason();
        if (reason == ExitReason.MAX_LOSS_AVOIDANCE) {
            score += 40;
        } else if (reason == ExitReason.STOP_LOSS) {
            score += 25;
        } else if (reason == ExitReason.EMERGENCY_CLOSE) {
            // Panic exit: either genuinely dangerous or an overreaction.
            // Treat as equivalent to stop-loss until back-testing can distinguish.
            score += 25;
        } else if (reason == ExitReason.ROLL_EXHAUSTION) {
            score += 20;
        } else if (reason == ExitReason.SYSTEM_FORCED) {
            score += 15;
        }

        // Rolling a lot is usually "something went wrong"
        int rolls = outcome.getRollCount();
        if (rolls >= 3) {
            score += 20;
        } else if (rolls == 2) {
            score += 10;
        } else if (rolls == 1) {
            score += 5;
        }

        // Clamp to 0..100
        if (score < 0) {
            score = 0;
        }
        if (score > 100) {
            score = 100;
        }

        return score;
    }
}
