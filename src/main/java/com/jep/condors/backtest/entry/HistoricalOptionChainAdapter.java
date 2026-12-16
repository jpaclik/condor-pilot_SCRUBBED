package com.jep.condors.backtest.entry;

import java.util.List;

import org.springframework.stereotype.Component;

import com.jep.condors.backtest.chain.OptionChainSnapshotEntity;
import com.jep.tw.shared.data.tradier.Greeks;
import com.jep.tw.shared.data.tradier.Option;
import com.jep.tw.shared.data.tradier.OptionChainsResponse;
import com.jep.tw.shared.data.tradier.Options;

/**
 * Converts a list of historical OptionChainSnapshotEntity records (ThetaData EOD)
 * into the Tradier OptionChainsResponse format expected by the live search pipeline.
 * Enables GexAnalysisService, OptionChainFilter, etc. to run against backtest data
 * without any modifications to those components.
 */
@Component
public class HistoricalOptionChainAdapter {

    public OptionChainsResponse toOptionChainsResponse(List<OptionChainSnapshotEntity> entities, String rootSymbol) {
        List<Option> options = entities.stream()
                .map(e -> toOption(e, rootSymbol))
                .toList();

        Options opts = new Options();
        opts.setOption(options);

        OptionChainsResponse response = new OptionChainsResponse();
        response.setOptions(opts);
        return response;
    }

    /** Extracts spot price from snapshot entities (average of all underlyingPrice values). */
    public double getSpot(List<OptionChainSnapshotEntity> entities) {
        return entities.stream()
                .filter(e -> e.getUnderlyingPrice() != null && e.getUnderlyingPrice() > 0)
                .mapToDouble(OptionChainSnapshotEntity::getUnderlyingPrice)
                .average()
                .orElse(0.0);
    }

    /** ATM IV proxy: average impliedVol of options within 2% of spot. */
    public double getAtmIv(List<OptionChainSnapshotEntity> entities, double spot) {
        if (spot <= 0) return 0.0;
        double avg = entities.stream()
                .filter(e -> e.getImpliedVol() != null && e.getImpliedVol() > 0)
                .filter(e -> e.getStrike() != null && Math.abs(e.getStrike() - spot) / spot <= 0.02)
                .mapToDouble(OptionChainSnapshotEntity::getImpliedVol)
                .average()
                .orElse(-1.0);
        return avg > 0 ? avg : 0.25;
    }

    private Option toOption(OptionChainSnapshotEntity e, String rootSymbol) {
        Option opt = new Option();
        opt.strike      = e.getStrike()      != null ? e.getStrike().floatValue()      : 0f;
        // OCC symbol: e.g. "AAPL260515P00252500" — required by GexSuggestionService/PlacementRanker
        if (rootSymbol != null && e.getExpiration() != null && e.getStrike() != null) {
            String expYYMMDD = e.getExpiration().replace("-", "").substring(2); // "2026-05-15" → "260515"
            char right = "C".equals(e.getOptionType()) ? 'C' : 'P';
            long strikePadded = Math.round(e.getStrike() * 1000);
            opt.setSymbol(String.format("%s%s%c%08d", rootSymbol, expYYMMDD, right, strikePadded));
        }
        opt.bid         = e.getBid()         != null ? e.getBid().floatValue()         : 0f;
        opt.ask         = e.getAsk()         != null ? e.getAsk().floatValue()         : 0f;
        // ThetaData EOD greeks endpoint does not return open_interest.
        // Fall back to volume as a proxy so GEX clustering and OI gates produce real signal.
        // Volume on a single EOD day is smaller than cumulative OI but preserves relative
        // strike activity, which is sufficient for wall detection and spread selection.
        int oi = e.getOpenInterest() != null && e.getOpenInterest() > 0
                ? e.getOpenInterest()
                : (e.getVolume() != null ? e.getVolume() : 0);
        opt.openInterest = oi;
        opt.volume       = e.getVolume() != null ? e.getVolume() : 0;
        // ThetaData stores "C"/"P"; Tradier uses "call"/"put"
        opt.optionType  = "C".equals(e.getOptionType()) ? "call" : "put";

        Greeks g = new Greeks();
        g.setDelta(e.getDelta()      != null ? e.getDelta().floatValue()      : 0f);
        g.setGamma(e.getGamma()      != null ? e.getGamma().floatValue()      : 0f);
        g.setTheta(e.getTheta()      != null ? e.getTheta().floatValue()      : 0f);
        // ThetaData vega is per-unit-IV (×100 vs Tradier per-1%-IV). Divide by 100 to normalize.
        g.setVega(e.getVega()        != null ? e.getVega().floatValue() / 100f : 0f);
        g.setMidIv(e.getImpliedVol() != null ? e.getImpliedVol().floatValue() : 0f);
        opt.greeks = g;

        return opt;
    }
}
