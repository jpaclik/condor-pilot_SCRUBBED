package com.jep.condors.gex.search.stage.buildspreads;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.springframework.stereotype.Component;

import com.jep.condors.data.ScoredSpread;
import com.jep.condors.gex.open.GexSuggestionService;
import com.jep.condors.gex.open.PlacementMode;
import com.jep.condors.gex.open.PlacementModeDecision;
import com.jep.condors.gex.open.PlacementModeService;
import com.jep.condors.gex.open.SpreadTypeDecider.SpreadDecision;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Component
@RequiredArgsConstructor
@Slf4j
public class PlacementRanker {

    private final GexSuggestionService gexSuggestionService;

    public List<ScoredSpread> rankCandidates(
            List<ScoredSpread> rawCandidates,
            double spot,
            long dte,
            double ivRank,
            SpreadDecision side,
            double sideWallConfidence,
            Double wallStrike
    ) {

//        PlacementModeDecision meanRev1 =
//                new PlacementModeDecision(
//                        PlacementMode.MEAN_REVERSION,
//                        0.0,
//                        java.util.Collections.singletonList("DUAL_EVAL"),
//                        PlacementModeService.POLICY_VERSION
//                );
//
//        PlacementModeDecision buffered1 =
//                new PlacementModeDecision(
//                        PlacementMode.BUFFERED,
//                        0.0,
//                        java.util.Collections.singletonList("DUAL_EVAL"),
//                        PlacementModeService.POLICY_VERSION
//                );

        List<ScoredSpread> combined = new ArrayList<>();

        boolean noWall = (wallStrike == null);

        if (noWall) {

            PlacementModeDecision unanchored =
                    new PlacementModeDecision(
                            PlacementMode.UNANCHORED,
                            0.0,
                            java.util.Collections.singletonList("NO_WALL"),
                            PlacementModeService.POLICY_VERSION
                    );

            combined.addAll(
                    gexSuggestionService.rankVerticalCandidatesWithPlacementMode(
                            rawCandidates,
                            spot,
                            dte,
                            ivRank,
                            side,
                            0.0,          // no wall confidence
                            null,         // no wall strike
                            unanchored
                    )
            );

        } else {

            PlacementModeDecision meanRev =
                    new PlacementModeDecision(
                            PlacementMode.MEAN_REVERSION,
                            0.0,
                            java.util.Collections.singletonList("DUAL_EVAL"),
                            PlacementModeService.POLICY_VERSION
                    );

            PlacementModeDecision buffered =
                    new PlacementModeDecision(
                            PlacementMode.BUFFERED,
                            0.0,
                            java.util.Collections.singletonList("DUAL_EVAL"),
                            PlacementModeService.POLICY_VERSION
                    );

            combined.addAll(
                    gexSuggestionService.rankVerticalCandidatesWithPlacementMode(
                            rawCandidates,
                            spot,
                            dte,
                            ivRank,
                            side,
                            sideWallConfidence,
                            wallStrike,
                            meanRev
                    )
            );

            combined.addAll(
                    gexSuggestionService.rankVerticalCandidatesWithPlacementMode(
                            rawCandidates,
                            spot,
                            dte,
                            ivRank,
                            side,
                            sideWallConfidence,
                            wallStrike,
                            buffered
                    )
            );
        }
        
        // ------------------------------------------------------------
        // HARD FILTER: reject spreads sitting on the wall
        // ------------------------------------------------------------
        List<ScoredSpread> filtered = new ArrayList<>();

        for (ScoredSpread s : combined) {

            if (s == null || s.getShortLeg() == null || s.getLongLeg() == null) {
                continue;
            }

            if (s.getWallStrike() != null && s.getExpectedMove() != null) {

                double distEm = s.getContainmentDistEm();

                if (s.getPlacementMode() != PlacementMode.UNANCHORED) {
	                if (distEm < 0.25) {
	                    log.debug(
	                            "FILTER_REJECT_NEAR_WALL symbol={} short={} wall={} distEm={}",
	                            s.getSymbol(),
	                            s.getShortLeg().getStrike(),
	                            s.getWallStrike(),
	                            distEm
	                    );
	                    continue;
	                }
                }
            }

            filtered.add(s);
        }

        // ------------------------------------------------------------
        // Deduplicate spreads by structural key
        // ------------------------------------------------------------
        Map<String, ScoredSpread> bestPerStructure = new HashMap<>();

        for (ScoredSpread s : filtered) {

            double shortStrike = s.getShortLeg().getStrike();

            double width = Math.abs(
                    s.getShortLeg().getStrike()
                            - s.getLongLeg().getStrike()
            );

            String key = shortStrike + "_" + width;

            double score = s.getPolicyScore() == null ? 0.0 : s.getPolicyScore();

            ScoredSpread existing = bestPerStructure.get(key);

            if (existing == null) {
                bestPerStructure.put(key, s);
                continue;
            }

            double existingScore =
                    existing.getPolicyScore() == null ? 0.0 : existing.getPolicyScore();

            if (score > existingScore) {
                bestPerStructure.put(key, s);
            }
        }

        List<ScoredSpread> ranked = new ArrayList<>(bestPerStructure.values());

        ranked.sort(Comparator
                .comparing((ScoredSpread s) ->
                        s.getPolicyScore() == null ? 0.0 : s.getPolicyScore()
                )
                .reversed());

        for (ScoredSpread s : ranked) {
            log.debug(
                    "PLACEMENT_RANKED symbol={} shortStrike={} longStrike={} width={} mode={} policyScore={} econ={} expectedMove={} wallStrike={} distEm={} containment={} delta={}",
                    s.getSymbol(),
                    s.getShortLeg().getStrike(),
                    s.getLongLeg().getStrike(),
                    Math.abs(s.getShortLeg().getStrike() - s.getLongLeg().getStrike()),
                    s.getPlacementMode(),
                    s.getPolicyScore(),
                    s.getScoreComposite(),
                    s.getExpectedMove(),
                    s.getWallStrike(),
                    s.getContainmentDistEm(),
                    s.getContainmentScore(),
                    s.getShortDelta()
            );
        }

        return ranked;
    }
}