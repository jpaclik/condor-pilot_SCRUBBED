package com.jep.condors.backtest.outcome;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import com.jep.condors.backtest.chain.OptionChainSnapshotEntity;
import com.jep.condors.backtest.chain.OptionChainSnapshotRepository;
import com.jep.condors.backtest.entry.BacktestEntryCandidateEntity;
import com.jep.condors.backtest.entry.BacktestEntryCandidateRepository;

import lombok.RequiredArgsConstructor;

/**
 * Computes outcomes for backtest entry candidates by walking forward through
 * option_chain_snapshot data after the entry date.
 *
 * Exit rules:
 *   1. Stop loss   — spread value reaches stopMultiplier × entryCredit on any EOD snapshot
 *   2. 21 DTE close — exit at the last snapshot date on or before expiration - 21 days
 *   3. Data cutoff — snapshot data ends before 21 DTE (Jun/Jul expirations whose window
 *                    is still open); exit at the last available date
 *
 * All mid prices are EOD snapshot mids (bid+ask)/2. No intraday stop simulation.
 */
@Service
@RequiredArgsConstructor
public class BacktestOutcomeRunner {

    private static final Logger log = LoggerFactory.getLogger(BacktestOutcomeRunner.class);

    static final double  DEFAULT_STOP_MULTIPLIER = 2.0;
    static final String  OUTCOME_VERSION         = "EXIT_V1";
    static final String  PARAMS_VERSION          = "PARAMS_V4";

    private final BacktestEntryCandidateRepository candidateRepo;
    private final OptionChainSnapshotRepository    snapshotRepo;
    private final BacktestEntryOutcomeRepository   outcomeRepo;

    // ─────────────────────────────────────────────────────────────────────────

    public int runForExpiration(String expiration) {
        return runForExpiration(expiration, DEFAULT_STOP_MULTIPLIER);
    }

    public int runForExpiration(String expiration, double stopMultiplier) {
        if (outcomeRepo.existsByExpirationAndOutcomeVersionAndParamsVersion(expiration, OUTCOME_VERSION, PARAMS_VERSION)) {
            log.info("Outcomes already computed: exp={} version={} params={} — skipping",
                    expiration, OUTCOME_VERSION, PARAMS_VERSION);
            return 0;
        }

        List<BacktestEntryCandidateEntity> candidates =
                candidateRepo.findByExpirationAndParamsVersion(expiration, PARAMS_VERSION);
        if (candidates.isEmpty()) {
            log.warn("No candidates found for expiration={}", expiration);
            return 0;
        }

        LocalDate expirationDate = LocalDate.parse(expiration);
        LocalDate dte21Date      = expirationDate.minusDays(21);

        Map<String, List<BacktestEntryCandidateEntity>> bySymbol = candidates.stream()
                .collect(Collectors.groupingBy(BacktestEntryCandidateEntity::getSymbol));

        List<BacktestEntryOutcomeEntity> results = new ArrayList<>();
        LocalDateTime now = LocalDateTime.now();

        for (Map.Entry<String, List<BacktestEntryCandidateEntity>> entry : bySymbol.entrySet()) {
            String symbol        = entry.getKey();
            List<BacktestEntryCandidateEntity> symCandidates = entry.getValue();

            List<OptionChainSnapshotEntity> snapshots = snapshotRepo.findBySymbolAndExpiration(symbol, expiration);
            if (snapshots.isEmpty()) {
                log.warn("No snapshots for symbol={} exp={}", symbol, expiration);
                continue;
            }

            // date → optionType → strike → mid
            Map<LocalDate, Map<String, Map<Double, Double>>> midIndex = buildMidIndex(snapshots);

            // date → underlying price (one per date, average if multiple rows)
            Map<LocalDate, Double> spotByDate = snapshots.stream()
                    .filter(s -> s.getUnderlyingPrice() != null && s.getUnderlyingPrice() > 0)
                    .collect(Collectors.toMap(
                            OptionChainSnapshotEntity::getSnapshotDate,
                            OptionChainSnapshotEntity::getUnderlyingPrice,
                            (a, b) -> (a + b) / 2.0));

            List<LocalDate> sortedDates = midIndex.keySet().stream().sorted().toList();

            for (BacktestEntryCandidateEntity candidate : symCandidates) {
                if (candidate.getLongStrike() == null) continue; // incomplete entry
                BacktestEntryOutcomeEntity outcome = computeOutcome(
                        candidate, expirationDate, dte21Date,
                        sortedDates, midIndex, spotByDate, stopMultiplier, now);
                if (outcome != null) results.add(outcome);
            }

            log.debug("symbol={} exp={} candidates={} outcomes computed so far={}",
                    symbol, expiration, symCandidates.size(), results.size());
        }

        outcomeRepo.saveAll(results);
        log.info("Outcomes saved: exp={} stopMult={} → {} outcomes", expiration, stopMultiplier, results.size());
        return results.size();
    }

    // ─────────────────────────────────────────────────────────────────────────

    private BacktestEntryOutcomeEntity computeOutcome(
            BacktestEntryCandidateEntity candidate,
            LocalDate expirationDate,
            LocalDate dte21Date,
            List<LocalDate> sortedDates,
            Map<LocalDate, Map<String, Map<Double, Double>>> midIndex,
            Map<LocalDate, Double> spotByDate,
            double stopMultiplier,
            LocalDateTime now) {

        String  optionType   = candidate.getSide().startsWith("PUT") ? "P" : "C";
        double  shortStrike  = candidate.getShortStrike();
        double  longStrike   = candidate.getLongStrike();
        double  entryCredit  = candidate.getCredit();
        double  width        = candidate.getWidth() != null ? candidate.getWidth()
                                                            : Math.abs(shortStrike - longStrike);
        double  stopThresh   = stopMultiplier * entryCredit;
        LocalDate entryDate  = candidate.getReplayDate();

        boolean breeched = false;

        // dates strictly after entry and up to 21 DTE
        List<LocalDate> holdDates = sortedDates.stream()
                .filter(d -> d.isAfter(entryDate) && !d.isAfter(dte21Date))
                .toList();

        for (LocalDate date : holdDates) {
            Double spot = spotByDate.get(date);
            if (spot != null) {
                if ("P".equals(optionType) && spot <= shortStrike) breeched = true;
                if ("C".equals(optionType) && spot >= shortStrike) breeched = true;
            }

            Double shortMid = getMid(midIndex, date, optionType, shortStrike);
            Double longMid  = getMid(midIndex, date, optionType, longStrike);
            if (shortMid == null || longMid == null) continue;

            double spreadValue = Math.max(0.0, shortMid - longMid);
            if (spreadValue >= stopThresh) {
                return build(candidate, date, "STOP_LOSS",
                        entryCredit, spreadValue, width, spot, breeched, stopMultiplier, now);
            }
        }

        // No stop — close at best available date up to 21 DTE
        if (!holdDates.isEmpty()) {
            LocalDate exitDate = holdDates.get(holdDates.size() - 1);
            Double shortMid = getMid(midIndex, exitDate, optionType, shortStrike);
            Double longMid  = getMid(midIndex, exitDate, optionType, longStrike);
            Double spot     = spotByDate.get(exitDate);

            double exitDebit;
            if (shortMid != null && longMid != null) {
                exitDebit = Math.max(0.0, shortMid - longMid);
            } else {
                exitDebit = spot != null
                        ? intrinsic(optionType, shortStrike, longStrike, width, spot) : 0.0;
            }

            String reason = exitDate.equals(dte21Date) ? "DTE_21_CLOSE" : "DATA_CUTOFF";
            return build(candidate, exitDate, reason,
                    entryCredit, exitDebit, width, spot, breeched, stopMultiplier, now);
        }

        // No data at all after entry — fall back to intrinsic at last available spot
        LocalDate lastDate = sortedDates.stream()
                .filter(d -> !d.isAfter(expirationDate))
                .reduce((a, b) -> b)
                .orElse(null);
        if (lastDate == null) return null;

        Double spot = spotByDate.get(lastDate);
        if (spot == null) return null;

        double intrinsic = intrinsic(optionType, shortStrike, longStrike, width, spot);
        String reason    = intrinsic <= 0.0 ? "EXPIRED_WORTHLESS" : "EXPIRED_ITM";
        return build(candidate, lastDate, reason,
                entryCredit, intrinsic, width, spot, breeched, stopMultiplier, now);
    }

    private BacktestEntryOutcomeEntity build(
            BacktestEntryCandidateEntity c,
            LocalDate exitDate, String exitReason,
            double entryCredit, double exitDebit, double width,
            Double exitSpot, boolean breeched, double stopMultiplier,
            LocalDateTime now) {

        double pnl    = entryCredit - exitDebit;
        double pnlPct = width > 0 ? pnl / width : 0.0;
        int daysHeld  = (int) ChronoUnit.DAYS.between(c.getReplayDate(), exitDate);

        return BacktestEntryOutcomeEntity.builder()
                .candidateId(c.getId())
                .expiration(c.getExpiration())
                .symbol(c.getSymbol())
                .side(c.getSide())
                .entryDate(c.getReplayDate())
                .exitDate(exitDate)
                .exitReason(exitReason)
                .entryCredit(entryCredit)
                .exitDebit(exitDebit)
                .pnl(pnl)
                .pnlPct(pnlPct)
                .daysHeld(daysHeld)
                .exitSpot(exitSpot)
                .shortStrikeBreeched(breeched)
                .stopMultiplier(stopMultiplier)
                .outcomeVersion(OUTCOME_VERSION)
                .paramsVersion(PARAMS_VERSION)
                .createdAt(now)
                .build();
    }

    // ─────────────────────────────────────────────────────────────────────────

    private static double intrinsic(String type, double shortStrike, double longStrike,
                                    double width, double spot) {
        double raw = "P".equals(type)
                ? Math.max(0.0, shortStrike - spot) - Math.max(0.0, longStrike - spot)
                : Math.max(0.0, spot - shortStrike) - Math.max(0.0, spot - longStrike);
        return Math.min(width, Math.max(0.0, raw));
    }

    private static Map<LocalDate, Map<String, Map<Double, Double>>> buildMidIndex(
            List<OptionChainSnapshotEntity> snapshots) {
        Map<LocalDate, Map<String, Map<Double, Double>>> index = new HashMap<>();
        for (OptionChainSnapshotEntity s : snapshots) {
            if (s.getMid() == null || s.getStrike() == null) continue;
            index.computeIfAbsent(s.getSnapshotDate(), k -> new HashMap<>())
                 .computeIfAbsent(s.getOptionType(),   k -> new HashMap<>())
                 .put(s.getStrike(), s.getMid());
        }
        return index;
    }

    private static Double getMid(Map<LocalDate, Map<String, Map<Double, Double>>> index,
                                  LocalDate date, String optionType, double strike) {
        Map<String, Map<Double, Double>> byType = index.get(date);
        if (byType == null) return null;
        Map<Double, Double> byStrike = byType.get(optionType);
        if (byStrike == null) return null;
        return byStrike.get(strike);
    }
}
