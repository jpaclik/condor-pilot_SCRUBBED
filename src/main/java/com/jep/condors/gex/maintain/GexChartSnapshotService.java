package com.jep.condors.gex.maintain;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import org.springframework.stereotype.Service;

import com.jep.condors.data.ScoredSpread;
import com.jep.condors.gex.defence.IronCondorMonitorResponse;
import com.jep.condors.gex.profile.GexProfileResponse;
import com.jep.condors.gex.visual.GexChartCaptureService;
import com.jep.condors.gex.visual.GexChartSnapshot;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Service
@RequiredArgsConstructor
@Slf4j
public class GexChartSnapshotService {

    private final GexChartCaptureService captureService;

    public void capture(IronCondorMonitorResponse resp,
                        GexProfileResponse currentGexProfile) {

        try {

            if (currentGexProfile == null ||
                currentGexProfile.getRows() == null ||
                currentGexProfile.getRows().isEmpty()) {
                return;
            }

            // ----------------------------------------------------
            // STEP 1: Sort strikes ascending
            // ----------------------------------------------------
            List<ScoredSpread> sorted =
                    currentGexProfile.getRows().stream()
                            .filter(s -> s != null
                                    && s.getGexSigned() != null
                                    && s.getShortStrike() > 0f)
                            .sorted((a, b) ->
                                    Float.compare(a.getShortStrike(), b.getShortStrike()))
                            .toList();

            if (sorted.isEmpty()) {
                return;
            }

            // ----------------------------------------------------
            // STEP 2: Trim strike window around spot
            // ----------------------------------------------------
            double spot = currentGexProfile.getCurrentPrice();
            double lower = spot * 0.80;
            double upper = spot * 1.20;

            List<Double> strikes = new ArrayList<>();
            List<Double> gamma = new ArrayList<>();

            for (ScoredSpread spread : sorted) {

                double strike = spread.getShortStrike();

                if (strike < lower || strike > upper) {
                    continue;
                }

                strikes.add(strike);
                gamma.add(spread.getGexSigned());
            }

            // If too few strikes, widen window
            if (strikes.size() < 10) {

                lower = spot * 0.70;
                upper = spot * 1.30;

                strikes.clear();
                gamma.clear();

                for (ScoredSpread spread : sorted) {

                    double strike = spread.getShortStrike();

                    if (strike >= lower && strike <= upper) {
                        strikes.add(strike);
                        gamma.add(spread.getGexSigned());
                    }
                }
            }

            if (strikes.isEmpty()) {
                return;
            }

            // ----------------------------------------------------
            // Spread strike overlays
            // ----------------------------------------------------
            Double shortPut = resp.isHasPutSpread()
                    ? (double) resp.getShortPutOption().getStrike()
                    : null;

            Double longPut = resp.isHasPutSpread()
                    ? (double) resp.getLongPutOption().getStrike()
                    : null;

            Double shortCall = resp.isHasCallSpread()
                    ? (double) resp.getShortCallOption().getStrike()
                    : null;

            Double longCall = resp.isHasCallSpread()
                    ? (double) resp.getLongCallOption().getStrike()
                    : null;

            // ----------------------------------------------------
            // Build snapshot
            // ----------------------------------------------------
            GexChartSnapshot snapshot = GexChartSnapshot.builder()
                    .positionId((long) resp.getPositionId())
                    .symbol(currentGexProfile.getSymbol())
                    .capturedAt(Instant.now())
                    .spot(spot)
                    .strikes(strikes)
                    .netGamma(gamma)
                    .shortPut(shortPut)
                    .longPut(longPut)
                    .shortCall(shortCall)
                    .longCall(longCall)
                    .logicVersion("GEX_PROFILE_V1")
                    .build();

            captureService.capture(snapshot);

            log.debug("GEX chart snapshot captured for {} {}",
                    currentGexProfile.getSymbol(),
                    currentGexProfile.getExpDate());

        } catch (Exception e) {
            log.warn("GEX chart capture failed for {} {}: {}",
                    currentGexProfile != null ? currentGexProfile.getSymbol() : "UNKNOWN",
                    currentGexProfile != null ? currentGexProfile.getExpDate() : "UNKNOWN",
                    e.getMessage());
        }
    }
}
