package com.jep.condors.gex.open;

import java.util.ArrayList;
import java.util.List;

import org.springframework.stereotype.Service;

import com.jep.condors.gex.data.GexContext;
import com.jep.condors.gex.open.SpreadTypeDecider.SpreadDecision;

@Service
public class PlacementModeService {

    public static final String POLICY_VERSION = "PLACEMENT_v1";

    public PlacementModeDecision decide(
            SpreadDecision side,
            GexContext gex,
            double sideWallConfidence
    ) {
        List<String> reasons = new ArrayList<>();

        double abs = Math.abs(gex.signedTotalGex());

        // 0..1 (tune these scales later; ML will)
        double gexMagScore = clamp01(abs / 10_000_000.0);
        double wallScore = clamp01(sideWallConfidence);
        double clusterScore = clamp01(gex.clusterCount() > 0 ? 1.0 : 0.0);

        double strength = 0.50 * gexMagScore
                        + 0.40 * wallScore
                        + 0.10 * clusterScore;

        boolean strongPositive = (gex.signedTotalGex() > 0.0) && (strength >= 0.65);

        if (strongPositive) {
            reasons.add("STRONG_POS_GEX");
            return new PlacementModeDecision(PlacementMode.MEAN_REVERSION, strength, reasons, POLICY_VERSION);
        }

        if (gex.signedTotalGex() <= 0.0) {
            reasons.add("NON_POS_GEX");
        }
        if (strength < 0.65) {
            reasons.add("WEAK_STRENGTH");
        }

        return new PlacementModeDecision(PlacementMode.BUFFERED, strength, reasons, POLICY_VERSION);
    }

    private static double clamp01(double v) {
        if (!Double.isFinite(v)) return 0.0;
        return Math.max(0.0, Math.min(1.0, v));
    }
}