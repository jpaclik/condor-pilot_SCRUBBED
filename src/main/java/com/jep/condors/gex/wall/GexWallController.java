package com.jep.condors.gex.wall;

import java.util.List;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import lombok.RequiredArgsConstructor;

@RestController
@RequestMapping("/api/gex-wall")
@RequiredArgsConstructor
public class GexWallController {

    private final GexWallDashboardService service;
    private final WatchlistGexCaptureService captureService;

    @GetMapping("/summary")
    public GexWallDashboardService.SummaryResponse getSummary() {
        return service.getSummary();
    }

    @GetMapping("/history/{symbol}")
    public List<GexWallDashboardService.WallHistoryPoint> getHistory(
            @PathVariable String symbol,
            @RequestParam(defaultValue = "5") int days) {
        return service.getHistory(symbol.toUpperCase(), Math.min(days, 14));
    }

    @GetMapping("/profile/{symbol}")
    public List<GexWallDashboardService.GexBarPoint> getProfile(
            @PathVariable String symbol) {
        return service.getProfile(symbol.toUpperCase());
    }

    @PostMapping("/capture-now")
    public String captureNow() {
        return captureService.capture();
    }
}
