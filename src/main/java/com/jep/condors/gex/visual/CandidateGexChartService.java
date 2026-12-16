package com.jep.condors.gex.visual;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import org.springframework.stereotype.Service;

import com.jep.condors.data.ScoredSpread;
import com.jep.condors.gex.profile.GexProfileResponse;
import com.jep.condors.gex.profile.GexProfileService;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Service
@Slf4j
@RequiredArgsConstructor
public class CandidateGexChartService {

    private final GexProfileService gexProfileService;
    private final GexChartRenderService renderService;
    private final CandidateGexChartCacheService cache;

    public void generateAndCache(long candidateId,
                                 String symbol,
                                 String expirationDate,
                                 double spot,
                                 ScoredSpread candidateSpread) {

        try {
            if (candidateSpread == null) {
                return;
            }

            GexProfileResponse profile = gexProfileService.generateGexProfile(symbol, expirationDate);
            if (profile == null || profile.getRows() == null || profile.getRows().isEmpty()) {
                return;
            }

            // Build chart data (sorted + trimmed happens elsewhere for positions;
            // for candidates we can keep full profile or optionally add the same trim logic later)
            List<Double> strikes = new ArrayList<>();
            List<Double> gamma = new ArrayList<>();

            profile.getRows().stream()
                    .filter(s -> s != null && s.getGexSigned() != null && s.getShortStrike() > 0f)
                    .sorted((a, b) -> Float.compare(a.getShortStrike(), b.getShortStrike()))
                    .forEach(s -> {
                        strikes.add((double) s.getShortStrike());
                        gamma.add(s.getGexSigned());
                    });

            if (strikes.isEmpty()) {
                return;
            }

            Double shortPut = null, longPut = null, shortCall = null, longCall = null;

            double shortStrike = candidateSpread.getShortStrike();
            double longStrike = candidateSpread.getLongLeg() != null
                    ? candidateSpread.getLongLeg().getStrike()
                    : Double.NaN;

            if (candidateSpread.isCall()) {
                shortCall = shortStrike;
                if (Double.isFinite(longStrike)) {
                    longCall = longStrike;
                }
            } else {
                shortPut = shortStrike;
                if (Double.isFinite(longStrike)) {
                    longPut = longStrike;
                }
            }

            GexChartSnapshot snapshot = GexChartSnapshot.builder()
                    .positionId(null) // candidate, not a position
                    .symbol(symbol)
                    .capturedAt(Instant.now())
                    .spot(spot)
                    .strikes(strikes)
                    .netGamma(gamma)
                    .shortPut(shortPut)
                    .longPut(longPut)
                    .shortCall(shortCall)
                    .longCall(longCall)
                    .logicVersion("CANDIDATE_GEX_V1")
                    .build();

            byte[] png = renderService.renderChart(snapshot);
            cache.put(candidateId, png);

        } catch (Exception e) {
            log.debug("CandidateGEXChart failed candidateId={} symbol={} exp={} err={}",
                    candidateId, symbol, expirationDate, e.getMessage());
        }
    }
}
