package com.jep.condors.analytics.learning;

import java.util.List;
import java.util.Map;
import java.util.OptionalDouble;
import java.util.stream.Collectors;

import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.jep.tw.shared.data.SessionBean;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@RestController
@RequestMapping("/api/learning")
@RequiredArgsConstructor
@Slf4j
public class LearningAnalysisController {

    private final LearningDatasetScheduler eodPipeline;
    private final LearningSnapshotOutcomeRepository outcomeRepo;
    private final SessionBean sessionBean;

    @PostMapping("/run-eod-pipeline")
    public String runEodPipeline() {
        log.info("Manual EOD pipeline triggered via API");
        eodPipeline.runEodPipeline(sessionBean.getUserId());
        return "{\"status\":\"ok\"}";
    }

    @GetMapping("/dataset")
    public List<LearningSnapshotOutcomeEntity> getDataset(
            @RequestParam(required = false) String symbol,
            @RequestParam(required = false) String outcome) {

        long userId = sessionBean.getUserId();
        if (symbol != null) {
            return outcomeRepo.findBySymbolAndUserId(symbol, userId);
        }
        if (outcome != null) {
            return outcomeRepo.findByShadowTradeOutcomeAndUserId(outcome, userId);
        }
        return outcomeRepo.findByUserId(userId);
    }

    @GetMapping("/dataset/summary")
    public DatasetSummary getSummary() {
        List<LearningSnapshotOutcomeEntity> all = outcomeRepo.findByUserId(sessionBean.getUserId());

        Map<String, Long> byOutcome = all.stream()
                .collect(Collectors.groupingBy(
                        e -> e.getShadowTradeOutcome() != null ? e.getShadowTradeOutcome() : "UNKNOWN",
                        Collectors.counting()));

        Map<String, Long> byIvrBucket = all.stream()
                .collect(Collectors.groupingBy(
                        e -> e.getIvrBucket() != null ? e.getIvrBucket() : "UNKNOWN",
                        Collectors.counting()));

        Map<String, Long> byGexRegime = all.stream()
                .collect(Collectors.groupingBy(
                        e -> e.getGexRegime() != null ? e.getGexRegime() : "UNKNOWN",
                        Collectors.counting()));

        OptionalDouble avgRaw = all.stream().mapToDouble(LearningSnapshotOutcomeEntity::getRawOptimizerScore).average();
        OptionalDouble avgNorm = all.stream().mapToDouble(LearningSnapshotOutcomeEntity::getNormalizedScore).average();

        return new DatasetSummary(
                all.size(),
                byOutcome,
                byIvrBucket,
                byGexRegime,
                avgRaw.orElse(0.0),
                avgNorm.orElse(0.0));
    }

    @GetMapping(value = "/dataset/csv", produces = MediaType.TEXT_PLAIN_VALUE)
    public String getCsv() {
        List<LearningSnapshotOutcomeEntity> all = outcomeRepo.findByUserId(sessionBean.getUserId());

        StringBuilder sb = new StringBuilder();
        sb.append("symbol,expiration,strategy,dte,scannedAt,ivrBucket,gexRegime,sma30VsSma200,priceVsSma200,rsiBucket," +
                  "rawOptimizerScore,normalizedScore,shadowTradeOutcome,finalPnlPct,maxProfitPct,maxDrawdownPct," +
                  "wouldHaveHitProfitTarget,wouldHaveHitStopLoss,wouldHaveRequiredRoll\n");

        for (LearningSnapshotOutcomeEntity e : all) {
            sb.append(e.getSymbol()).append(',')
              .append(e.getExpiration()).append(',')
              .append(e.getStrategy()).append(',')
              .append(e.getDte()).append(',')
              .append(e.getScannedAt()).append(',')
              .append(e.getIvrBucket()).append(',')
              .append(e.getGexRegime()).append(',')
              .append(e.getSma30VsSma200()).append(',')
              .append(e.getPriceVsSma200()).append(',')
              .append(e.getRsiBucket()).append(',')
              .append(e.getRawOptimizerScore()).append(',')
              .append(e.getNormalizedScore()).append(',')
              .append(e.getShadowTradeOutcome()).append(',')
              .append(e.getFinalPnlPct()).append(',')
              .append(e.getMaxProfitPct()).append(',')
              .append(e.getMaxDrawdownPct()).append(',')
              .append(e.getWouldHaveHitProfitTarget()).append(',')
              .append(e.getWouldHaveHitStopLoss()).append(',')
              .append(e.getWouldHaveRequiredRoll()).append('\n');
        }

        return sb.toString();
    }

    public record DatasetSummary(
            int totalRows,
            Map<String, Long> byOutcome,
            Map<String, Long> byIvrBucket,
            Map<String, Long> byGexRegime,
            double avgRawScore,
            double avgNormalizedScore) {}
}
