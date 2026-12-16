package com.jep.condors.shortterm;

import java.util.Comparator;
import java.util.List;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import com.jep.tw.shared.data.tradier.Option;
import com.jep.tw.shared.data.tradier.OptionChainsResponse;
import com.jep.tw.shared.data.tradier.Options;
import com.jep.tw.shared.service.tradier.marketdata.CachedOptionChainService;

import lombok.extern.slf4j.Slf4j;

/**
 * Selects 5-delta IC legs for 1DTE SPX paper trades by scanning the live Tradier option chain.
 *
 * The chain has already been fetched by GexProfileService minutes earlier, so
 * CachedOptionChainService returns a cached result — no extra API call.
 */
@Service
@Slf4j
public class OneDteStrikeSelector {

    private static final double SPREAD_WIDTH = 25.0;
    private static final double MIN_CREDIT   = 0.10;

    @Autowired(required = false)
    private CachedOptionChainService cachedOptionChainService;

    public OneDteIcQuote selectIc(String symbol, String expDate, double spot, double targetDelta) {
        if (cachedOptionChainService == null) return null;

        List<Option> chain = fetchChain(symbol, expDate);
        if (chain.isEmpty()) {
            log.debug("1DTE strikes: empty chain for {} {}", symbol, expDate);
            return null;
        }

        Option shortPut  = bestOtmLeg(chain, false, spot, targetDelta);
        Option shortCall = bestOtmLeg(chain, true,  spot, targetDelta);

        if (shortPut == null || shortCall == null) {
            log.debug("1DTE strikes: no suitable legs found for {} {}", symbol, expDate);
            return null;
        }

        double sps = shortPut.getStrike();
        double scs = shortCall.getStrike();

        double putCredit   = midpoint(shortPut);
        double callCredit  = midpoint(shortCall);
        double totalCredit = putCredit + callCredit;

        if (totalCredit < MIN_CREDIT) {
            log.debug("1DTE strikes: credit too thin ({}) for {} {}", totalCredit, symbol, expDate);
            return null;
        }

        log.info("1DTE strikes: {} {} put={}/{} call={}/{} credit={} deltaPut={} deltaCall={}",
                symbol, expDate,
                sps, sps - SPREAD_WIDTH,
                scs, scs + SPREAD_WIDTH,
                String.format("%.2f", totalCredit),
                String.format("%.3f", Math.abs(shortPut.getGreeks().getDelta())),
                String.format("%.3f", shortCall.getGreeks().getDelta()));

        return OneDteIcQuote.builder()
                .shortPutStrike(sps)
                .longPutStrike(sps - SPREAD_WIDTH)
                .shortCallStrike(scs)
                .longCallStrike(scs + SPREAD_WIDTH)
                .spreadWidth(SPREAD_WIDTH)
                .openingCredit(totalCredit)
                .entryDeltaPut(Math.abs(shortPut.getGreeks().getDelta()))
                .entryDeltaCall(shortCall.getGreeks().getDelta())
                .build();
    }

    private Option bestOtmLeg(List<Option> chain, boolean isCall, double spot, double targetDelta) {
        double deltaMax = Math.min(targetDelta * 2.5, 0.45);
        return chain.stream()
                .filter(o -> o.getGreeks() != null)
                .filter(o -> {
                    Boolean side = detectCall(o);
                    return side != null && side == isCall;
                })
                .filter(o -> isCall ? o.getStrike() > spot : o.getStrike() < spot)
                .filter(o -> {
                    float d = o.getGreeks().getDelta();
                    double abs = Math.abs(d);
                    return !Float.isNaN(d) && !Float.isInfinite(d) && abs > 0.001 && abs <= deltaMax;
                })
                .min(Comparator.comparingDouble(o ->
                        Math.abs(Math.abs(o.getGreeks().getDelta()) - targetDelta)))
                .orElse(null);
    }

    private Boolean detectCall(Option opt) {
        String t = opt.getOptionType();
        if (t != null) {
            String u = t.trim().toUpperCase();
            if ("CALL".equals(u) || "C".equals(u)) return true;
            if ("PUT".equals(u)  || "P".equals(u)) return false;
        }
        String sym = opt.getSymbol();
        if (sym != null) {
            for (int i = sym.length() - 1; i >= 0; i--) {
                char ch = sym.charAt(i);
                if (ch == 'C') return true;
                if (ch == 'P') return false;
                if (!Character.isDigit(ch)) break;
            }
        }
        return null;
    }

    private double midpoint(Option opt) {
        float bid = opt.getBid();
        float ask = opt.getAsk();
        if (bid > 0 && ask > 0) return (bid + ask) / 2.0;
        if (ask > 0) return ask;
        if (bid > 0) return bid;
        float last = opt.getLast();
        return last > 0 ? last : 0.0;
    }

    private List<Option> fetchChain(String symbol, String expDate) {
        try {
            OptionChainsResponse resp = cachedOptionChainService.getOptionChains(symbol, expDate);
            Options options = (resp != null) ? resp.getOptions() : null;
            return (options != null && options.getOption() != null)
                    ? options.getOption() : List.of();
        } catch (Exception e) {
            log.warn("1DTE: chain fetch failed for {} {}: {}", symbol, expDate, e.getMessage());
            return List.of();
        }
    }
}
