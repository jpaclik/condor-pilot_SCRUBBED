package com.jep.condors.candidate.watch;

import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

import org.springframework.stereotype.Service;

import com.jep.condors.analytics.shadow.ShadowTradeSeederService;
import com.jep.condors.gex.open.UiSpreadCandidateRow;
import com.jep.condors.gex.search.WatchlistPositionFilter;
import com.jep.condors.preferences.PrefKeys;
import com.jep.condors.preferences.UserPreferencesService;
import com.jep.tw.shared.data.AccountContext;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Service
@Slf4j
@RequiredArgsConstructor
public class ExceptionalCandidateWatcher {

    private final AlertLatch alertLatch;
    private final ShadowTradeSeederService shadowTradeSeederService;
    private final UserPreferencesService prefsService;
    private final WatchlistPositionFilter watchlistPositionFilter;

    private enum BlockReason {
        BELOW_SHADOW_THRESHOLD,
        INSUFFICIENT_PERSISTENCE
    }

    private final ConcurrentMap<String, SeenCandidate> seen = new ConcurrentHashMap<>();

    public List<ExceptionalCandidate> evaluate(List<UiSpreadCandidateRow> rows, AccountContext ctx, Instant runAt) {

        Instant now = runAt;
        List<ExceptionalCandidate> exceptional = new ArrayList<>();

        // Load existing positions for this account so we can suppress alerts for symbols already held.
        // For LIVE this queries the Tastytrade API (with DB fallback); for PAPER/bots it uses the DB.
        Map<String, Map<String, Set<String>>> existingPositions =
                watchlistPositionFilter.loadExistingPositions(ctx);

        long userId = ctx.userId();
        double shadowThreshold    = prefsService.getDouble(userId, PrefKeys.SHADOW_THRESHOLD,       0.60);
        double excellentThreshold = prefsService.getDouble(userId, PrefKeys.EXCELLENT_THRESHOLD,    0.65);
        int    strongPersistence  = prefsService.getInt   (userId, PrefKeys.STRONG_PERSISTENCE,     3);
        double fdMinOtmPct        = prefsService.getDouble(userId, PrefKeys.FD_MIN_OTM_PCT,         5.0);
        double fdNoGexMinOtmPct   = prefsService.getDouble(userId, PrefKeys.FD_NO_GEX_MIN_OTM_PCT,  6.0);
        double fdMaxShortDeltaAbs = prefsService.getDouble(userId, PrefKeys.FD_MAX_SHORT_DELTA_ABS, 0.30);

        int evaluated = 0;
        int shadowSeeded = 0;
        int fdSuppressed = 0;

        EnumMap<BlockReason, Integer> blockCounts = new EnumMap<>(BlockReason.class);

        for (UiSpreadCandidateRow row : rows) {
            evaluated++;

            /*
             * DEBIT candidates are excluded from shadow-seeding AND alerting until the
             * debit score is validated/normalized. Besides being unvalidated, a
             * "*_DEBIT_VERTICAL" positionType overflows shadow_trade.strategy (length 16)
             * and would abort the whole scheduler run. Debits remain visible in search.
             */
            if (isDebitRow(row)) {
                continue;
            }

            /*
             * BELOW SHADOW THRESHOLD → ignore entirely
             */
            Double score = row.getBlendedScore();

            if (score == null || score < shadowThreshold) {

                alertLatch.reset(new AlertKey(
                        row.getSymbol(),
                        row.getPositionType()
                ));

                blockCounts.merge(
                        BlockReason.BELOW_SHADOW_THRESHOLD,
                        1,
                        Integer::sum
                );
                continue;
            }

            String key = key(row);
            SeenCandidate state = seen.computeIfAbsent(
                    key,
                    k -> new SeenCandidate(now)
            );

            // Only count each watcher run once regardless of how many spread variants
            // the search returns for the same symbol/strategy key.
            state.incrementIfNewRun(now);

            int dte = row.getDte() == null ? 999 : row.getDte();
            int required = requiredPersistence(dte, strongPersistence);

            if (state.count < required) {
                blockCounts.merge(
                        BlockReason.INSUFFICIENT_PERSISTENCE,
                        1,
                        Integer::sum
                );
                continue;
            }

            boolean alertEligible = score >= excellentThreshold;
            boolean shadowEligible = score >= shadowThreshold;
            
            /*
             * SHADOW SEEDING (lower threshold)
             */
            if (shadowEligible) {

                shadowTradeSeederService.seedFromAlert(row);

                shadowSeeded++;

                if (!alertEligible) {
                    log.debug(
                            "SHADOW_ONLY symbol={} strategy={} score={} persistence={}/{} dte={}",
                            row.getSymbol(),
                            row.getPositionType(),
                            fmt(score),
                            state.count,
                            required,
                            dte
                    );
                }
            }

            /*
             * ALERTING (strict threshold) — gated by FastDefense compatibility
             */
            if (alertEligible && !isFastDefenseCompatible(row, fdMinOtmPct, fdNoGexMinOtmPct, fdMaxShortDeltaAbs)) {
                fdSuppressed++;
                log.debug(
                        "ALERT_SUPPRESSED_FD symbol={} strategy={} score={} persistence={}/{} dte={}",
                        row.getSymbol(),
                        row.getPositionType(),
                        fmt(score),
                        state.count,
                        required,
                        dte
                );
            }

            if (alertEligible && isFastDefenseCompatible(row, fdMinOtmPct, fdNoGexMinOtmPct, fdMaxShortDeltaAbs)) {

                // Suppress alert if this account already holds the same symbol+side.
                String candidateSide = WatchlistPositionFilter.normalizeSide(row.getPositionType());
                Map<String, Set<String>> bySide = existingPositions.get(row.getSymbol());
                if (bySide != null && (bySide.containsKey(candidateSide) || bySide.containsKey("UNKNOWN"))) {
                    log.debug("ALERT_SUPPRESSED_OWNED symbol={} strategy={} account={}",
                            row.getSymbol(), row.getPositionType(), ctx.isPaperMoney() ? "PAPER" : "LIVE");
                    continue;
                }

                double confidenceBoost =
                        state.count >= strongPersistence ? 1.15 : 1.0;

                String posType = row.getPositionType() == null ? "" : row.getPositionType().toLowerCase();
                String strikes = posType.contains("put")  ? row.getPutStrikes()
                               : posType.contains("call") ? row.getCallStrikes()
                               : null;

                ExceptionalCandidate ec =
                        new ExceptionalCandidate(
                                row.getSymbol(),
                                row.getPositionType(),
                                score * confidenceBoost,
                                score,
                                state.count,
                                required,
                                dte,
                                state.firstSeen,
                                state.lastSeen,
                                row.getEntryCandidateSnapshotId(),
                                strikes
                        );

                exceptional.add(ec);

                log.info(
                        "EXCELLENT_CANDIDATE symbol={} strategy={} score={} persistence={}/{} dte={}",
                        ec.symbol(),
                        ec.strategy(),
                        fmt(score),
                        state.count,
                        required,
                        dte
                );
            }
        }

        log.info(
                "EXCEPTIONAL_WATCHER_BLOCK_COUNTS {}",
                blockCounts
        );

        log.info(
                "EXCEPTIONAL_WATCHER_SUMMARY evaluated={} exceptional={} shadowSeeded={} fdSuppressed={}",
                evaluated,
                exceptional.size(),
                shadowSeeded,
                fdSuppressed
        );

        return exceptional;
    }

    // =====================================================
    // FastDefense-compatible EXCELLENT
    // =====================================================

    private boolean isFastDefenseCompatible(
            UiSpreadCandidateRow row,
            double fdMinOtmPct,
            double fdNoGexMinOtmPct,
            double fdMaxShortDeltaAbs
    ) {
        double spot = row.getCurrentPrice() == null ? 0.0 : row.getCurrentPrice();
        if (spot <= 0.0) {
            log.warn("FD_COMPAT_NULL_PRICE symbol={} strategy={}", row.getSymbol(), row.getPositionType());
            return false;
        }

        String positionType = row.getPositionType() == null ? "" : row.getPositionType().toLowerCase();

        boolean isPutSpread = positionType.contains("put");
        boolean isCallSpread = positionType.contains("call");

        if (!isPutSpread && !isCallSpread) {
            log.warn("FD_COMPAT_UNKNOWN_STRATEGY symbol={} strategy={}", row.getSymbol(), row.getPositionType());
            return false;
        }

        Double shortStrike = isPutSpread
                ? parseShortStrike(row.getPutStrikes())
                : parseShortStrike(row.getCallStrikes());

        if (shortStrike == null) {
            log.warn("FD_COMPAT_NULL_STRIKE symbol={} strategy={} strikes={}",
                    row.getSymbol(), row.getPositionType(),
                    isPutSpread ? row.getPutStrikes() : row.getCallStrikes());
            return false;
        }

        double otmPct = calcOtmPct(spot, shortStrike, isCallSpread);
        if (otmPct < fdMinOtmPct) {
            return false;
        }

        Double shortDelta = isPutSpread
                ? parseFirstGreek(row.getPutGreeks())
                : parseFirstGreek(row.getCallGreeks());

        if (shortDelta == null) {
            log.warn("FD_COMPAT_NULL_DELTA symbol={} strategy={} greeks={}",
                    row.getSymbol(), row.getPositionType(),
                    isPutSpread ? row.getPutGreeks() : row.getCallGreeks());
            return false;
        }

        if (Math.abs(shortDelta) > fdMaxShortDeltaAbs) {
            return false;
        }

        Double wall = row.getGexWall();

        boolean strongStructure = wall != null && wall >= 0.75;
        if (!strongStructure && otmPct < fdNoGexMinOtmPct) {
            return false;
        }

        return true;
    }

    private double calcOtmPct(double spot, double shortStrike, boolean isCall) {
        double distance = isCall
                ? (shortStrike - spot)
                : (spot - shortStrike);
        return (distance / spot) * 100.0;
    }

    private Double parseShortStrike(String strikes) {
        if (strikes == null || strikes.isBlank()) {
            return null;
        }
        int slash = strikes.indexOf('/');
        if (slash <= 0) {
            return null;
        }
        try {
            return Double.parseDouble(strikes.substring(0, slash).trim());
        } catch (Exception e) {
            return null;
        }
    }

    private Double parseFirstGreek(String greeks) {
        if (greeks == null || greeks.isBlank()) {
            return null;
        }
        int slash = greeks.indexOf('/');
        String first = slash >= 0 ? greeks.substring(0, slash) : greeks;
        first = first.replaceAll("[^0-9\\-\\.]", "").trim();
        try {
            return Double.parseDouble(first);
        } catch (Exception e) {
            return null;
        }
    }

    private String key(UiSpreadCandidateRow row) {
        return row.getSymbol() + "|" + row.getPositionType();
    }

    /** Debit rows carry positionType "Put debit"/"Call debit" (set by UiRowAssembler). */
    private static boolean isDebitRow(UiSpreadCandidateRow row) {
        return row.getPositionType() != null
                && row.getPositionType().toLowerCase().contains("debit");
    }

    private String fmt(double v) {
        return String.format("%.3f", v);
    }

    private int requiredPersistence(int dte, int strongPersistence) {
        // ECON window sweet-spot: fresh entries near the top of the window (max DTE = 45)
        // need less confirmation because time value is highest and there is the most room.
        if (dte >= 44 && dte <= 45) {
            return 1;
        }
        if (dte >= 42 && dte <= 45) {
            return 2;
        }
        // GEX window (calendar-based: Wed after monthly expiry through following Tue)
        // and all other cases: full persistence required.
        return strongPersistence;
    }

    public record SeenSnapshot(int count, long firstSeenEpochSec, long lastSeenEpochSec) {}

    public Map<String, SeenSnapshot> getSeenSnapshot() {
        Map<String, SeenSnapshot> result = new HashMap<>();
        seen.forEach((key, sc) -> result.put(key, new SeenSnapshot(
                sc.count,
                sc.firstSeen.getEpochSecond(),
                sc.lastSeen.getEpochSecond()
        )));
        return result;
    }

    private static class SeenCandidate {
        private static final ZoneId ET = ZoneId.of("America/New_York");

        private int count = 0;
        private Instant firstSeen;
        private Instant lastSeen;
        private Instant lastRunInstant;

        SeenCandidate(Instant now) {
            this.firstSeen = now;
            this.lastSeen = now;
        }

        void incrementIfNewRun(Instant runInstant) {
            if (lastRunInstant != null && !sameEtDay(runInstant, lastRunInstant)) {
                count = 0;
                firstSeen = runInstant;
            }
            if (!runInstant.equals(lastRunInstant)) {
                count++;
                lastRunInstant = runInstant;
            }
            lastSeen = runInstant;
        }

        private static boolean sameEtDay(Instant a, Instant b) {
            return a.atZone(ET).toLocalDate().equals(b.atZone(ET).toLocalDate());
        }
    }
}
