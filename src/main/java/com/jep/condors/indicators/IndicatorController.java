package com.jep.condors.indicators;

import java.time.LocalDate;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.jep.condors.indicators.PositionTypeRecommender.Inputs;
import com.jep.tw.shared.data.tasty.metrics.MarketMetricsResponse;
import com.jep.tw.shared.data.tradier.quotes.Quote;
import com.jep.tw.shared.service.tasty.GetMarketMetrics;
import com.jep.tw.shared.service.tradier.marketdata.GetQuotes;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@RestController
@RequestMapping("/api/indicators")
@RequiredArgsConstructor
@Slf4j
public class IndicatorController {

    private final UnderlyingTechnicalService technicals;
    private final GetMarketMetrics getMarketMetrics;
    private final GetQuotes getQuotes;
    private final DailyTechIndicators dailyTechIndicators;
    private final PositionTypeRecommender recommender = new PositionTypeRecommender();
    
     
    @GetMapping(value = "test-daily-indicators/{symbol}")
    public void testDailyIndicators(@PathVariable String symbol) {
    	dailyTechIndicators.get(symbol);
    }
    
    @GetMapping
    public IndicatorResponse get(@RequestParam String symbol,
                                 @RequestParam(defaultValue = "30") int dteMin,
                                 @RequestParam(defaultValue = "45") int dteMax) {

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

        // 6) Response DTO
        IndicatorResponse r = new IndicatorResponse();
        r.symbol = symbol;
        r.price = inp.price;
        r.ivRankPct = inp.ivRank;
        r.ivIndex = inp.iv30day;
        r.rsi14 = ti.getRsi14();
        r.sma30 = ti.getSma30();
        r.sma200 = ti.getSma200();
        r.atr14 = ti.getAtr14();
        r.macd = ti.getMacd();
        r.macdSignal = ti.getMacdSignal();
        r.macdHist = ti.getMacdHist();
        
        r.adx14 = ti.getAdx14();
        r.plusDI = ti.getPlusDI();
        r.minusDI = ti.getMinusDI();
        
        r.skewRatio20d = Double.NaN; // available if you later wire your 20Δ skew
        r.call20dMid = 0.0;
        r.put20dMid = 0.0;
        r.targetDte = targetDte;
        r.expectedMove = expectedMove;
        r.recommendation = rec.type.name();
        r.rationale = rec.rationale;
        r.targetShortDelta = rec.targetShortDelta;
        return r;
    }

    // ------------ DTO ------------
    public static class IndicatorResponse {
        public String symbol;
        public double price;
        public double ivRankPct;
        public double ivIndex;
        public double rsi14;
        public double sma30;
        public double sma200;
        public double atr14;
        public double macd;
        public double macdSignal;
        public double macdHist;
        
        public double adx14;		// Average Directional Index (ADX) and Directional Movement Index (DMI)
        public double plusDI;
        public double minusDI;        
        
        public double skewRatio20d;
        public double call20dMid;
        public double put20dMid;
        public int    targetDte;
        public double expectedMove;
        public String recommendation; // PUT_VERTICAL / CALL_VERTICAL / IRON_CONDOR / NONE
        public String rationale;
        public double targetShortDelta;
    }
}
