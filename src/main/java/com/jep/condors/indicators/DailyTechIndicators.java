package com.jep.condors.indicators;

import java.time.LocalDate;

import org.springframework.stereotype.Service;

import com.jep.condors.indicators.PositionTypeRecommender.Inputs;
import com.jep.tw.shared.data.tasty.metrics.MarketMetricsResponse;
import com.jep.tw.shared.data.tradier.quotes.Quote;
import com.jep.tw.shared.service.tasty.GetMarketMetrics;
import com.jep.tw.shared.service.tradier.marketdata.GetQuotes;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/*
 * Once a day, retrieve OHLC data for each symbol in the watchlist. Use this data to calculate the tech indicators
 * used for suggesting new positions. Also gather upcoming earnings or ex dividend days and any other data needed
 * for the day. Save the data to a DB table.
 */

@Service
@Slf4j
@RequiredArgsConstructor
public class DailyTechIndicators {
    private final UnderlyingTechnicalService technicals;
    private final GetMarketMetrics getMarketMetrics;
    private final GetQuotes getQuotes;
    private final PositionTypeRecommender recommender = new PositionTypeRecommender();
    
     
    public void get( String symbol ) {
        int dteMin = 30;
        int dteMax = 45;

        // 1) Technicals
        var ti = technicals.getTechnicalIndicators(symbol, LocalDate.now().minusDays(300), LocalDate.now());

        // Pick a target DTE inside [dteMin, dteMax] (midpoint)
        int targetDte = Math.max(dteMin, Math.min(dteMax, (dteMin + dteMax) / 2));

        // 2) Volatility metrics (Tasty)
        double ivrPct = 0.0;
        double iv30day = 0.0;
        MarketMetricsResponse metricsResponse = getMarketMetrics.getMarketMetrics(symbol);
        if (metricsResponse != null &&
            metricsResponse.getData() != null &&
            metricsResponse.getData().getItems() != null &&
            !metricsResponse.getData().getItems().isEmpty()) {
            var item = metricsResponse.getData().getItems().get(0);
            ivrPct = 100.0 * item.getImpliedVolatilityIndexRank();  // 0..1 -> percent
            iv30day = item.getImpliedVolatility30Day();              // ATM IV (fraction)
        }

        // 3) Expected move (ATR scaled by sqrt(DTE))
        double expectedMove = ti.getAtr14() * Math.sqrt(Math.max(1, targetDte));

        // 4) Quote
        Quote quote = getQuotes.getSingleQuote(symbol);

        // 5) Build Inputs for recommender
        Inputs inp = new Inputs();
        inp.symbol = symbol;
        inp.price = quote != null ? quote.getLast() : 0.0;
        inp.ivRank = ivrPct;
        inp.iv30day = iv30day;
        inp.sma30 = ti.getSma30();
        inp.sma200 = ti.getSma200();
        inp.rsi14 = ti.getRsi14();
        inp.macd = ti.getMacd();
        inp.macdSignal = ti.getMacdSignal();
        inp.macdHist = ti.getMacdHist();
        inp.atr14 = ti.getAtr14();
        inp.dte = targetDte;
        inp.hasEarningsSoon = false; // wire up if/when you have it
        
        inp.adx14 = ti.getAdx14();
        inp.plusDI = ti.getPlusDI();
        inp.minusDI = ti.getMinusDI();

        var rec = recommender.recommend(inp, symbol);

    }
}
