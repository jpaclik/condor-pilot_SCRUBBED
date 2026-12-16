package com.jep.condors.gex.search;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.springframework.stereotype.Service;

import com.jep.condors.data.ScoredSpread;
import com.jep.condors.gex.data.GexBias;
import com.jep.condors.gex.open.SpreadTypeDecider.SpreadDecision;
import com.jep.condors.gex.open.UiSpreadCandidateRow;

import lombok.extern.slf4j.Slf4j;

@Service
@Slf4j
public class UiRowAssembler {

    public List<UiSpreadCandidateRow> buildUiRows(
            List<SingleSpreadRankedResult> singleSpreadResults,
            Map<String, Double> underlyingPrices,
            Set<String> techDataWarningSymbols
    ) {
        if (techDataWarningSymbols == null) techDataWarningSymbols = Collections.emptySet();

        List<UiSpreadCandidateRow> rows = new ArrayList<>();

        for (SingleSpreadRankedResult r : singleSpreadResults) {

            UiSpreadCandidateRow row = new UiSpreadCandidateRow();
            row.setSymbol(r.symbol());
            row.setCurrentPrice(underlyingPrices.get(r.symbol()));

            SpreadDecision decision = r.decision();
            boolean debit = r.debit();
            row.setPositionType(
                    decision == SpreadDecision.PUT_VERTICAL  ? (debit ? "Put debit"  : "Put spread")  :
                    decision == SpreadDecision.CALL_VERTICAL ? (debit ? "Call debit" : "Call spread") :
                    decision == SpreadDecision.IRON_CONDOR   ? "Iron Condor"  :
                    "Unknown"
            );

            Long snapshotId = r.entryCandidateSnapshotId();
            row.setEntryCandidateSnapshotId(snapshotId == null ? 0L : snapshotId.longValue());

            ScoredSpread s = r.spread();
            row.setDte(r.dte());

            double spot = underlyingPrices.getOrDefault(r.symbol(), 0.0);
            double shortStrike = s.getShortStrike();

            boolean isPut  = decision == SpreadDecision.PUT_VERTICAL;
            boolean isCall = decision == SpreadDecision.CALL_VERTICAL;
            boolean isIc   = decision == SpreadDecision.IRON_CONDOR;
            if (isPut || isIc) {
                // IC carries bestIcPut as r.spread() — populate put side; call side unavailable in result
                row.setPutStrikes(fmtStrikes(
                        s.getShortStrike(),
                        s.getLongLeg() != null ? s.getLongLeg().getStrike() : s.getShortStrike()
                ));
                row.setPutCredit(fmtMoney(debit ? Math.abs(s.getSpreadFee()) : s.getSpreadFee()));
                row.setPutGreeks(fmtGreeks(s.getShortDelta(), netTheta(s)));
            } else if (isCall) {
                row.setCallStrikes(fmtStrikes(
                        s.getShortStrike(),
                        s.getLongLeg() != null ? s.getLongLeg().getStrike() : s.getShortStrike()
                ));
                row.setCallCredit(fmtMoney(debit ? Math.abs(s.getSpreadFee()) : s.getSpreadFee()));
                row.setCallGreeks(fmtGreeks(s.getShortDelta(), netTheta(s)));
            }
            
            // Log if structure prune flips sides (IC excluded — it intentionally carries put-side labels)
            if (r.side() != null && !isIc) {
                boolean sideMatchesDecision =
                        (isPut  && "PUT_VERTICAL".equals(r.side())) ||
                        (isCall && "CALL_VERTICAL".equals(r.side()));

                if (!sideMatchesDecision) {
                    log.warn("Decision/side mismatch for {} → decision={} side={}",
                            r.symbol(),
                            decision,
                            r.side());
                }
            }
            
			// -----------------------------------------------------
			// Scoring layers
			// -----------------------------------------------------
			row.setEconomicScore(r.economicScore());
			row.setStructureScore(r.structureScore());
			row.setBlendedScore(r.blendedScore());

			// =====================================================
			// GEX STRUCTURAL CONTAINMENT MODEL
			// =====================================================

			double putConf  = r.gex().putWallConfidence();
			double callConf = r.gex().callWallConfidence();

			// IC rows use bestIcPut as r.spread() — treat as put-side for wall selection
			Double dominantWallStrike = null;
			if (isPut || isIc) {
			    dominantWallStrike = r.gex().dominantPutStrike();
			} else if (isCall) {
			    dominantWallStrike = r.gex().dominantCallStrike();
			}

			// Cross-type fallback: use opposite-cluster wall when no same-type wall exists
			boolean crossType = false;
			if (dominantWallStrike == null) {
			    Double fallback = (isPut || isIc) ? r.gex().fallbackPutWall() : r.gex().fallbackCallWall();
			    if (fallback != null) {
			        dominantWallStrike = fallback;
			        crossType = true;
			    }
			}

			Double wallStrike = dominantWallStrike;

			// Effective wall confidence: use fallback confidence when cross-type
			double effectiveWallConf = crossType
			        ? ((isPut || isIc) ? r.gex().fallbackPutConf() : r.gex().fallbackCallConf())
			        : ((isPut || isIc) ? putConf : callConf);

			if (wallStrike == null) {
			    log.debug("No dominant wall for {} (decision={}) → containment unknown",
			            r.symbol(), decision);
			}

			// Use containment pre-computed by stage 5 so the UI displays exactly the
			// same geometry that was used to filter and rank the spread.
			double containmentScore = r.spread().getContainmentScore() != null
			        ? r.spread().getContainmentScore()
			        : 0.0;

			// -----------------------------------------------
			// Side-specific wall confidence
			// Prefer the value stored by stage 5 (captures synthetic wall conf
			// for no-wall symbols); fall back to GEX context when absent.
			// -----------------------------------------------
			Double storedSideWallConf = r.spread().getSideWallConfidence();
			double sideWallConfidence = (storedSideWallConf != null && Double.isFinite(storedSideWallConf))
			        ? storedSideWallConf
			        : effectiveWallConf;

			// -----------------------------------------------
			// Alignment (short leg vs dominant wall strength)
			// -----------------------------------------------
			double shortLegGexScore = r.shortLegAlignmentScore();

			// -----------------------------------------------
			// Final Structural Safety Blend
			//
			// 50% containment geometry
			// 30% wall strength
			// 20% short-leg alignment
			// -----------------------------------------------

			// When no displayable wall exists, exclude containment geometry from both
			// DIST and SFTY — containmentScore was computed against an internal wall
			// that didn't pass the display threshold, so showing it would contradict
			// the ANCH=– / WALL=0 columns.
			double displayContainment = wallStrike != null ? containmentScore : 0.0;

			// Put spreads in bearish GEX and call spreads in bullish GEX face
			// gamma-amplified moves against the spread. Apply a mild SFTY haircut
			// to surface the elevated risk, consistent with adverseGexBiasPenalty
			// in BuildSpreadCandidates.
			GexBias bias = r.gex().bias();
			double regimeFactor =
			        (isPut  && bias == GexBias.BEARISH) ? 0.85 :
			        (isCall && bias == GexBias.BULLISH) ? 0.85 : 1.0;

			double safety = regimeFactor * (
			        (0.50 * displayContainment) +
			        (0.30 * sideWallConfidence) +
			        (0.20 * shortLegGexScore)
			);

			row.setWallDistanceRatio(wallStrike != null ? clamp01(containmentScore) : null);
			row.setGexWall(clamp01(sideWallConfidence));
			row.setGexAlign(clamp01(shortLegGexScore));
			row.setGexRisk(clamp01(safety));
			row.setGexAnchored(wallStrike != null);
		row.setWallCrossType(wallStrike != null && crossType);
            row.setGexBias(bias != null ? bias.name() : null);
            row.setPutWallConf(putConf);
            row.setCallWallConf(callConf);
            row.setTechDataWarning(techDataWarningSymbols.contains(r.symbol()));

            rows.add(row);
        }

        logUiTable(rows);
        return rows;
    }

    private double clamp01(double v) {
        if (!Double.isFinite(v)) {
            return 0.0;
        }
        if (v < 0.0) {
            return 0.0;
        }
        if (v > 1.0) {
            return 1.0;
        }
        return v;
    }

    private void logUiTable(List<UiSpreadCandidateRow> rows) {
        log.debug(" ");
        log.debug("==================== UI SPREAD CANDIDATE TABLE ====================");
        for (UiSpreadCandidateRow row : rows) {
            log.debug(row.formattedToString());
        }
        log.debug("===================================================================");
    }

    private String fmtStrike(double strike) {
        return (strike == Math.rint(strike))
                ? String.valueOf((int) strike)
                : String.valueOf(strike);
    }

    private String fmtStrikes(double s, double l) {
        return fmtStrike(s) + "/" + fmtStrike(l);
    }

    private String fmtMoney(double amt) {
        return String.format("$%.2f", amt);
    }

    private float netTheta(ScoredSpread s) {
        float shortTheta = s.getShortLeg().getGreeks() != null ? s.getShortLeg().getGreeks().getTheta() : 0f;
        float longTheta  = s.getLongLeg()  != null && s.getLongLeg().getGreeks()  != null
                           ? s.getLongLeg().getGreeks().getTheta() : 0f;
        return shortTheta - longTheta;
    }

    // delta = short leg delta; theta = net spread theta (short - long)
    private String fmtGreeks(float delta, float theta) {
        String d = String.format("%.2f", delta).replace("0.", ".").replace("-0.", "-.");
        String t = String.format("%.2f", theta).replace("0.", ".").replace("-0.", "-.");
        return d + " / " + t;
    }
}