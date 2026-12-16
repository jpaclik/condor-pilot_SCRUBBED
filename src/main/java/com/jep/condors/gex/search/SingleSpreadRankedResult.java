package com.jep.condors.gex.search;

import com.jep.condors.data.ScoredSpread;
import com.jep.condors.gex.data.GexContext;
import com.jep.condors.gex.open.SpreadTypeDecider.SpreadDecision;

public record SingleSpreadRankedResult(

        // Identity
        String symbol,
        String side,                 // SpreadDecision.name() e.g. "PUT_VERTICAL", "CALL_VERTICAL", "IRON_CONDOR"
        ScoredSpread spread,
        String rationale,

        // Scoring layers (0..1)
        double economicScore,
        double structureScore,
        double blendedScore,

        // Snapshot / persistence
        long entryCandidateSnapshotId,
        SpreadDecision decision,
        int dte,
        double ivRank,

        // Context
        GexContext gex,
        double shortLegAlignmentScore,

        // Position mode marker: true = directional DEBIT vertical (Phase 1b/integration)
        boolean debit
) {
    /** Back-compat: existing CREDIT call sites omit the debit flag (defaults false). */
    public SingleSpreadRankedResult(
            String symbol, String side, ScoredSpread spread, String rationale,
            double economicScore, double structureScore, double blendedScore,
            long entryCandidateSnapshotId, SpreadDecision decision, int dte, double ivRank,
            GexContext gex, double shortLegAlignmentScore) {
        this(symbol, side, spread, rationale, economicScore, structureScore, blendedScore,
                entryCandidateSnapshotId, decision, dte, ivRank, gex, shortLegAlignmentScore, false);
    }

    // Back-compat: your existing sorter calls normalizedComposite()
    public double normalizedComposite() {
        return blendedScore;
    }

    public SingleSpreadRankedResult withAdjustedScore(double newScore) {
        return new SingleSpreadRankedResult(
                this.symbol(),
                this.side(),
                this.spread(),
                this.rationale(), // ✅ FIXED
                this.economicScore(),
                this.structureScore(),
                newScore,
                this.entryCandidateSnapshotId(),
                this.decision(),
                this.dte(),
                this.ivRank(),
                this.gex(),
                this.shortLegAlignmentScore(), // ✅ also fix this
                this.debit()
        );
    }
}