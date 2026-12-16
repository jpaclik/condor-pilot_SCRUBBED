package com.jep.condors.gex.wall;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;

import com.jep.condors.gex.data.GexProfileSnapshotEntity;
import com.jep.condors.gex.data.GexProfileSnapshotRepository;

import lombok.RequiredArgsConstructor;

/**
 * Shared GEX-wall analysis helpers used by both the GEX Wall Dashboard
 * (summary cards) and the candidate search pipeline (Stage 4 alignment gate).
 *
 * Extracted from {@link GexWallDashboardService} so the stability computation
 * can be reused without duplicating DB calls.
 */
@Service
@RequiredArgsConstructor
public class GexWallAnalysisService {

    static final int STABILITY_WINDOW_HOURS = 48;
    static final int MIN_STABILITY_SNAPSHOTS = 3;

    private final GexProfileSnapshotRepository repo;

    /**
     * Stability score for a single symbol/expDate: fraction of last 48h snapshots
     * where the put wall and call wall both matched their respective modal values,
     * averaged across both sides.  Returns 0.0 if fewer than MIN_STABILITY_SNAPSHOTS exist.
     */
    public double getStabilityScore(String symbol, String expDate) {
        return computeStability(loadWindow(symbol, expDate));
    }

    /**
     * Batch version — one per-symbol DB query per symbol, indexed by symbol.
     * Returns 0.0 for any symbol with no snapshot history.
     */
    public Map<String, Double> getStabilityScores(List<String> symbols, String expDate) {
        Map<String, Double> result = new HashMap<>();
        for (String s : symbols) {
            result.put(s, getStabilityScore(s, expDate));
        }
        return result;
    }

    List<GexProfileSnapshotEntity> loadWindow(String symbol, String expDate) {
        Instant since = Instant.now().minus(STABILITY_WINDOW_HOURS, ChronoUnit.HOURS);
        List<GexProfileSnapshotEntity> window =
                repo.findBySymbolAndExpDateAndCapturedAtAfterOrderByCapturedAtAsc(symbol, expDate, since);
        if (window.size() >= MIN_STABILITY_SNAPSHOTS) return window;
        // Weekend/holiday gap: fall back to the most recent MIN_STABILITY_SNAPSHOTS regardless of age
        List<GexProfileSnapshotEntity> fallback = new ArrayList<>(
                repo.findBySymbolAndExpDateOrderByCapturedAtDesc(
                        symbol, expDate, PageRequest.of(0, MIN_STABILITY_SNAPSHOTS)));
        Collections.reverse(fallback);
        return fallback;
    }

    /**
     * Package-visible static utility — may also be called by callers that have
     * already loaded the snapshot list (avoids a second DB round-trip).
     */
    static double computeStability(List<GexProfileSnapshotEntity> snaps) {
        if (snaps.size() < MIN_STABILITY_SNAPSHOTS) return 0.0;

        Map<Double, Integer> putFreq  = new HashMap<>();
        Map<Double, Integer> callFreq = new HashMap<>();

        for (GexProfileSnapshotEntity s : snaps) {
            if (s.getMaxPutStrike()  != null) putFreq.merge(s.getMaxPutStrike(),  1, Integer::sum);
            if (s.getMinCallStrike() != null) callFreq.merge(s.getMinCallStrike(), 1, Integer::sum);
        }

        int putModal  = putFreq.isEmpty()  ? 0 : putFreq.values().stream().mapToInt(i -> i).max().orElse(0);
        int callModal = callFreq.isEmpty() ? 0 : callFreq.values().stream().mapToInt(i -> i).max().orElse(0);
        int total     = snaps.size();

        double putStab  = total > 0 ? (double) putModal  / total : 0.0;
        double callStab = total > 0 ? (double) callModal / total : 0.0;
        return (putStab + callStab) / 2.0;
    }
}
