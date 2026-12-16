package com.jep.condors.shortterm;

import java.time.DayOfWeek;
import java.time.LocalDate;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import com.jep.condors.indicators.UnderlyingTechnicalService;
import com.jep.condors.indicators.UnderlyingTechnicalService.TechnicalIndicators;
import com.jep.tw.shared.data.tasty.metrics.MarketMetricsResponse;
import com.jep.tw.shared.data.tradier.quotes.Quote;
import com.jep.tw.shared.service.tasty.GetMarketMetrics;
import com.jep.tw.shared.service.tradier.marketdata.GetQuotes;

import lombok.extern.slf4j.Slf4j;

/**
 * Enriches a 1-DTE seed record with technical and volatility context.
 * All data sources are optional — any failure yields a null field rather than aborting the seed.
 */
@Service
@Slf4j
public class OneDteTechEnricher {

    @Autowired(required = false)
    private UnderlyingTechnicalService technicalService;

    @Autowired(required = false)
    private GetMarketMetrics getMarketMetrics;

    @Autowired(required = false)
    private GetQuotes getQuotes;

    private static final String VIX = "VIX";

    public OneDteTechContext enrich(String symbol, double spotPrice) {
        OneDteTechContext.OneDteTechContextBuilder b = OneDteTechContext.builder();

        b.dayOfWeek(LocalDate.now().getDayOfWeek().getValue());

        enrichTechnicals(b, symbol, spotPrice);
        enrichVolatility(b, symbol);
        enrichVix(b);

        return b.build();
    }

    private void enrichTechnicals(OneDteTechContext.OneDteTechContextBuilder b,
                                   String symbol, double spotPrice) {
        if (technicalService == null) return;
        try {
            TechnicalIndicators ti = technicalService.getTechnicalIndicators(symbol);
            b.rsi14(finite(ti.getRsi14()));
            b.atr14(finite(ti.getAtr14()));
            b.macdHist(finite(ti.getMacdHist()));
            b.adx14(finite(ti.getAdx14()));
            b.return5dPct(finite(ti.getReturn5dPct()));

            double sma50 = ti.getSma50();
            if (Double.isFinite(sma50) && sma50 > 0.0 && spotPrice > 0.0) {
                b.pctFromSma50((spotPrice - sma50) / sma50 * 100.0);
            }
        } catch (Exception e) {
            log.warn("1DTE tech enrichment failed for {}: {}", symbol, e.getMessage());
        }
    }

    private void enrichVolatility(OneDteTechContext.OneDteTechContextBuilder b, String symbol) {
        if (getMarketMetrics == null) return;
        try {
            MarketMetricsResponse resp = getMarketMetrics.getMarketMetrics(symbol);
            if (resp != null && resp.getData() != null
                    && resp.getData().getItems() != null
                    && !resp.getData().getItems().isEmpty()) {
                var item = resp.getData().getItems().get(0);
                double ivr = item.getImpliedVolatilityIndexRank();
                double ivCurrent = item.getImpliedVolatilityIndex();
                if (Double.isFinite(ivr)) b.ivRank(ivr * 100.0);
                if (Double.isFinite(ivCurrent)) b.iv30day(ivCurrent);
            }
        } catch (Exception e) {
            log.warn("1DTE IV enrichment failed for {}: {}", symbol, e.getMessage());
        }
    }

    private void enrichVix(OneDteTechContext.OneDteTechContextBuilder b) {
        if (getQuotes == null) return;
        try {
            Quote q = getQuotes.getSingleQuote(VIX);
            if (q != null) {
                double last = q.getLast();
                if (Double.isFinite(last) && last > 0.0) b.vixLevel(last);
            }
        } catch (Exception e) {
            log.warn("1DTE VIX enrichment failed: {}", e.getMessage());
        }
    }

    private static Double finite(double v) {
        return Double.isFinite(v) ? v : null;
    }
}
