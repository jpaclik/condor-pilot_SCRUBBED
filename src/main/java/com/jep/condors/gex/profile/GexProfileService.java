package com.jep.condors.gex.profile;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import com.jep.condors.data.ScoredSpread;
import com.jep.tw.shared.data.tradier.Greeks;
import com.jep.tw.shared.data.tradier.Option;
import com.jep.tw.shared.data.tradier.OptionChainsResponse;
import com.jep.tw.shared.data.tradier.Options;
import com.jep.tw.shared.service.tradier.marketdata.CachedOptionChainService;
import com.jep.tw.shared.service.tradier.marketdata.GetQuotes;

import lombok.extern.slf4j.Slf4j;


@Service
@Slf4j
public class GexProfileService {

    @Autowired(required = false)
    private CachedOptionChainService cachedOptionChainService;

    @Autowired(required = false)
    private GetQuotes getQuotes;

    private enum Side { CALL, PUT }

    public GexProfileResponse generateGexProfile(String symbol, String expDate) {
        Objects.requireNonNull(symbol, "symbol");
        Objects.requireNonNull(expDate, "expDate");

        float underlyingPrice = fetchUnderlyingPrice(symbol);

        List<Option> chain = fetchChain(symbol, expDate);
        List<ScoredSpread> rows = new ArrayList<>(chain.size());

        for (Option opt : chain) {
            Greeks g = opt.getGreeks();
            if (g == null) continue;

            float deltaF = g.getDelta();
            float gammaF = g.getGamma();

            if (!isFinite(deltaF) || !isFinite(gammaF)) continue;
            
            if( Math.abs(deltaF) < .02 ) {
            	continue;
            }

            int oi = Math.max(0, opt.getOpenInterest());
            if (oi == 0) continue;

            double strikeF = opt.getStrike();
            double spot = underlyingPrice;
            Side side = detectSide(opt, spot);

            // Skip ITM legs
            if (isFinite((float) spot) && spot > 0.0f) {
                if (side == Side.CALL && strikeF < spot) { 
                	continue;
                }
                if (side == Side.PUT  && strikeF > spot) { 
                	continue;
                }
            }

            double signedGEX = deltaF * gammaF * oi * spot;

            ScoredSpread row = new ScoredSpread();
            row.setCall(side == Side.CALL ? true : false);
            row.setSide(side == Side.CALL ? "CALL" : "PUT");
            row.setSideOrder(side == Side.CALL ? 1 : 0);
            row.setGexSigned(signedGEX);
            row.setShortLeg(opt);
            row.setShortStrike(opt.getStrike());
            row.setShortDelta(deltaF);
            
            log.trace(row.formattedToString());
            rows.add(row);
        }

        rows.sort(
    	    Comparator.comparing(ScoredSpread::getSideOrder).reversed()
    	              .thenComparing(s -> s.getShortLeg().getStrike(), Comparator.reverseOrder())
    	);

    	Float maxPut = rows.stream()
    	    .filter(s -> s.getSideOrder() != null && s.getSideOrder() == 0)
    	    .map(s -> s.getShortLeg().getStrike())
    	    .max(Float::compareTo)
    	    .orElse(null);

    	Float minCall = rows.stream()
    	    .filter(s -> s.getSideOrder() != null && s.getSideOrder() == 1)
    	    .map(s -> s.getShortLeg().getStrike())
    	    .min(Float::compareTo)
    	    .orElse(null);

        Double maxPain = calculateMaxPainStrike(chain);
        Double atmIv   = calculateAtmIv(chain, underlyingPrice);

        if( maxPut == null || minCall == null ) {
        	return null;
        }

        return GexProfileResponse.builder()
                .symbol(symbol)
                .expDate(expDate)
                .currentPrice(underlyingPrice)
                .maxPutStrike((double)maxPut)
                .minCallStrike((double)minCall)
                .maxPainStrike(maxPain)
                .atmIv(atmIv)
                .rows(rows)
                .build();
    }

    // ---------- ATM IV ----------

    /**
     * Average midIv of the nearest OTM put and nearest OTM call to the current spot.
     * Returns null if the chain has no usable IV data.
     */
    private Double calculateAtmIv(List<Option> chain, float spot) {
        if (chain == null || chain.isEmpty() || !isFinite(spot) || spot <= 0) return null;

        Option bestCall = null;
        Option bestPut  = null;
        double bestCallDist = Double.MAX_VALUE;
        double bestPutDist  = Double.MAX_VALUE;

        for (Option opt : chain) {
            if (opt.getGreeks() == null) continue;
            float iv = opt.getGreeks().getMidIv();
            if (!isFinite(iv) || iv <= 0) continue;

            double strike = opt.getStrike();
            Boolean isCall = isCallOption(opt);
            if (isCall == null) continue;

            if (isCall && strike >= spot) {
                double dist = strike - spot;
                if (dist < bestCallDist) { bestCallDist = dist; bestCall = opt; }
            } else if (!isCall && strike <= spot) {
                double dist = spot - strike;
                if (dist < bestPutDist)  { bestPutDist  = dist; bestPut  = opt; }
            }
        }

        if (bestCall == null && bestPut == null) return null;
        if (bestCall == null) return (double) bestPut.getGreeks().getMidIv();
        if (bestPut  == null) return (double) bestCall.getGreeks().getMidIv();
        return ((double) bestCall.getGreeks().getMidIv() + (double) bestPut.getGreeks().getMidIv()) / 2.0;
    }

    // ---------- Max Pain ----------
    // Single source of truth in MaxPainCalculator (shared with the search-time entry snapshot).
    private Double calculateMaxPainStrike(List<Option> chain) {
        return com.jep.condors.gex.data.MaxPainCalculator.strike(chain);
    }

    private Boolean isCallOption(Option opt) {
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
                if (Character.isDigit(ch)) continue;
            }
        }
        return null;
    }

    private float fetchUnderlyingPrice(String symbol) {
        try {
            if (getQuotes != null) return getQuotes.getSingleQuote(symbol).getLast();
        } catch (Exception e) {
            log.debug("Failed to fetch quote for {}: {}", symbol, e.getMessage());
        }
        return Float.NaN;
    }

    private List<Option> fetchChain(String symbol, String expDate) {
        OptionChainsResponse resp = cachedOptionChainService.getOptionChains(symbol, expDate);
        Options options = (resp != null) ? resp.getOptions() : null;
        return (options != null && options.getOption() != null)
                ? options.getOption() : Collections.emptyList();
    }

    private static Side detectSide(Option opt, double spot) {
        String t = opt.getOptionType();
        if (t != null) {
            String u = t.trim().toUpperCase();
            if ("CALL".equals(u) || "C".equals(u)) { 
            	return Side.CALL;
            }
            if ("PUT".equals(u)  || "P".equals(u)) { 
            	return Side.PUT;
            }
        }
        String sym = opt.getSymbol();
        if (sym != null) {
            for (int i = sym.length() - 1; i >= 0; i--) {
                char ch = sym.charAt(i);
                if (ch == 'C') return Side.CALL;
                if (ch == 'P') return Side.PUT;
            }
        }
        double k = opt.getStrike();
        if (Double.isFinite(spot) && spot > 0.0) return (k >= spot) ? Side.CALL : Side.PUT;
        return Side.PUT;
    }

    private static boolean isFinite(float v) {
        return !Float.isNaN(v) && !Float.isInfinite(v);
    }

}
