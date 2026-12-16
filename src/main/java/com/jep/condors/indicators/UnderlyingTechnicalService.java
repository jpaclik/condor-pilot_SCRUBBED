package com.jep.condors.indicators;

import java.io.IOException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

import org.springframework.cache.annotation.Cacheable;
import org.springframework.stereotype.Service;

import com.jep.tw.shared.data.tradier.DayQuote;
import com.jep.tw.shared.service.tradier.marketdata.HistoricalQuoteService;

import lombok.Data;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * Fetches historical OHLC data from Tradier and computes technical indicators:
 * - SMA(30), SMA(200)
 * - RSI(14)
 * - ATR(14)
 * - MACD(12,26,9) => macd, signal, histogram
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class UnderlyingTechnicalService {

    private final HistoricalQuoteService historicalQuoteService;

    /**
     * Convenience wrapper: fetch ~1 year of daily data (enough for SMA200)
     */
    @Cacheable(
	    value = "getTechnicalIndicators",
	    key = "#symbol",
	    unless = "#result == null || #result.dataWarning"
	)
    public TechnicalIndicators getTechnicalIndicators(String symbol) throws IOException {
        LocalDate end = LocalDate.now();
        LocalDate start = end.minusDays(300); // ~1y buffer to ensure we can seed EMAs reliably
        return getTechnicalIndicators(symbol, start, end);
    }

    /**
     * Fetch indicators for a custom date range.
     */
    @Cacheable(
	    value = "getTechnicalIndicatorsDateRange",
	    key = "#symbol + '_' + #start + '_' + #end",
	    unless = "#result == null || #result.dataWarning"
	)
    public TechnicalIndicators getTechnicalIndicators(String symbol, LocalDate start, LocalDate end) {
    	List<DayQuote> quotes = historicalQuoteService.getMultiDayQuotes(symbol, start.toString(), end.toString());
        return calculateIndicators( quotes );
    }

    // -------------------- Calculations --------------------

    private TechnicalIndicators calculateIndicators(List<DayQuote> bars) {
        TechnicalIndicators ti = new TechnicalIndicators();

        if (bars == null || bars.isEmpty()) {
            log.warn("No OHLC bars returned — all indicators will be NaN");
            ti.setDataWarning(true);
            ti.setSma30(Double.NaN); ti.setSma50(Double.NaN); ti.setSma200(Double.NaN);
            ti.setRsi14(Double.NaN); ti.setAtr14(Double.NaN);
            ti.setMacd(Double.NaN); ti.setMacdSignal(Double.NaN); ti.setMacdHist(Double.NaN);
            ti.setAdx14(Double.NaN); ti.setPlusDI(Double.NaN); ti.setMinusDI(Double.NaN);
            return ti;
        }

        List<Double> closes = new ArrayList<>(bars.size());
        for (DayQuote bar : bars) {
        	closes.add( (double) bar.getClose());
        }

        ti.setSma30(sma(closes, 30));
        ti.setSma50(sma(closes, 50));
        ti.setSma200(sma(closes, 200));
        
        log.debug( String.format("RSI values: regular=%4.2f, Wilder=%4.2f", rsi(closes, 14), rsiWilder(closes, 14, false)));
        //ti.setRsi14( rsi(closes, 14));
        ti.setRsi14( rsiWilder(closes, 14, false));		// Gets closer to matching TradingView's value
        
        ti.setAtr14(atr(bars, 14));

        double[] macdVals = macdLast(closes, 12, 26, 9);
        ti.setMacd(macdVals[0]);
        ti.setMacdSignal(macdVals[1]);
        ti.setMacdHist(macdVals[2]);
        
        DmiAdx.Result dmi = DmiAdxAdapters.compute(bars, 14);
        ti.setAdx14( dmi.adx );
        ti.setPlusDI( dmi.plusDI );
        ti.setMinusDI( dmi.minusDI );

        ti.setReturn5dPct(computeReturn5dPct(closes));

        return ti;
    }

    private double computeReturn5dPct(List<Double> closes) {
        if (closes == null || closes.size() < 6) return Double.NaN;
        double current = closes.get(closes.size() - 1);
        double fiveDaysAgo = closes.get(closes.size() - 6);
        if (!Double.isFinite(current) || !Double.isFinite(fiveDaysAgo) || fiveDaysAgo <= 0.0) return Double.NaN;
        return (current - fiveDaysAgo) / fiveDaysAgo * 100.0;
    }

    private double sma(List<Double> values, int period) {
        if (values == null || values.size() < period) return Double.NaN;
        double sum = 0.0;
        for (int i = values.size() - period; i < values.size(); i++) {
            sum += values.get(i);
        }
        return sum / period;
    }

    /**
     * RSI(14) using simple average for initial seed and then rolling average for the last window only.
     * For decisioning, final value is usually what you need.
     */
    private double rsi(List<Double> closes, int period) {
        if (closes == null || closes.size() < period + 1) return Double.NaN;

        double gain = 0.0, loss = 0.0;
        // Compute on the most recent 'period' changes
        for (int i = closes.size() - period; i < closes.size(); i++) {
            double change = closes.get(i) - closes.get(i - 1);
            if (change > 0) gain += change;
            else loss -= change; // add absolute loss
        }
        double avgGain = gain / period;
        double avgLoss = loss / period;

        if (avgLoss == 0.0) return 100.0;
        double rs = avgGain / avgLoss;
        return 100.0 - (100.0 / (1.0 + rs));
    }
    
	// Wilder RSI (TradingView default), computed on the last CLOSED daily bar when
	// includeLastBar=false.
	// 'closes' must be oldest -> newest.
	private static double rsiWilder(List<Double> closes, int length, boolean includeLastBar) {
		if (closes == null)
			return Double.NaN;

		int end = closes.size();
		if (!includeLastBar) {
			end -= 1; // exclude today's still-open bar
		}
		if (end < length + 1)
			return Double.NaN; // need at least (length+1) closes

		// --- Seed on the FIRST 'length' changes in the usable series ---
		double avgGain = 0.0, avgLoss = 0.0;
		for (int i = 1; i <= length; i++) {
			double change = closes.get(i) - closes.get(i - 1);
			if (change > 0)
				avgGain += change;
			else
				avgLoss -= change; // make positive
		}
		avgGain /= length;
		avgLoss /= length;

		// --- Wilder smoothing across the ENTIRE series up to 'end' ---
		for (int i = length + 1; i < end; i++) {
			double change = closes.get(i) - closes.get(i - 1);
			double gain = Math.max(change, 0.0);
			double loss = Math.max(-change, 0.0);

			// Wilder RMA: newAvg = (prevAvg*(length-1) + current)/length
			avgGain = (avgGain * (length - 1) + gain) / length;
			avgLoss = (avgLoss * (length - 1) + loss) / length;
		}

		if (avgLoss == 0.0)
			return 100.0;
		double rs = avgGain / avgLoss;
		return 100.0 - (100.0 / (1.0 + rs));
	}

    /**
     * ATR(14) using simple average of True Range over the last 'period' bars.
     */
    private double atr(List<DayQuote> bars, int period) {
        if (bars == null || bars.size() < period + 1) return Double.NaN;

        double sumTR = 0.0;
        // Use last 'period' TRs
        for (int i = bars.size() - period; i < bars.size(); i++) {
            DayQuote today = bars.get(i);
            DayQuote yesterday = bars.get(i - 1);
            if( Float.isNaN( today.getHigh()) || Float.isNaN( today.getLow()) || Float.isNaN( yesterday.getClose())) {
            	period--;		// Bad data for this date - adjust the period to compensate
            } else {
	            double tr = Math.max(today.getHigh() - today.getLow(),
	                    Math.max(Math.abs(today.getHigh() - yesterday.getClose()),
	                             Math.abs(today.getLow() - yesterday.getClose())));
	            sumTR += tr;
//	            log.debug( String.format("i=%d, sumTR=%f, tr=%f", i, sumTR, tr ));
//	            int x=1;
            }
        }
        return sumTR / period;
    }

    /**
     * Compute the latest MACD values (12,26,9) using EMA with SMA seeding.
     * Returns array: [macd, signal, histogram] for the most recent bar.
     */
    private double[] macdLast(List<Double> closes, int fast, int slow, int signal) {
        if (closes == null || closes.size() < Math.max(slow, signal) + 5) {
            return new double[]{Double.NaN, Double.NaN, Double.NaN};
        }

        // EMA multipliers
        double kFast = 2.0 / (fast + 1.0);
        double kSlow = 2.0 / (slow + 1.0);
        double kSignal = 2.0 / (signal + 1.0);

        // Seed EMAs with SMA of initial windows
        double emaFast = smaPrefix(closes, fast);
        double emaSlow = smaPrefix(closes, slow);

        List<Double> macdSeries = new ArrayList<>(closes.size());

        // Start from the index after both seeds finished
        int i = Math.max(fast, slow);
        for (; i < closes.size(); i++) {
            double c = closes.get(i);
            emaFast = c * kFast + emaFast * (1.0 - kFast);
            emaSlow = c * kSlow + emaSlow * (1.0 - kSlow);
            macdSeries.add(emaFast - emaSlow);
        }

        if (macdSeries.size() < signal + 1) {
            return new double[]{Double.NaN, Double.NaN, Double.NaN};
        }

        // Seed signal EMA with SMA of first 'signal' macd values
        double signalEma = 0.0;
        for (int j = 0; j < signal; j++) signalEma += macdSeries.get(j);
        signalEma /= signal;

        // Continue EMA to the end
        for (int j = signal; j < macdSeries.size(); j++) {
            double m = macdSeries.get(j);
            signalEma = m * kSignal + signalEma * (1.0 - kSignal);
        }

        double macd = macdSeries.get(macdSeries.size() - 1);
        double macdSignal = signalEma;
        double macdHist = macd - macdSignal;

        return new double[]{macd, macdSignal, macdHist};
    }

    private double smaPrefix(List<Double> values, int period) {
        double sum = 0.0;
        for (int i = 0; i < period; i++) sum += values.get(i);
        return sum / period;
    }

    @Data
    public static class TechnicalIndicators {
        private boolean dataWarning;  // true when Tradier returned no OHLC data; all indicator fields will be NaN
        private double sma30;
        private double sma50;
        private double sma200;
        private double rsi14;
        private double atr14;
        private double macd;       // MACD line (fast EMA - slow EMA)
        private double macdSignal; // EMA of MACD line
        private double macdHist;   // macd - macdSignal

        private double adx14;
        private double plusDI;
        private double minusDI;
        private double return5dPct;
    }
}
