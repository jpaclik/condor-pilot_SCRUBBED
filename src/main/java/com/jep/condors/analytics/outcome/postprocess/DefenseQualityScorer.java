package com.jep.condors.analytics.outcome.postprocess;

import java.util.ArrayList;
import java.util.List;

import org.springframework.stereotype.Service;

import com.jep.condors.analytics.outcome.PositionOutcomeEntity;
import com.jep.condors.gex.defence.EdgeLossSeverity;

@Service
public class DefenseQualityScorer {

    public Result score(PositionOutcomeEntity o) {

        int score = 100;
        List<String> reasons = new ArrayList<>();

        /* ======================
         * Risk persistence
         * ====================== */

        int warnMin = nz(o.getMinutesInWarn());
        if (warnMin > 0) {
            int p = (int) Math.min(warnMin * 0.10, 10);
            score -= p;
            reasons.add("-" + p + " prolonged WARN (" + warnMin + "m)");
        }

        int dangerMin = nz(o.getMinutesInDanger());
        if (dangerMin > 0) {
            int p = (int) Math.min(dangerMin * 0.30, 20);
            score -= p;
            reasons.add("-" + p + " prolonged DANGER (" + dangerMin + "m)");
        }

        /* ======================
         * Edge loss
         * ====================== */

        if (Boolean.TRUE.equals(o.getEdgeLost())) {
            score -= 10;
            reasons.add("-10 edge lost");

            if (o.getMaxEdgeLossSeverity() != null) {
                switch (o.getMaxEdgeLossSeverity()) {
                    case WARNING -> {
                        score -= 3;
                        reasons.add("-3 edge loss severity WARNING");
                    }
                    case ACTIONABLE -> {
                        score -= 7;
                        reasons.add("-7 edge loss severity ACTIONABLE");
                    }
                    case CRITICAL -> {
                        score -= 15;
                        reasons.add("-15 edge loss severity CRITICAL");
                    }
                }
            }

            if (o.getMinutesToEdgeLoss() != null
                    && o.getMinutesToEdgeLoss() < 120) {
                score -= 5;
                reasons.add("-5 early edge loss (<120m)");
            }
        }

        /* ======================
         * Decision quality
         * ====================== */

        int flips = nz(o.getDecisionFlipCount());
        if (flips > 0) {
            int p = Math.min(flips * 2, 10);
            score -= p;
            reasons.add("-" + p + " decision flip-flops (" + flips + ")");
        }

        if (o.getFirstDangerMinutes() != null
                && o.getFirstDangerMinutes() > 180) {
            score -= 5;
            reasons.add("-5 late reaction to DANGER");
        }

        /* ======================
         * Execution discipline
         * ====================== */

        if (Boolean.TRUE.equals(o.getActionRecommendedButNotExecuted())) {
            score -= 10;
            reasons.add("-10 recommended action not executed");
        }

        /* ======================
         * Terminal failure
         * ====================== */

        if (Boolean.TRUE.equals(o.getDefensiveExit())
                && o.getMaxEdgeLossSeverity() == EdgeLossSeverity.CRITICAL) {
            score -= 20;
            reasons.add("-20 defensive exit under CRITICAL conditions");
        }

        score = Math.max(0, Math.min(100, score));

        return new Result(
                score,
                reasons.isEmpty()
                        ? "No material defensive penalties"
                        : String.join("; ", reasons)
        );
    }

    private int nz(Integer v) {
        return v == null ? 0 : v;
    }

    /* ======================
     * Result wrapper
     * ====================== */

    public record Result(int score, String breakdown) {}
}
