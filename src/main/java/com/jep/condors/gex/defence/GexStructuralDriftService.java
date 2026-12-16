package com.jep.condors.gex.defence;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;

import org.springframework.stereotype.Service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jep.condors.gex.visual.GexChartSnapshotEntity;
import com.jep.condors.gex.visual.GexChartSnapshotRepository;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Service
@RequiredArgsConstructor
@Slf4j
public class GexStructuralDriftService {

    private static final int WINDOW_SIZE = 10;   // ~2.5 hours at 15m cadence

    private final GexChartSnapshotRepository repository;
    private final ObjectMapper objectMapper;

    public GexStructuralDriftAnalyzer.StructuralDrift analyzePosition(Long positionId) {

        Objects.requireNonNull(positionId, "positionId");

        List<GexChartSnapshotEntity> all =
                repository.findByPositionIdOrderByCapturedAtAsc(positionId);

        if (all.size() < 6) {
            return null;
        }

        // Keep only last WINDOW_SIZE snapshots
        int from = Math.max(0, all.size() - WINDOW_SIZE);
        List<GexChartSnapshotEntity> window = all.subList(from, all.size());

        List<GexStructuralDriftAnalyzer.Snapshot> snapshots = new ArrayList<>();

        for (GexChartSnapshotEntity e : window) {

            try {
                snapshots.add(toSnapshot(e));
            } catch (Exception ex) {
                log.warn("Failed parsing GEX payload for snapshot id={} position={}",
                        e.getId(), positionId, ex);
            }
        }

        if (snapshots.size() < 6) {
            return null;
        }

        snapshots.sort(Comparator.comparing(GexStructuralDriftAnalyzer.Snapshot::capturedAt));

        return GexStructuralDriftAnalyzer.analyze(snapshots);
    }

    private GexStructuralDriftAnalyzer.Snapshot toSnapshot(GexChartSnapshotEntity e) throws Exception {

        JsonNode root = objectMapper.readTree(e.getRawPayloadJson());

        List<Double> strikes = new ArrayList<>();
        List<Double> gamma = new ArrayList<>();

        for (JsonNode n : root.get("strikes")) {
            strikes.add(n.asDouble());
        }

        for (JsonNode n : root.get("netGamma")) {
            gamma.add(n.asDouble());
        }

        Instant captured = e.getCapturedAt();
        double spot = root.has("spot") ? root.get("spot").asDouble() : e.getSpot();

        return new GexStructuralDriftAnalyzer.Snapshot(
                captured,
                spot,
                strikes,
                gamma
        );
    }
}