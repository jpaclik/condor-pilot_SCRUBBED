package com.jep.condors.gex.search;

import java.util.List;
import java.util.stream.Collectors;

import org.springframework.stereotype.Component;

import com.jep.condors.data.ScoredSpread;
import com.jep.tw.shared.data.tradier.Option;
import com.jep.tw.shared.data.tradier.OptionChainsResponse;
import com.jep.tw.shared.service.tradier.marketdata.OptionChainHelper;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Component
@Slf4j
@RequiredArgsConstructor
public class OptionChainFilter {

    private final OptionChainHelper optionChainHelper;

    public List<ScoredSpread> filterAndAttachLongLegs(
            String symbol,
            List<ScoredSpread> tableRows,
            OptionChainsResponse optionChains,
            double spot
    ) {

        // Reject short strikes too far from spot (±25%)
        tableRows = tableRows.stream()
                .filter(s -> {
                    if (s == null) return false;
                    double pct = Math.abs(s.getShortStrike() - spot) / spot;
                    return pct <= 0.25;
                })
                .collect(Collectors.toList());

        if (tableRows.isEmpty()) {
            log.debug("{} removed: no reasonable short-leg strikes within ±25%% of spot={}", symbol, spot);
            return tableRows;
        }

        // Attach long legs
        double width = decideSpreadWidth(spot);

        for (ScoredSpread spread : tableRows) {
            double longStrike =
                    spread.getShortStrike() + (spread.isCall() ? width : -width);

            Option longLeg = optionChainHelper.getOptionForNearestStrike(
                    spread.isCall(),
                    longStrike,
                    optionChains
            );

            if (longLeg != null) {
                spread.updateWithLongLeg(longLeg);
            } else {
                log.debug(
                        "{} {} spread dropped: no long leg found at width {}",
                        symbol,
                        spread.isCall() ? "CALL" : "PUT",
                        width
                );
            }
        }

        // Distance-from-spot sanity filter (±60%)
        tableRows = tableRows.stream()
                .filter(s -> {
                    if (s == null) return false;
                    boolean ok = isShortStrikeReasonable(spot, s.getShortStrike());
                    if (!ok) {
                        double pct = Math.abs(s.getShortStrike() - spot) / spot * 100.0;
                        log.debug(
                                "{} {} spread rejected: shortStrike={} is {}% away from spot {}",
                                symbol,
                                s.isCall() ? "CALL" : "PUT",
                                s.getShortStrike(),
                                String.format("%.1f", pct),
                                spot
                        );
                    }
                    return ok;
                })
                .collect(Collectors.toList());

        return tableRows;
    }

    private double decideSpreadWidth(double spot) {
        if (spot < 50.0) {
            return 2.5;
        } else if (spot < 150.0) {
            return 5.0;
        } else if (spot < 300.0) {
            return 10.0;
        } else if (spot < 500.0) {
            return 15.0;
        } else {
            return 20.0;
        }
    }

    private boolean isShortStrikeReasonable(double spot, double shortStrike) {
        if (spot <= 0.0) {
            return false;
        }
        double pctDist = Math.abs(shortStrike - spot) / spot;
        return pctDist <= 0.60;
    }
}
