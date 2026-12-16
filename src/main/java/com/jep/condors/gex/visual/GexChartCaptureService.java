package com.jep.condors.gex.visual;

import org.springframework.stereotype.Service;

import com.fasterxml.jackson.databind.ObjectMapper;

import lombok.RequiredArgsConstructor;

@Service
@RequiredArgsConstructor
public class GexChartCaptureService {

    private final GexChartSnapshotRepository repository;
    private final ObjectMapper objectMapper;

    public void capture(GexChartSnapshot snapshot) {

        try {
            GexChartSnapshotEntity entity = new GexChartSnapshotEntity();
            entity.setPositionId(snapshot.getPositionId());
            entity.setSymbol(snapshot.getSymbol());
            entity.setCapturedAt(snapshot.getCapturedAt());
            entity.setSpot(snapshot.getSpot());
            entity.setLogicVersion(snapshot.getLogicVersion());

            entity.setRawPayloadJson(
                    objectMapper.writeValueAsString(snapshot)
            );

            repository.save(entity);

        } catch (Exception e) {
            throw new RuntimeException("Failed to capture GEX chart snapshot", e);
        }
    }
}
