package com.jep.condors.shortterm;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import com.jep.condors.gex.data.GexBias;
import com.jep.condors.gex.profile.GexProfileResponse;
import com.jep.condors.gex.profile.GexProfileService;
import com.jep.tw.shared.data.tradier.expirations.ExpirationsWrapper;
import com.jep.tw.shared.service.tradier.marketdata.CachedOptionExpirations;

import lombok.extern.slf4j.Slf4j;

/**
 * Evaluates entry context for 1 DTE shadow trades at 3pm ET.
 *
 * For each configured symbol the scanner:
 *   1. Confirms tomorrow's date is a valid expiration
 *   2. Pulls a GEX profile to capture spot price, corridor, and bias
 *   3. Returns one {@link OneDteEntrySignal} per symbol
 *
 * No strikes are selected — the shadow record stores raw market context so
 * ML consumers can derive any OTM threshold retrospectively.
 */
@Service
@Slf4j
public class OneDteGexScanner {

    static final List<String> SYMBOLS = List.of("SPX", "QQQ");

    static final String LOGIC_VERSION = "1DTE-GEX-v5";

    @Autowired(required = false)
    private GexProfileService gexProfileService;

    @Autowired(required = false)
    private CachedOptionExpirations cachedOptionExpirations;

    @Autowired(required = false)
    private OneDteTechEnricher techEnricher;

    public List<OneDteEntrySignal> scanAll() {
        List<OneDteEntrySignal> results = new ArrayList<>();
        LocalDate tomorrow = LocalDate.now().plusDays(1);

        for (String symbol : SYMBOLS) {
            try {
                OneDteEntrySignal signal = scanSymbol(symbol, tomorrow);
                if (signal != null) {
                    results.add(signal);
                }
            } catch (Exception e) {
                log.error("1DTE scan failed for {}: {}", symbol, e.getMessage(), e);
            }
        }
        return results;
    }

    private OneDteEntrySignal scanSymbol(String symbol, LocalDate expDate) {
        if (!isValidExpiration(symbol, expDate)) {
            log.debug("1DTE: no expiration found for {} on {}", symbol, expDate);
            return null;
        }

        String expDateStr = expDate.toString();

        GexProfileResponse profile = gexProfileService != null
                ? gexProfileService.generateGexProfile(symbol, expDateStr)
                : null;

        if (profile == null) {
            log.debug("1DTE: GEX profile unavailable for {} {}", symbol, expDateStr);
            return null;
        }

        double spot        = profile.getCurrentPrice();
        double maxPutWall  = profile.getMaxPutStrike();
        double minCallWall = profile.getMinCallStrike();

        if (spot <= 0 || maxPutWall <= 0 || minCallWall <= 0) {
            log.debug("1DTE: invalid GEX corridor for {} — spot={} putWall={} callWall={}",
                    symbol, spot, maxPutWall, minCallWall);
            return null;
        }

        String gexBias = deriveGexBias(profile);

        OneDteTechContext techContext = techEnricher != null ? techEnricher.enrich(symbol, spot) : null;

        log.info("1DTE signal: {} {} spot={} putWall={} callWall={} bias={} rsi={} ivRank={} vix={}",
                symbol, expDate, spot, maxPutWall, minCallWall, gexBias,
                techContext != null ? String.format("%.1f", techContext.getRsi14()) : "n/a",
                techContext != null && techContext.getIvRank() != null ? String.format("%.0f", techContext.getIvRank()) : "n/a",
                techContext != null && techContext.getVixLevel() != null ? String.format("%.2f", techContext.getVixLevel()) : "n/a");

        return OneDteEntrySignal.builder()
                .symbol(symbol)
                .expiration(expDate)
                .strategy("IC")
                .underlyingPrice(spot)
                .gexMaxPutStrike(maxPutWall)
                .gexMinCallStrike(minCallWall)
                .gexBias(gexBias)
                .techContext(techContext)
                .build();
    }

    private boolean isValidExpiration(String symbol, LocalDate date) {
        if (cachedOptionExpirations == null) return true;
        try {
            ExpirationsWrapper wrapper = cachedOptionExpirations.getOptionExpirations(symbol, false);
            if (wrapper == null || wrapper.getExpirations() == null
                    || wrapper.getExpirations().getExpiration() == null) {
                return false;
            }
            String target = date.toString();
            List<String> flatDates = wrapper.getExpirations().getDate();
            List<String> objectDates = wrapper.getExpirations().getExpiration().stream()
                    .map(e -> e.getDate()).toList();
            List<String> allDates = !flatDates.isEmpty() ? flatDates : objectDates;
            return allDates.stream().anyMatch(target::equals);
        } catch (Exception e) {
            log.debug("1DTE: expiration lookup failed for {}: {}", symbol, e.getMessage());
            return false;
        }
    }

    private String deriveGexBias(GexProfileResponse profile) {
        if (profile.getRows() == null) return GexBias.NEUTRAL.name();
        double signed = profile.getRows().stream()
                .mapToDouble(r -> r.getGexSigned() != null ? r.getGexSigned() : 0.0)
                .sum();
        double magnitude = profile.getRows().stream()
                .mapToDouble(r -> r.getGexSigned() != null ? Math.abs(r.getGexSigned()) : 0.0)
                .sum();
        if (magnitude == 0) return GexBias.NEUTRAL.name();
        if (Math.abs(signed) / magnitude < 0.25) return GexBias.NEUTRAL.name();
        return (signed > 0 ? GexBias.BULLISH : GexBias.BEARISH).name();
    }
}
