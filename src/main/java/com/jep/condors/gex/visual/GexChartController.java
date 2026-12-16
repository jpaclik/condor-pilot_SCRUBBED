package com.jep.condors.gex.visual;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

import com.fasterxml.jackson.databind.ObjectMapper;

import lombok.RequiredArgsConstructor;

@RestController
@RequiredArgsConstructor
public class GexChartController {

    private final GexChartSnapshotRepository repository;
    private final CandidateGexChartCacheService cache;
    private final GexChartRenderService renderService;
    private final ObjectMapper objectMapper;

    @GetMapping("/get-gex-chart/{positionId}")
    public ResponseEntity<byte[]> getGexChart(@PathVariable Long positionId) {

        return repository
                .findTopByPositionIdOrderByCapturedAtDesc(positionId)
                .map(entity -> {
                    try {
                        GexChartSnapshot snapshot = objectMapper.readValue(
                                entity.getRawPayloadJson(), GexChartSnapshot.class);
                        byte[] png = renderService.renderChart(snapshot);
                        return ResponseEntity.ok()
                                .header("Content-Type", "image/png")
                                .body(png);
                    } catch (Exception e) {
                        throw new RuntimeException("Failed to render GEX chart for position " + positionId, e);
                    }
                })
                .orElse(ResponseEntity.notFound().build());
    }
    
    @GetMapping("/gex-candidate-chart/{candidateId}")
    public ResponseEntity<byte[]> getCandidateChart(@PathVariable long candidateId) {

        return cache.get(candidateId)
                .map(png -> ResponseEntity.ok()
                        .header("Content-Type", "image/png")
                        .body(png))
                .orElse(ResponseEntity.notFound().build());
    }
}

