package com.jep.condors.gex.maintain;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.jep.condors.analytics.snapshot.EntryCandidateSnapshotRepository;
import com.jep.condors.data.ScoredSpread;
import com.jep.condors.data.expertpanel.ExpertActivitySummary;
import com.jep.condors.data.expertpanel.ExpertPanelRepository;
import com.jep.condors.gex.data.GexBias;
import com.jep.condors.gex.data.GexProfileSnapshotEntity;
import com.jep.condors.gex.data.GexProfileSnapshotRepository;
import com.jep.condors.gex.data.GexSnapshotMapper;
import com.jep.condors.gex.defence.EdgeLossSeverity;
import com.jep.condors.gex.defence.IronCondorMonitorResponse;
import com.jep.condors.gex.defence.IronCondorMonitorResponseRepository;
import com.jep.condors.gex.profile.GexProfileResponse;
import com.jep.condors.gex.profile.GexProfileService;
import com.jep.condors.orders.CloseOptions;
import com.jep.condors.indicators.UnderlyingTechnicalService;
import com.jep.condors.indicators.UnderlyingTechnicalService.TechnicalIndicators;
import com.jep.tw.shared.service.tasty.CreateOrder;
import com.jep.tw.shared.service.tasty.OrderType;
import com.jep.tw.shared.service.tasty.orders.request.Leg;
import com.jep.tw.shared.service.tasty.orders.request.Order;
import com.jep.tw.shared.service.tasty.orders.response.OrderWithData;
import com.jep.tw.shared.service.tradier.marketdata.OptionParameters;
import com.jep.tw.shared.service.tradier.trading.OccSymbolHelper;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * OPTION B: This service is NOT a second decision engine.
 *
 * Authoritative decision text is produced upstream (IronCondorMonitor + applyStrategicDefense)
 * and arrives on IronCondorMonitorResponse.spreadDecisionPut/Call.
 *
 * This service:
 *  - snapshots current GEX profile + renders chart
 *  - loads previous GEX snapshot (same-day only) for telemetry/trend context
 *  - validates ROLL feasibility via DryRun (credit check)
 *  - annotates/escalates decision text when roll isn't feasible
 *
 * Supports:
 *  - PUT-only verticals
 *  - CALL-only verticals
 *  - full iron condors (both sides)
 */
@Service
@Slf4j
@RequiredArgsConstructor
public class MonitorGexPositions {

    private static final ZoneId ET = ZoneId.of("America/New_York");
    private static final LocalTime MONITOR_MARKET_START = LocalTime.of(9, 30);
    private static final LocalTime MONITOR_MARKET_END   = LocalTime.of(16, 0);
    private static final float MIN_ROLL_CREDIT = 0.10f;

    private static final int PANEL_LOOKBACK_DAYS = 3;

    private final GexProfileService gexProfileService;
    private final GexProfileSnapshotRepository gexProfileSnapshotRepository;
    private final GexChartSnapshotService gexChartSnapshotService;
    private final UnderlyingTechnicalService technicals;
    private final CreateOrder createOrder;
    private final ExpertPanelRepository expertPanelRepo;
    private final EntryCandidateSnapshotRepository snapshotRepo;
    private final IronCondorMonitorResponseRepository monitorRepo;

    private static final String STRUCTURAL_DRIFT_MARKER = "_STRUCTURAL_DRIFT";

    @Transactional
    public void monitorPositions(List<IronCondorMonitorResponse> icmResponseList) {

        LocalTime etNow = ZonedDateTime.now(ET).toLocalTime();
        if (etNow.isBefore(MONITOR_MARKET_START) || etNow.isAfter(MONITOR_MARKET_END)) {
            log.debug("SLOW_MONITOR skipped — outside market hours (ET={})", etNow);
            return;
        }

        if (icmResponseList == null || icmResponseList.isEmpty()) {
            log.debug("MonitorGexPositions: no positions to monitor.");
            return;
        }

        log.debug("MonitorGexPositions telemetry + roll feasibility:");

        // Pre-load expert panel activity once per unique expiration in this batch.
        Map<String, ExpertActivitySummary> expertActivity = new HashMap<>();
        Set<String> loadedExps = new HashSet<>();
        for (IronCondorMonitorResponse r : icmResponseList) {
            if (r != null && r.getExpDate() != null && !r.getExpDate().isBlank()
                    && loadedExps.add(r.getExpDate())) {
                expertActivity.putAll(expertPanelRepo.loadRecentActivity(r.getExpDate(), PANEL_LOOKBACK_DAYS));
            }
        }

        // Per-run cache; your technical indicators call is somewhat expensive.
        Map<String, TechnicalIndicators> tiCache = new HashMap<>();

        for (IronCondorMonitorResponse resp : icmResponseList) {
            if (resp == null) {
                continue;
            }
            if (resp.getUnderlyingSymbol() == null || resp.getUnderlyingSymbol().isBlank()) {
                continue;
            }
            if (resp.getExpDate() == null || resp.getExpDate().isBlank()) {
                continue;
            }

            final String sym = resp.getUnderlyingSymbol();
            final String exp = resp.getExpDate();

            // =========================
            // 1) Snapshot current GEX
            // =========================
            GexProfileResponse currentGexProfile = gexProfileService.generateGexProfile(sym, exp);

            GexProfileSnapshotEntity currentGexEntity = GexSnapshotMapper.toEntity(currentGexProfile);
            currentGexEntity.setCapturedAt(Instant.now());
            gexProfileSnapshotRepository.save(currentGexEntity);

            // Render/persist the GEX chart
            gexChartSnapshotService.capture(resp, currentGexProfile);

            // =========================
            // 1b) GEX-adjusted profit target
            // Re-evaluate hitTargetProfit using the current GEX regime.
            // BULLISH (pinning) → lower threshold 10% (exit sooner).
            // NEUTRAL (low magnitude) → raise threshold 10% (hold longer).
            // BEARISH → baseline unchanged.
            // =========================
            if (currentGexProfile != null && currentGexProfile.getRows() != null) {
                double signedTotalGex = currentGexProfile.getRows().stream()
                        .filter(s -> s != null && s.getGexSigned() != null)
                        .mapToDouble(ScoredSpread::getGexSigned)
                        .sum();
                GexBias currentBias = GexBias.fromSignedTotal(signedTotalGex);
                float adjustedTarget = CloseOptions.profitTargetForDte(resp.getDte(), currentBias);
                boolean hitsAdjusted = resp.getCurrentProfitPct() >= 100f * adjustedTarget;

                if (hitsAdjusted != resp.isHitTargetProfit()
                        && resp.getExitTrigger() != IronCondorMonitorResponse.ExitTrigger.DTE_GATE) {
                    log.info(
                        "GEX-ADJUSTED PROFIT TARGET {} posId={} profitPct={} adjustedTarget={} gexBias={} ({}→{})",
                        sym,
                        resp.getPositionId(),
                        String.format("%.1f", resp.getCurrentProfitPct()),
                        String.format("%.1f", 100f * adjustedTarget),
                        currentBias,
                        resp.isHitTargetProfit() ? "HIT" : "MISS",
                        hitsAdjusted ? "HIT" : "MISS"
                    );
                    resp.setHitTargetProfit(hitsAdjusted);
                    if (hitsAdjusted && resp.getProfitTargetTriggeredAt() == null) {
                        resp.setProfitTargetTriggeredAt(Instant.now());
                        resp.setProfitTargetMidAtTrigger(resp.getCurrentPositionValue());
                    }
                    if (!hitsAdjusted) {
                        resp.setExitTrigger(IronCondorMonitorResponse.ExitTrigger.NONE);
                        if (resp.isHasPutSpread())  resp.setSpreadDecisionPut(null);
                        if (resp.isHasCallSpread()) resp.setSpreadDecisionCall(null);
                    }
                }
            }

            // =========================
            // 2) Previous snapshot (same day only), but do NOT skip decisions if missing
            // =========================
            GexProfileResponse previousGexProfile = null;

            GexProfileSnapshotEntity previousGexEntity =
                    gexProfileSnapshotRepository
                            .findTopBySymbolAndExpDateAndCapturedAtBeforeOrderByCapturedAtDesc(
                                    sym,
                                    exp,
                                    currentGexEntity.getCapturedAt()
                            )
                            .orElse(null);

            if (previousGexEntity != null && isSameDay(currentGexEntity.getCapturedAt(), previousGexEntity.getCapturedAt())) {
                previousGexProfile = GexSnapshotMapper.toDto(previousGexEntity);
            } else if (previousGexEntity == null) {
                log.debug("No previous GEX snapshot for {} {}", sym, exp);
            } else {
                log.debug("Previous GEX snapshot is different day for {} {} (trend disabled)", sym, exp);
            }

            // =========================
            // 3) Pull authoritative decisions (Option B)
            // =========================
            String pAction = actionOrDefault(resp.getSpreadDecisionPut(), resp.isHasPutSpread());
            String cAction = actionOrDefault(resp.getSpreadDecisionCall(), resp.isHasCallSpread());

            // Terminal: profit target should never be rolled
            if (resp.isHitTargetProfit()) {
                if (resp.isHasPutSpread()) {
                    pAction = "PROFIT_TARGET";
                }
                if (resp.isHasCallSpread()) {
                    cAction = "PROFIT_TARGET";
                }
                writeBackDecisions(resp, pAction, cAction);

                log.info(String.format(
                        "SUMMARY %s %s → Put=%s Call=%s PnL=%.2f%% (profit target)",
                        sym, exp, pAction, cAction, resp.getCurrentProfitPct()
                ));
                continue;
            }

            // Terminal: edgeLost CRITICAL should not roll
            if (Boolean.TRUE.equals(resp.getEdgeLost()) && resp.getEdgeLossSeverity() == EdgeLossSeverity.CRITICAL) {
                if (resp.isHasPutSpread()) {
                    pAction = "CLOSE (EDGE_LOST)";
                }
                if (resp.isHasCallSpread()) {
                    cAction = "CLOSE (EDGE_LOST)";
                }
                writeBackDecisions(resp, pAction, cAction);

                log.warn(String.format(
                        "SUMMARY %s %s → Put=%s Call=%s PnL=%.2f%% (edgeLost CRITICAL)",
                        sym, exp, pAction, cAction, resp.getCurrentProfitPct()
                ));
                continue;
            }

            // =========================
            // 4) Technical indicators (telemetry only; cached per symbol per run)
            // =========================
            TechnicalIndicators ti = tiCache.get(sym);
            if (ti == null) {
                ti = technicals.getTechnicalIndicators(
                        sym,
                        LocalDate.now(ET).minusDays(300),
                        LocalDate.now(ET)
                );
                tiCache.put(sym, ti);
            }

            // =========================
            // 4b) Expert panel context (telemetry only — no decision impact)
            // =========================
            ExpertActivitySummary panel = expertActivity.get(sym);
            if (panel != null) {
                log.info("PANEL_CONTEXT {} exp={} traders={} puts={}@{}% calls={}@{}% fillAge={}",
                        sym, exp,
                        panel.traderCount(),
                        panel.putShortCount(),  formatOtm(panel.avgPutShortOtmPct()),
                        panel.callShortCount(), formatOtm(panel.avgCallShortOtmPct()),
                        formatFillAge(panel.mostRecentFillMs())
                );
            }

            // =========================
            // 5) Roll feasibility checks via DryRun (PUT/CALL independently)
            // =========================
            RollTargets pRollTargets = null;
            RollTargets cRollTargets = null;

            boolean putBreached = isPutBreached(resp);
            boolean callBreached = isCallBreached(resp);

            if (resp.isHasPutSpread() && startsWithRoll(pAction)) {
                RollTargets candidate = null;

                if (resp.getShortPutOption() != null && resp.getLongPutOption() != null) {
                    candidate = ComputeL1RollTargets.computeTargets(
                            resp.getShortPutOption().getStrike(),
                            resp.getLongPutOption().getStrike(),
                            false
                    );
                }

                if (dryRunRollAndLog(resp, false, candidate, "PUT")) {
                    pRollTargets = candidate;
                } else {
                    pAction = annotateRollFailure(pAction, resp.getPutRisk(), putBreached);
                }
            }

            if (resp.isHasCallSpread() && startsWithRoll(cAction)) {
                RollTargets candidate = null;

                if (resp.getShortCallOption() != null && resp.getLongCallOption() != null) {
                    candidate = ComputeL1RollTargets.computeTargets(
                            resp.getShortCallOption().getStrike(),
                            resp.getLongCallOption().getStrike(),
                            true
                    );
                }

                if (dryRunRollAndLog(resp, true, candidate, "CALL")) {
                    cRollTargets = candidate;
                } else {
                    cAction = annotateRollFailure(cAction, resp.getCallRisk(), callBreached);
                }
            }

            // =========================
            // 6) Write back and log summary
            // =========================
            writeBackDecisions(resp, pAction, cAction);

            // Optional telemetry line if previous snapshot exists (trend enabled)
            if (previousGexProfile != null) {
                log.debug(String.format(
                        "TELEMETRY %s %s | spot=%.2f | RSI=%.2f ADX=%.2f | totalRows=%d",
                        sym,
                        exp,
                        currentGexProfile.getCurrentPrice(),
                        ti.getRsi14(),
                        ti.getAdx14(),
                        currentGexProfile.getRows() == null ? 0 : currentGexProfile.getRows().size()
                ));
            }

            // T+2 early-deterioration warning: new positions going south fast
            if (resp.getPositionId() > 0 && resp.getCurrentProfitPct() < -15.0) {
                snapshotRepo.findFirstByPositionIdOrderByIdDesc((long) resp.getPositionId())
                        .filter(s -> s.getOpenedAt() != null)
                        .ifPresent(s -> {
                            long hoursOpen = ChronoUnit.HOURS.between(s.getOpenedAt(), Instant.now());
                            if (hoursOpen <= 48) {
                                log.warn("EARLY_DETERIORATION posId={} sym={} ageHrs={} profitPct={}",
                                        resp.getPositionId(), sym, hoursOpen,
                                        String.format("%.1f", resp.getCurrentProfitPct()));
                            }
                        });
            }

            log.info(String.format(
                    "SUMMARY %s %s → Put=%s%s Call=%s%s PnL=%.2f%% spot=%.2f breached(P/C)=%s/%s%s",
                    sym,
                    exp,
                    pAction,
                    formatRollTargets(pRollTargets),
                    cAction,
                    formatRollTargets(cRollTargets),
                    resp.getCurrentProfitPct(),
                    currentGexProfile.getCurrentPrice(),
                    putBreached,
                    callBreached,
                    formatPanelSnippet(panel)
            ));
        }

        // Audit persistence: the structural-drift escalation runs only on this slow path,
        // whose responses are otherwise never written to iron_condor_monitor_response (only
        // the fast monitor persists, and it does not compute drift). Persist the final
        // response for any escalated position so escalations are queryable/auditable.
        for (IronCondorMonitorResponse resp : icmResponseList) {
            if (wasStructuralDriftEscalated(resp)) {
                monitorRepo.save(resp);
                log.info("DRIFT_ESCALATION_PERSISTED posId={} sym={} severity={} reason={}",
                        resp.getPositionId(), resp.getUnderlyingSymbol(),
                        resp.getEdgeLossSeverity(), resp.getEdgeLossReason());
            }
        }
    }

    /** True when IronCondorMonitor's structural-drift escalation stamped this response's edge-loss reason. */
    static boolean wasStructuralDriftEscalated(IronCondorMonitorResponse resp) {
        return resp != null
                && resp.getEdgeLossReason() != null
                && resp.getEdgeLossReason().contains(STRUCTURAL_DRIFT_MARKER);
    }

    private static boolean startsWithRoll(String action) {
        if (action == null) {
            return false;
        }
        return action.toUpperCase().startsWith("ROLL");
    }

    private static String actionOrDefault(String decisionText, boolean hasSide) {
        if (!hasSide) {
            return "N/A";
        }
        if (decisionText == null || decisionText.isBlank()) {
            return "HOLD";
        }
        return decisionText;
    }

    private static void writeBackDecisions(IronCondorMonitorResponse resp, String pAction, String cAction) {
        resp.setSpreadDecisionPut(pAction);
        resp.setSpreadDecisionCall(cAction);
    }

    private static String annotateRollFailure(String action, IronCondorMonitorResponse.RiskLevel risk, boolean breached) {

        // If breached OR already DANGER and roll has no credit, close is the safest fallback.
        if (breached || (risk != null && risk.ordinal() >= IronCondorMonitorResponse.RiskLevel.DANGER.ordinal())) {
            return "CLOSE (ROLL_FAIL)";
        }

        // Otherwise preserve intent but annotate infeasible roll (useful to diagnose).
        if (action != null && action.toUpperCase().contains("FORCED")) {
            return "ROLL (FORCED, NO_CREDIT)";
        }
        return "ROLL (NO_CREDIT)";
    }

    private static boolean isPutBreached(IronCondorMonitorResponse resp) {
        if (resp == null || !resp.isHasPutSpread() || resp.getShortPutOption() == null) {
            return false;
        }
        double spot = resp.getCurrentUnderlyingPrice();
        double strike = resp.getShortPutOption().getStrike();
        return spot <= strike;
    }

    private static boolean isCallBreached(IronCondorMonitorResponse resp) {
        if (resp == null || !resp.isHasCallSpread() || resp.getShortCallOption() == null) {
            return false;
        }
        double spot = resp.getCurrentUnderlyingPrice();
        double strike = resp.getShortCallOption().getStrike();
        return spot >= strike;
    }

    private static String formatPanelSnippet(ExpertActivitySummary panel) {
        if (panel == null) return "";
        String puts  = panel.putShortCount()  > 0
                ? panel.putShortCount()  + "P@" + formatOtm(panel.avgPutShortOtmPct())  + "%"
                : "0P";
        String calls = panel.callShortCount() > 0
                ? panel.callShortCount() + "C@" + formatOtm(panel.avgCallShortOtmPct()) + "%"
                : "0C";
        return String.format(" panel=%d/%s/%s[%s]",
                panel.traderCount(), puts, calls, formatFillAge(panel.mostRecentFillMs()));
    }

    private static String formatOtm(Double pct) {
        return pct != null ? String.format("%.1f", pct) : "?";
    }

    private static String formatFillAge(long millis) {
        if (millis == 0) return "n/a";
        long ageMinutes = (System.currentTimeMillis() - millis) / 60_000;
        if (ageMinutes < 60)  return ageMinutes + "m";
        long hours = ageMinutes / 60;
        if (hours < 24)       return hours + "h";
        return (hours / 24) + "d";
    }

    private static boolean isSameDay(Instant a, Instant b) {
        if (a == null || b == null) {
            return false;
        }
        LocalDate d1 = a.atZone(ET).toLocalDate();
        LocalDate d2 = b.atZone(ET).toLocalDate();
        return d1.equals(d2);
    }

    private static String formatRollTargets(RollTargets targets) {
        if (targets == null) {
            return "";
        }
        return String.format(
                " | roll→ short=%.2f long=%.2f (width=%.2f)",
                targets.newShortStrike,
                targets.newLongStrike,
                targets.width
        );
    }

    private boolean dryRunRollAndLog(
            IronCondorMonitorResponse resp,
            boolean isCallSide,
            RollTargets targets,
            String sideLabel) {

        if (targets == null) {
            log.debug("    ✖ {} ROLL skipped: no targets", sideLabel);
            return false;
        }

        // Guard against missing legs (partial closes / broken spreads)
        if (isCallSide) {
            if (resp.getShortCallOption() == null || resp.getLongCallOption() == null) {
                log.debug("    ✖ {} ROLL skipped: missing call legs", sideLabel);
                return false;
            }
        } else {
            if (resp.getShortPutOption() == null || resp.getLongPutOption() == null) {
                log.debug("    ✖ {} ROLL skipped: missing put legs", sideLabel);
                return false;
            }
        }

        try {
            Order order = new Order();
            order.setOrderType("NetCredit");
            order.setPriceEffect("Credit");
            order.setTimeInForce("Day");

            List<Leg> legs = new ArrayList<>();
            double qty = 1.0;

            // ---- close existing legs ----
            if (isCallSide) {
                legs.add(buildLeg("BuyToClose", resp.getShortCallOption().getSymbol(), qty));
                legs.add(buildLeg("SellToClose", resp.getLongCallOption().getSymbol(), qty));
            } else {
                legs.add(buildLeg("BuyToClose", resp.getShortPutOption().getSymbol(), qty));
                legs.add(buildLeg("SellToClose", resp.getLongPutOption().getSymbol(), qty));
            }

            // ---- open new legs (rolled strikes) ----
            OptionParameters oParmsShort = new OptionParameters(
                    resp.getUnderlyingSymbol(),
                    resp.getExpDate(),
                    isCallSide ? "C" : "P",
                    targets.newShortStrike
            );
            String newShortSymbol = OccSymbolHelper.encodeOccSymbol(oParmsShort, 6);

            OptionParameters oParmsLong = new OptionParameters(
                    resp.getUnderlyingSymbol(),
                    resp.getExpDate(),
                    isCallSide ? "C" : "P",
                    targets.newLongStrike
            );
            String newLongSymbol = OccSymbolHelper.encodeOccSymbol(oParmsLong, 6);

            legs.add(buildLeg("SellToOpen", newShortSymbol, qty));
            legs.add(buildLeg("BuyToOpen", newLongSymbol, qty));

            order.setLegs(legs);

            OrderWithData preview = createOrder.createOrder(OrderType.DryRun, order);

            if (preview == null || preview.getOrder() == null) {
                log.debug("    ✖ {} ROLL DryRun returned no order", sideLabel);
                return false;
            }

            float credit = preview.getOrder().getDollarAmount();

            if (credit > MIN_ROLL_CREDIT) {
                log.debug(String.format(
                        "    ✔ %s ROLL validated → short=%.2f long=%.2f credit=%s",
                        sideLabel,
                        targets.newShortStrike,
                        targets.newLongStrike,
                        preview.getOrder().getFormattedDollarAmount()
                ));
                return true;
            }

            log.debug(String.format(
                    "    ✖ %s ROLL rejected → insufficient credit %s",
                    sideLabel,
                    preview.getOrder().getFormattedDollarAmount()
            ));
            return false;

        } catch (Exception e) {
            log.warn("    ✖ {} ROLL DryRun failed: {}", sideLabel, e.getMessage());
            return false;
        }
    }

    private static Leg buildLeg(String action, String symbol, double qty) {
        Leg leg = new Leg();
        leg.setAction(action);
        leg.setSymbol(symbol);
        leg.setQuantity(qty);
        return leg;
    }
}