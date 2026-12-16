package com.jep.condors.gex.defence;

import java.util.Objects;
import java.util.Optional;

import com.jep.condors.gex.data.GexBias;

public final class EdgeLostHeuristics {

    private EdgeLostHeuristics() {
    }

    /* ============================================================
     * Tunables (start conservative; tune with outcomes later)
     * ============================================================ */

    // Delta-based early warning/trigger
    private static final float WARN_DELTA = 0.25f;
    private static final float ACTION_DELTA = 0.30f;
    private static final float CRITICAL_DELTA = 0.40f;

    // Minimum delta growth from entry before the fall-through WARNING fires.
    // Suppresses false positives for positions entered at/near WARN_DELTA (e.g. delta=-0.255
    // at entry immediately exceeds 0.25 with zero movement). Only applied when entry delta
    // was already >= WARN_DELTA; positions entered below the threshold use absolute checks only.
    private static final float DELTA_GROWTH_WARN = 0.03f;
    
    // Signed GEX thresholds (absolute levels are system-dependent; tune)
    private static final double BULLISH_GEX_ACTION = 2_000_000.0;
    private static final double BEARISH_GEX_ACTION = -2_000_000.0;

    // If distance-to-wall is available, treat <= this as “near wall”
    // Units depend on your snapshot (could be % or $). Start as a small number.
    private static final double NEAR_WALL = 1.50;

    /* ============================================================
     * Inputs: keep this adapter-like so you can map from your entities
     * ============================================================ */

    public record Inputs(
            SpreadType spreadType,

            // Deltas (current)
            Float shortCallDelta,
            Float shortPutDelta,

            // Entry deltas — used to suppress false positives for positions entered at/near
            // WARN_DELTA. Null-safe: if absent, falls back to absolute threshold behaviour.
            Float entryShortCallDelta,
            Float entryShortPutDelta,

            // OTM and profit %
            Double otmPercentCall,
            Double otmPercentPut,
            Double currentProfitPct,

            // GEX structure
            String dominantWallSide,          // e.g. "CALL", "PUT", "NONE" (whatever you already store)
            Double distanceToCallWall,        // may be null
            Double distanceToPutWall,         // may be null
            Double signedTotalGex,            // may be null

            // Optional context (future expansion)
            GexBias gexBias,                   // e.g. "BULLISH"/"BEARISH"/"NEUTRAL"
            String smaRegime,                 // e.g. "ABOVE"/"BELOW"
            String ivrBucket                  // e.g. "LOW"/"MID"/"HIGH"
    ) {
    }

    /* ============================================================
     * Public API
     * ============================================================ */

    public static Optional<EdgeLossResult> edgeLost(Inputs in) {
        Objects.requireNonNull(in, "inputs");
        Objects.requireNonNull(in.spreadType(), "spreadType");

        return switch (in.spreadType()) {
            case IRON_CONDOR -> edgeLostIronCondor(in);
            case CALL_CREDIT -> edgeLostCallCredit(in);
            case PUT_CREDIT -> edgeLostPutCredit(in);
        };
    }

    /* ============================================================
     * Per-spread logic
     * ============================================================ */

    private static Optional<EdgeLossResult> edgeLostIronCondor(Inputs in) {
        // IC edge is “contained on both sides”.
        // If either short delta expands AND there is no meaningful wall information, edge is likely gone.

        Float call = absOrNull(in.shortCallDelta());
        Float put = absOrNull(in.shortPutDelta());

        boolean callThreat = call != null && call >= WARN_DELTA;
        boolean putThreat = put != null && put >= WARN_DELTA;

        if (!callThreat && !putThreat) {
            return Optional.empty();
        }

        // Escalate if a side is expanding and you have no wall containment signal.
        boolean noWallInfo =
                isNone(in.dominantWallSide())
                        && in.distanceToCallWall() == null
                        && in.distanceToPutWall() == null;

        if (noWallInfo) {
            EdgeLossSeverity sev = severityFromMaxDelta(call, put);
            return Optional.of(EdgeLossResult.lost(sev, "IC_EDGE_LOST_NO_WALL_INFO"));
        }

        // If wall distances exist, treat “moving away from safety” as higher risk.
        // (We don’t have time-series here; so we use a conservative “near wall + delta expansion” trigger.)
        boolean nearCallWall = in.distanceToCallWall() != null && in.distanceToCallWall() <= NEAR_WALL;
        boolean nearPutWall = in.distanceToPutWall() != null && in.distanceToPutWall() <= NEAR_WALL;

        // If you’re already near a wall AND delta is expanding -> actionable
        if ((nearCallWall && call != null && call >= ACTION_DELTA)
                || (nearPutWall && put != null && put >= ACTION_DELTA)) {
            return Optional.of(EdgeLossResult.lost(EdgeLossSeverity.ACTIONABLE, "IC_EDGE_LOST_NEAR_WALL_AND_DELTA"));
        }

        // Otherwise, warning if one side delta is expanding
        return Optional.of(EdgeLossResult.lost(EdgeLossSeverity.WARNING, "IC_EDGE_WARNING_DELTA_EXPANDING"));
    }

    private static Optional<EdgeLossResult> edgeLostCallCredit(Inputs in) {

        Float call = absOrNull(in.shortCallDelta());
        if (call == null) {
            return Optional.empty();
        }

        Double otm = in.otmPercentCall();
        Double pnlPct = in.currentProfitPct();

        boolean nearStrike =
                otm != null && otm <= 3.0;              // % OTM compression

        boolean lossConfirmed =
                pnlPct != null && pnlPct <= -25.0;      // loss confirmation gate

        /* ============================================================
         * VERTICAL-TIGHT EARLY EDGE LOSS (movement-gated)
         * ============================================================ */

        if (call >= 0.20f && (nearStrike || lossConfirmed)) {

            EdgeLossSeverity sev =
                    call >= 0.30f ? EdgeLossSeverity.CRITICAL
                            : EdgeLossSeverity.ACTIONABLE;

            String reason = nearStrike
                    ? "CALL_VERT_EDGE_LOST_NEAR_STRIKE"
                    : "CALL_VERT_EDGE_LOST_LOSS_CONFIRMED";

            return Optional.of(EdgeLossResult.lost(sev, reason));
        }

        /* ============================================================
         * EXISTING GEX / STRUCTURAL CONFIRMATION (higher deltas)
         * ============================================================ */

        if (call < WARN_DELTA) {
            return Optional.empty();
        }

        boolean noCallWallSignal =
                isNone(in.dominantWallSide())
                        && in.distanceToCallWall() == null;

        double gex = in.signedTotalGex() != null ? in.signedTotalGex() : 0.0;

        if (gex >= BULLISH_GEX_ACTION && noCallWallSignal) {
            EdgeLossSeverity sev =
                    call >= CRITICAL_DELTA ? EdgeLossSeverity.CRITICAL
                            : call >= ACTION_DELTA ? EdgeLossSeverity.ACTIONABLE
                            : EdgeLossSeverity.WARNING;

            return Optional.of(
                    EdgeLossResult.lost(sev, "CALL_EDGE_LOST_BULLISH_GEX_NO_CALL_WALL")
            );
        }

        boolean nearCallWall =
                in.distanceToCallWall() != null && in.distanceToCallWall() <= NEAR_WALL;

        if (nearCallWall && call >= ACTION_DELTA) {
            return Optional.of(
                    EdgeLossResult.lost(
                            EdgeLossSeverity.ACTIONABLE,
                            "CALL_EDGE_LOST_NEAR_CALL_WALL_AND_DELTA"
                    )
            );
        }

        // Suppress fall-through WARNING if entry delta was already at/above WARN_DELTA
        // and delta hasn't grown meaningfully — avoids false positives from day 1.
        Float entryCall = absOrNull(in.entryShortCallDelta());
        if (entryCall != null && entryCall >= WARN_DELTA && (call - entryCall) < DELTA_GROWTH_WARN) {
            return Optional.empty();
        }

        return Optional.of(
                EdgeLossResult.lost(
                        EdgeLossSeverity.WARNING,
                        "CALL_EDGE_WARNING_DELTA_EXPANDING"
                )
        );
    }

    private static Optional<EdgeLossResult> edgeLostPutCredit(Inputs in) {

        Float put = absOrNull(in.shortPutDelta());
        if (put == null) {
            return Optional.empty();
        }

        Double otm = in.otmPercentPut();
        Double pnlPct = in.currentProfitPct();

        boolean nearStrike =
                otm != null && otm <= 3.0;              // % OTM compression

        boolean lossConfirmed =
                pnlPct != null && pnlPct <= -25.0;      // loss confirmation gate

        /* ============================================================
         * VERTICAL-TIGHT EARLY EDGE LOSS (movement-gated)
         * ============================================================ */

        if (put >= 0.20f && (nearStrike || lossConfirmed)) {

            EdgeLossSeverity sev =
                    put >= 0.30f ? EdgeLossSeverity.CRITICAL
                            : EdgeLossSeverity.ACTIONABLE;

            String reason = nearStrike
                    ? "PUT_VERT_EDGE_LOST_NEAR_STRIKE"
                    : "PUT_VERT_EDGE_LOST_LOSS_CONFIRMED";

            return Optional.of(EdgeLossResult.lost(sev, reason));
        }

        /* ============================================================
         * EXISTING GEX / STRUCTURAL CONFIRMATION (higher deltas)
         * ============================================================ */

        if (put < WARN_DELTA) {
            return Optional.empty();
        }

        boolean noPutWallSignal =
                isNone(in.dominantWallSide())
                        && in.distanceToPutWall() == null;

        double gex = in.signedTotalGex() != null ? in.signedTotalGex() : 0.0;

        if (gex <= BEARISH_GEX_ACTION && noPutWallSignal) {
            EdgeLossSeverity sev =
                    put >= CRITICAL_DELTA ? EdgeLossSeverity.CRITICAL
                            : put >= ACTION_DELTA ? EdgeLossSeverity.ACTIONABLE
                            : EdgeLossSeverity.WARNING;

            return Optional.of(
                    EdgeLossResult.lost(sev, "PUT_EDGE_LOST_BEARISH_GEX_NO_PUT_WALL")
            );
        }

        boolean nearPutWall =
                in.distanceToPutWall() != null && in.distanceToPutWall() <= NEAR_WALL;

        if (nearPutWall && put >= ACTION_DELTA) {
            return Optional.of(
                    EdgeLossResult.lost(
                            EdgeLossSeverity.ACTIONABLE,
                            "PUT_EDGE_LOST_NEAR_PUT_WALL_AND_DELTA"
                    )
            );
        }

        // Suppress fall-through WARNING if entry delta was already at/above WARN_DELTA
        // and delta hasn't grown meaningfully — avoids false positives from day 1.
        Float entryPut = absOrNull(in.entryShortPutDelta());
        if (entryPut != null && entryPut >= WARN_DELTA && (put - entryPut) < DELTA_GROWTH_WARN) {
            return Optional.empty();
        }

        return Optional.of(
                EdgeLossResult.lost(
                        EdgeLossSeverity.WARNING,
                        "PUT_EDGE_WARNING_DELTA_EXPANDING"
                )
        );
    }

    /* ============================================================
     * Helpers
     * ============================================================ */

    private static Float absOrNull(Float v) {
        return v == null ? null : Math.abs(v);
    }

    private static boolean isNone(String dominantWallSide) {
        if (dominantWallSide == null) {
            return true;
        }
        String s = dominantWallSide.trim().toUpperCase();
        return s.isEmpty() || s.equals("NONE") || s.equals("UNKNOWN");
    }

    private static EdgeLossSeverity severityFromMaxDelta(Float call, Float put) {
        float max = 0.0f;
        if (call != null) {
            max = Math.max(max, call);
        }
        if (put != null) {
            max = Math.max(max, put);
        }

        if (max >= CRITICAL_DELTA) {
            return EdgeLossSeverity.CRITICAL;
        }
        if (max >= ACTION_DELTA) {
            return EdgeLossSeverity.ACTIONABLE;
        }
        return EdgeLossSeverity.WARNING;
    }
}
