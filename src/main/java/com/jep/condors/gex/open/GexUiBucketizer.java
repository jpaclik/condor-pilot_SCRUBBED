package com.jep.condors.gex.open;

import com.jep.condors.gex.data.GexBias;

public final class GexUiBucketizer {

    private GexUiBucketizer() {
        // Prevent instantiation
    }

    // =====================================================
    // ENUMS
    // =====================================================

    public enum WallStrength {
        NONE,
        WEAK,
        MODERATE,
        STRONG,
        MAX
    }

    public enum StrikeAlignment {
        IDEAL,
        GOOD,
        OK,
        OFF
    }

    public enum DangerProximity {
        SAFE,
        BUFFER,
        CLOSE,
        HOT
    }

    // =====================================================
    // BUCKET LOGIC
    // =====================================================

    /**
     * Bias from total signed GEX.
     */
    public static GexBias bucketBias(double totalGex) {
    	return GexBias.fromSignedTotal(totalGex);    
    }

    /**
     * Wall strength from dominant wall confidence (0..1).
     */
    public static WallStrength bucketWallStrength(double conf) {

        if (conf < 0.15) {
            return WallStrength.NONE;
        }
        if (conf < 0.40) {
            return WallStrength.WEAK;
        }
        if (conf < 0.70) {
            return WallStrength.MODERATE;
        }
        if (conf < 0.90) {
            return WallStrength.STRONG;
        }
        return WallStrength.MAX;
    }

    /**
     * Short-leg alignment relative to dominant wall (0..1 score).
     */
    public static StrikeAlignment bucketAlignment(double shortLegScore) {

        double s = normalize01(shortLegScore);

        if (s >= 0.75) return StrikeAlignment.IDEAL;
        if (s >= 0.50) return StrikeAlignment.GOOD;
        if (s >= 0.25) return StrikeAlignment.OK;
        return StrikeAlignment.OFF;
    }

    public static DangerProximity bucketDanger(
            double shortStrike,
            double dominantWallStrike,
            Double negativeGammaPeakStrike,
            double expectedMove
    ) {

        if (expectedMove <= 0.0) {
            return DangerProximity.SAFE;
        }

        // ----------------------------------------------------
        // 1) Basin proximity check (highest priority)
        // ----------------------------------------------------
        if (negativeGammaPeakStrike != null) {

            double basinDistance =
                    Math.abs(shortStrike - negativeGammaPeakStrike);

            double basinRatio = basinDistance / expectedMove;

            if (basinRatio < 0.5) {
                return DangerProximity.HOT;
            }
            if (basinRatio < 1.0) {
                return DangerProximity.CLOSE;
            }
        }

        // ----------------------------------------------------
        // 2) Wall proximity check (secondary)
        // ----------------------------------------------------
        double wallDistance =
                Math.abs(shortStrike - dominantWallStrike);

        double wallRatio = wallDistance / expectedMove;

        if (wallRatio >= 2.0) return DangerProximity.SAFE;
        if (wallRatio >= 1.0) return DangerProximity.BUFFER;
        if (wallRatio >= 0.5) return DangerProximity.CLOSE;

        return DangerProximity.HOT;
    }

    // =====================================================
    // OPTIONAL: One-call builder helper
    // =====================================================

    public static GexUiState build(
            double totalGex,
            double putWallConfidence,
            double callWallConfidence,
            double shortLegScore,
            double shortStrike,
            double dominantWallStrike,
            Double negativeGammaPeakStrike,
            double expectedMove
    ) {

        double dominantConf = Math.max(putWallConfidence, callWallConfidence);

        return new GexUiState(
                bucketBias(totalGex),
                bucketWallStrength(dominantConf),
                bucketAlignment(shortLegScore),
                bucketDanger(
                        shortStrike,
                        dominantWallStrike,
                        negativeGammaPeakStrike,
                        expectedMove
                )
        );
    }

    // =====================================================
    // Immutable state container
    // =====================================================

    public record GexUiState(
            GexBias bias,
            WallStrength wallStrength,
            StrikeAlignment alignment,
            DangerProximity danger
    ) {}
    
    private static double normalize01(double v) {
        if (!Double.isFinite(v)) {
            return 0.0;
        }
        return Math.max(0.0, Math.min(1.0, v));
    }

}

