// com/jep/condors/service/ai/recommender/IntradayController.java
package com.jep.condors.indicators;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.jep.condors.indicators.IntradayTechnicalService.IntradayIndicators;

@RestController
@RequestMapping("/api/intraday")
public class IntradayController {

    private final IntradayTechnicalService intraday;

    public IntradayController(IntradayTechnicalService intraday) {
        this.intraday = intraday;
    }

    @GetMapping("/decision")
    public DecisionResponse decide(@RequestParam String symbol,
                                   @RequestParam SpreadDecisionIntraday.Side side, // PUT or CALL
                                   @RequestParam double shortDelta,
                                   @RequestParam double targetDelta,
                                   @RequestParam double debitToClose,
                                   @RequestParam double debitToRoll,
                                   @RequestParam double spreadWidth,
                                   @RequestParam(defaultValue = "15") int intervalMinutes,
                                   @RequestParam(defaultValue = "200") int lookbackBars,
                                   @RequestParam(defaultValue = "false") boolean nearingEOD,
                                   @RequestParam(required = false) Double ivRankPct) {

        var ind = intraday.getIntradayIndicators(symbol, intervalMinutes, lookbackBars);

        SpreadDecisionIntraday.Inputs in = new SpreadDecisionIntraday.Inputs();
        in.side = side;
        in.shortDelta = shortDelta;
        in.targetDelta = targetDelta;
        in.debitToClose = debitToClose;
        in.debitToRoll = debitToRoll;
        in.spreadWidth = spreadWidth;

        in.adx = ind.adx;
        in.rsi = ind.rsi;
        in.touchedLowerBand = ind.touchedLowerBand;
        in.touchedUpperBand = ind.touchedUpperBand;
        in.bandsWidening = ind.bandsWidening;
        in.atrRising = ind.atrRising;
        in.ivRankPct = (ivRankPct != null) ? ivRankPct : ind.ivRankPct;
        in.nearingEOD = nearingEOD;

        var res = SpreadDecisionIntraday.evaluate(in);

        DecisionResponse r = new DecisionResponse();
        r.symbol = symbol;
        r.intervalMinutes = intervalMinutes;
        r.decision = res.decision.name();
        r.confidence = res.confidence;
        r.suggestedNewShortDelta = res.suggestedNewShortDelta;
        r.rationale = res.rationale;
        r.adx = ind.adx; r.rsi = ind.rsi;
        r.touchedLowerBand = ind.touchedLowerBand;
        r.touchedUpperBand = ind.touchedUpperBand;
        r.bandsWidening = ind.bandsWidening;
        r.atrRising = ind.atrRising;
        return r;
    }

    public static class DecisionResponse {
        public String symbol;
        public int intervalMinutes;
        public String decision;
        public double confidence;
        public double suggestedNewShortDelta;
        public String rationale;
        // echo some indicators for transparency
        public double adx, rsi;
        public boolean touchedLowerBand, touchedUpperBand, bandsWidening, atrRising;
    }
}
