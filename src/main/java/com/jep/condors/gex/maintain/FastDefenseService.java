package com.jep.condors.gex.maintain;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.jep.condors.bot.BotNameResolver;
import com.jep.condors.data.SpreadWithNumbers;
import com.jep.condors.gex.defence.CondorDefenseAnnotatedDecision;
import com.jep.condors.gex.defence.CondorDefenseDecision;
import com.jep.condors.gex.defence.CondorRiskSnapshot;
import com.jep.condors.gex.defence.DefensiveExecutionMode;
import com.jep.condors.gex.defence.EdgeLossSeverity;
import com.jep.condors.gex.defence.GexCondorDefenseAdvisor;
import com.jep.condors.gex.defence.IronCondorMonitorResponse;
import com.jep.condors.gex.defence.IronCondorMonitorResponse.RiskLevel;
import com.jep.condors.preferences.PrefKeys;
import com.jep.condors.preferences.UserPreferencesService;
import com.jep.tw.shared.data.AccountContext;
import com.jep.tw.shared.data.tradier.quotes.Quote;
import com.jep.tw.shared.service.tradier.marketdata.GetQuotes;

import lombok.AllArgsConstructor;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Service
@RequiredArgsConstructor
@Slf4j
public class FastDefenseService {

    private final UserPreferencesService prefsService;
    private final FastDefenseStateRepository stateRepo;
    private final GexCondorDefenseAdvisor defenseAdvisor;
    private final FastRollExecutor rollExecutor;
    private final FastCloseExecutor closeExecutor;
    private final ManageTextAlerts manageTextAlerts;
    private final ProfitTargetExecutionGuard profitTargetGuard;
    private final GetQuotes getQuotes;
    private final BotNameResolver botNameResolver;

    @Value("${app.vix-spike-defense.warn-threshold-pct:15.0}")
    private double vixWarnThresholdPct;

    @Value("${app.vix-spike-defense.danger-threshold-pct:30.0}")
    private double vixDangerThresholdPct;

    private static final Duration DANGER_COOLOFF          = Duration.ofMinutes(30);
    private static final long    EDGE_ACCEL_MIN_DWELL_MIN = 30;
 // === MARKET OPEN IMMUNITY ===
    private static final int MARKET_OPEN_HOUR = 9;
    private static final int MARKET_OPEN_MINUTE = 30;
    private static final int MARKET_OPEN_IMMUNITY_MINUTES = 20;

    private static final float STRIKE_ROLL_MIN_CREDIT = 0.10f;
    private static final int ROLL_FAIL_ESCALATION_THRESHOLD = 5;

    @AllArgsConstructor
    private static final class EffectiveRisk {
        final IronCondorMonitorResponse.RiskLevel call;
        final IronCondorMonitorResponse.RiskLevel put;
        final IronCondorMonitorResponse.RiskLevel overall;
        final boolean escalated;
        final boolean vixEscalated;
    }

    @Transactional
    public void handleFastDanger(
            IronCondorMonitorResponse resp,
            Duration timeUntilNextSlowRun,
            AccountContext ctx
    ) {
        if (resp.getPositionId() == 0) {
            log.debug("FAST_DEFENSE skipped — positionId not resolved for {} {}",
                    resp.getUnderlyingSymbol(), resp.getExpDate());
            return;
        }

    	FastDefenseConfig config = loadConfigFromPrefs(ctx);

		boolean hitProfitTarget = resp.isHitTargetProfit();

		FastDefenseState state = stateRepo.findOrCreate(resp.getPositionId());
		Instant now = Instant.now();

		EffectiveRisk effectiveRisk = computeEffectiveRisk(resp, state, now);

		// persist state even if we return
		stateRepo.save(resp.getPositionId(), state, ctx.userId());

		boolean putDanger = effectiveRisk.put == IronCondorMonitorResponse.RiskLevel.DANGER;
		boolean callDanger = effectiveRisk.call == IronCondorMonitorResponse.RiskLevel.DANGER;
		if (!putDanger && !callDanger && !hitProfitTarget) {
		    return;
		}

        // Get hold/roll/close decision
		CondorRiskSnapshot snapshot = CondorRiskSnapshot.from(resp);

		if (effectiveRisk.escalated) {
		    snapshot = snapshot.withRiskLevels(
		            effectiveRisk.call,
		            effectiveRisk.put,
		            effectiveRisk.overall
		    );
		    if (effectiveRisk.vixEscalated) {
		        log.warn("VIX→DANGER ESCALATION posId={}", resp.getPositionId());
		    } else {
		        log.warn("WARN→DANGER ESCALATION posId={} warnMinutes={}",
		                resp.getPositionId(), state.minutesInWarnWindow(now));
		    }
		}

		CondorDefenseAnnotatedDecision annotatedDecision = defenseAdvisor.evaluate(snapshot);
        CondorDefenseDecision decision = annotatedDecision.getDecisionEnum();

        // In paper mode rolls cannot be executed — auto-close the challenged side instead
        if (ctx.isPaperMoney() && isRollDecision(decision)) {
            CondorDefenseDecision closeDecision = toCloseDecision(decision);
            log.info("PAPER MODE ROLL→CLOSE posId={} symbol={} ({}→{})",
                    resp.getPositionId(), resp.getUnderlyingSymbol(), decision, closeDecision);
            decision = closeDecision;
        }

        applyAdvisorDecisionToResponse(resp, decision);

        boolean profitTargetClose =
                hitProfitTarget &&
                (decision == CondorDefenseDecision.CLOSE_PUT
                 || decision == CondorDefenseDecision.CLOSE_CALL
                 || decision == CondorDefenseDecision.CLOSE_BOTH);

        // Decide execution mode
        DefensiveExecutionMode executionMode =
                profitTargetClose
                        ? DefensiveExecutionMode.PASSIVE_LIMIT   // or AGGRESSIVE_LIMIT if you want faster fills
                        : executionModeFor(resp.getEdgeLossSeverity(), resp.getEdgeLost());
        
        executionMode =
                profitTargetGuard.adjustExecutionMode(
                        resp,
                        executionMode,
                        now
                );

		boolean advisorWantsAction = decision != CondorDefenseDecision.HOLD;
		boolean profitExecutionEscalated =
		        profitTargetClose &&
		        executionMode != DefensiveExecutionMode.PASSIVE_LIMIT;

		// Promote MONITOR → PASSIVE_LIMIT if advisor wants action
		if (advisorWantsAction && executionMode == DefensiveExecutionMode.MONITOR) {
			executionMode = DefensiveExecutionMode.PASSIVE_LIMIT;
		}
		
		// === MARKET OPEN IMMUNITY GATE ===
		// Suppress fast roll/close during first ~20 minutes after open,
		// unless profit target or extreme risk.
		boolean inImmunity = isWithinMarketOpenImmunity(now);
		boolean extremeRisk = isExtremeRisk(resp);

		if (!profitTargetClose
		        && advisorWantsAction
		        && inImmunity
		        && !extremeRisk) {

		    log.info(
		        "FAST DEFENSE IMMUNITY active — action suppressed posId={} decision={}",
		        resp.getPositionId(),
		        decision
		    );
		    return;
		}

		if (inImmunity && extremeRisk) {
		    log.warn(
		        "FAST DEFENSE IMMUNITY OVERRIDDEN by EXTREME RISK posId={} decision={} riskPct={} deltaPut={} deltaCall={}",
		        resp.getPositionId(),
		        decision,
		        resp.getRiskPctOfOpeningCredit(),
		        resp.getDeltaPut(),
		        resp.getDeltaCall()
		    );
		}

		// Only block when truly monitor-only
		if (executionMode == DefensiveExecutionMode.MONITOR && !advisorWantsAction) {
			return;
		}
       
        if (profitTargetClose) {
            log.warn(
                "FAST DEFENSE PROFIT TARGET EXECUTION {} posId={} mode={} dte={} remainingValuePerShare={}",
                decision,
                resp.getPositionId(),
                executionMode,
                resp.getDte(),
                resp.getCurrentPositionValue()
            );
        }
        
        // Classify roll mode once — used in alert, gate, and executor
        boolean isRollDecision = decision == CondorDefenseDecision.ROLL_PUT
                || decision == CondorDefenseDecision.ROLL_CALL
                || decision == CondorDefenseDecision.ROLL_BOTH;
        RollMode rollMode = isRollDecision
                ? classifyRollMode(decision, resp)
                : RollMode.STRIKE_ONLY;
        String targetExpDate = rollMode != RollMode.STRIKE_ONLY ? resp.getNextExpDate() : null;

        // Conditionally send text alert
        if (decision != CondorDefenseDecision.HOLD) {
            String alertText = isRollDecision
                    ? enrichRollAlert(annotatedDecision.getDescription(), decision, resp, rollMode)
                    : annotatedDecision.getDescription();
            String accountLabel = botNameResolver.accountLabel(ctx);
            manageTextAlerts.sendAlert(accountLabel + alertText, resp.getPositionId(), config, ctx.userId());
        }

        // If configured so no roll/close order sent - return
        if (!config.isAutoRollCloseEnabled()) {
            alertOnly(resp, "Auto-roll disabled");
            return;
        }

        // Gate date rolls behind autoDateRollEnabled
        if (isRollDecision && rollMode != RollMode.STRIKE_ONLY) {
            if (!config.isAutoDateRollEnabled()) {
                log.warn(
                    "DATE ROLL SUPPRESSED {} posId={} mode={} nextExp={} autoDateRollEnabled=false",
                    resp.getUnderlyingSymbol(),
                    resp.getPositionId(),
                    rollMode,
                    resp.getNextExpDate()
                );
                alertOnly(resp, "Date roll required but autoDateRollEnabled=false");
                return;
            }
        }

        // Check for any throttling
        if (timeUntilNextSlowRun.compareTo(config.getMinGapToSlowMonitor()) <= 0) {
            alertOnly(resp, "Slow monitor imminent");
            return;
        }

        if (state.inCooldown(now, config.getCooldown())
                && decision != CondorDefenseDecision.CLOSE_PUT
                && decision != CondorDefenseDecision.CLOSE_CALL
                && decision != CondorDefenseDecision.CLOSE_BOTH) {
            alertOnly(resp, "Cooldown active");
            return;
        }

        LocalDate today = now.atZone(java.time.ZoneId.of("America/New_York")).toLocalDate();
        if (state.exceededDailyCap(config.getMaxFastRollsPerDay(), today)
                && decision != CondorDefenseDecision.CLOSE_PUT
                && decision != CondorDefenseDecision.CLOSE_CALL
                && decision != CondorDefenseDecision.CLOSE_BOTH) {

        	alertOnly(resp, "Daily fast-roll cap reached (roll blocked)");
            return;
        }

        // Safety override: never HOLD deep-risk positions
        if (decision == CondorDefenseDecision.HOLD
                && effectiveRisk.overall == IronCondorMonitorResponse.RiskLevel.DANGER
                && resp.getRiskPctOfOpeningCredit() != null
                && resp.getRiskPctOfOpeningCredit() <= -2.0) {

            log.warn(
                "FAST DEFENSE OVERRIDE → forcing action for {} | riskPct={}",
                resp.getUnderlyingSymbol(),
                resp.getRiskPctOfOpeningCredit()
            );

            decision = resp.isHasPutSpread()
                    ? CondorDefenseDecision.ROLL_PUT
                    : resp.isHasCallSpread()
                        ? CondorDefenseDecision.ROLL_CALL
                        : CondorDefenseDecision.CLOSE_BOTH;
            applyAdvisorDecisionToResponse(resp, decision);
        }
        
        EdgeLossSeverity severity = resp.getEdgeLossSeverity();
        if (Boolean.TRUE.equals(resp.getEdgeLost())) {

            boolean allowRoll =
                    executionMode != DefensiveExecutionMode.MARKET;

            boolean allowClose =
                    executionMode != DefensiveExecutionMode.MONITOR;

            log.warn(
                "EDGE_LOSS_ACTION_GATE symbol={} posId={} severity={} edgeLost={} allowRoll={} allowClose={} deMode={}",
                resp.getUnderlyingSymbol(),
                resp.getPositionId(),
                resp.getEdgeLossSeverity(),
                resp.getEdgeLost(),
                allowRoll,
                allowClose,
                executionMode
            );
        }
        
        String spreadType =
                resp.isHasCallSpread() && resp.isHasPutSpread() ? "IRON_CONDOR" :
                resp.isHasCallSpread() ? "CALL_CREDIT" :
                resp.isHasPutSpread() ? "PUT_CREDIT" :
                "UNKNOWN";
        log.info(
        	    "DEFENSIVE {} posId={} severity={} mode={} spreadType={}",
        	    decision,
        	    resp.getPositionId(),
        	    resp.getEdgeLossSeverity(),
        	    executionMode,
        	    spreadType
        	);

        if (resp.isHasCallSpread() && resp.isHasPutSpread()) {
            // IC: both sides must be handled together
        	log.warn("Iron Condor seen but not handled...");
        }
        
        boolean success = false;
        boolean wasRoll = false;

        switch (decision) {
        case ROLL_PUT:
            success = resp.isHasPutSpread() && rollExecutor.rollPutSide(resp, executionMode, rollMode, targetExpDate, ctx);
            wasRoll = success;

            if (!success) {
                if (severity == EdgeLossSeverity.ACTIONABLE) {
                    log.warn(
                        "FAST DEFENSE ROLL_PUT failed under ACTIONABLE → attempting CLOSE_PUT {}",
                        resp.getUnderlyingSymbol()
                    );
                    success = closeExecutor.close(resp, executionMode, CondorDefenseDecision.CLOSE_PUT, ctx);
                    wasRoll = false;
                } else {
                    state.markFailedRollAttempt();
                    if (state.getFailedRollAttempts() >= ROLL_FAIL_ESCALATION_THRESHOLD) {
                        log.warn(
                            "ROLL_FAIL_ESCALATION CLOSE_PUT posId={} symbol={} attempts={} → roll unexecutable, closing",
                            resp.getPositionId(), resp.getUnderlyingSymbol(), state.getFailedRollAttempts()
                        );
                        success = closeExecutor.close(resp, executionMode, CondorDefenseDecision.CLOSE_PUT, ctx);
                        wasRoll = false;
                    }
                }
            }
            break;

        case ROLL_CALL:
            success = resp.isHasCallSpread() && rollExecutor.rollCallSide(resp, executionMode, rollMode, targetExpDate, ctx);
            wasRoll = success;

            if (!success) {
                if (severity == EdgeLossSeverity.ACTIONABLE) {
                    log.warn(
                        "FAST DEFENSE ROLL_CALL failed under ACTIONABLE → attempting CLOSE_CALL {}",
                        resp.getUnderlyingSymbol()
                    );
                    success = closeExecutor.close(resp, executionMode, CondorDefenseDecision.CLOSE_CALL, ctx);
                    wasRoll = false;
                } else {
                    state.markFailedRollAttempt();
                    if (state.getFailedRollAttempts() >= ROLL_FAIL_ESCALATION_THRESHOLD) {
                        log.warn(
                            "ROLL_FAIL_ESCALATION CLOSE_CALL posId={} symbol={} attempts={} → roll unexecutable, closing",
                            resp.getPositionId(), resp.getUnderlyingSymbol(), state.getFailedRollAttempts()
                        );
                        success = closeExecutor.close(resp, executionMode, CondorDefenseDecision.CLOSE_CALL, ctx);
                        wasRoll = false;
                    }
                }
            }
            break;

        case ROLL_BOTH:
            boolean putRolled = resp.isHasPutSpread() && rollExecutor.rollPutSide(resp, executionMode, rollMode, targetExpDate, ctx);
            boolean callRolled = resp.isHasCallSpread() && rollExecutor.rollCallSide(resp, executionMode, rollMode, targetExpDate, ctx);
            success = putRolled || callRolled;
            wasRoll = success;

            if (!success) {
                if (severity == EdgeLossSeverity.ACTIONABLE) {
                    log.warn(
                        "FAST DEFENSE ROLL_BOTH failed under ACTIONABLE → attempting CLOSE_BOTH {}",
                        resp.getUnderlyingSymbol()
                    );
                    success = closeExecutor.close(resp, executionMode, CondorDefenseDecision.CLOSE_BOTH, ctx);
                    wasRoll = false;
                } else {
                    state.markFailedRollAttempt();
                    if (state.getFailedRollAttempts() >= ROLL_FAIL_ESCALATION_THRESHOLD) {
                        log.warn(
                            "ROLL_FAIL_ESCALATION CLOSE_BOTH posId={} symbol={} attempts={} → roll unexecutable, closing",
                            resp.getPositionId(), resp.getUnderlyingSymbol(), state.getFailedRollAttempts()
                        );
                        success = closeExecutor.close(resp, executionMode, CondorDefenseDecision.CLOSE_BOTH, ctx);
                        wasRoll = false;
                    }
                }
            }
            break;

            case CLOSE_PUT:
            case CLOSE_CALL:
            case CLOSE_BOTH:
                success = closeExecutor.close(resp, executionMode, decision, ctx);
                break;

            case HOLD:
                log.debug("FAST DEFENSE HOLD {}", resp.getUnderlyingSymbol());
                return;
        }
        
        if (profitTargetClose && !success) {
            profitTargetGuard.recordFailedAttempt(resp, now);
        }

        if (success) {
        	if (profitTargetClose) {
        	    profitTargetGuard.reset(resp);
        	}

            state.resetFailedRollAttempts();

            if (wasRoll) {
                state.markRoll(now);
                log.warn("FAST DEFENSE AUTO-ROLL executed {}", resp.getUnderlyingSymbol());
            } else {
                state.markClose(now);
                if (profitExecutionEscalated) {
                	resp.setProfitTargetExecutionEscalated(true);
                }
                log.warn("FAST DEFENSE AUTO-CLOSE executed {}", resp.getUnderlyingSymbol());
            }
            stateRepo.save(resp.getPositionId(), state, ctx.userId());
        } else {
            alertOnly(resp, "Action attempt failed");
        }
    }

    public void sendPreMarketWarnAlert(IronCondorMonitorResponse resp, AccountContext ctx) {
        if (resp.getOverallRisk() != IronCondorMonitorResponse.RiskLevel.WARN) {
            return;
        }
        FastDefenseConfig config = loadConfigFromPrefs(ctx);
        String symbol = resp.getUnderlyingSymbol();
        boolean putWarn  = resp.getPutRisk()  == IronCondorMonitorResponse.RiskLevel.WARN;
        boolean callWarn = resp.getCallRisk() == IronCondorMonitorResponse.RiskLevel.WARN;
        String side = (putWarn && callWarn) ? "BOTH"
                    : putWarn               ? "PUT"
                    : callWarn              ? "CALL"
                    : "UNKNOWN";
        String accountLabel = botNameResolver.accountLabel(ctx);
        String message = String.format("%sPRE-MARKET WARN %s [%s side] — monitor at open", accountLabel, symbol, side);
        log.warn("PRE-MARKET WARN posId={} symbol={} side={}", resp.getPositionId(), symbol, side);
        manageTextAlerts.sendAlert(message, resp.getPositionId(), config, ctx.userId());
    }

	private void applyAdvisorDecisionToResponse(IronCondorMonitorResponse resp, CondorDefenseDecision decision) {
	    // default
	    if (resp.isHasPutSpread() && (resp.getSpreadDecisionPut() == null || resp.getSpreadDecisionPut().isBlank())) {
	        resp.setSpreadDecisionPut("HOLD");
	    }
	    if (resp.isHasCallSpread() && (resp.getSpreadDecisionCall() == null || resp.getSpreadDecisionCall().isBlank())) {
	        resp.setSpreadDecisionCall("HOLD");
	    }

	    switch (decision) {
	        case CLOSE_PUT:
	            if (resp.isHasPutSpread()) { resp.setSpreadDecisionPut("CLOSE"); }
	            break;
	        case CLOSE_CALL:
	            if (resp.isHasCallSpread()) { resp.setSpreadDecisionCall("CLOSE"); }
	            break;
	        case CLOSE_BOTH:
	            if (resp.isHasPutSpread()) { resp.setSpreadDecisionPut("CLOSE"); }
	            if (resp.isHasCallSpread()) { resp.setSpreadDecisionCall("CLOSE"); }
	            break;

	        case ROLL_PUT:
	            if (resp.isHasPutSpread()) { resp.setSpreadDecisionPut("ROLL"); }
	            break;
	        case ROLL_CALL:
	            if (resp.isHasCallSpread()) { resp.setSpreadDecisionCall("ROLL"); }
	            break;
	        case ROLL_BOTH:
	            if (resp.isHasPutSpread()) { resp.setSpreadDecisionPut("ROLL"); }
	            if (resp.isHasCallSpread()) { resp.setSpreadDecisionCall("ROLL"); }
	            break;

	        case HOLD:
	        default:
	            // leave as-is
	            break;
	    }
	}

    /**
     * Appends roll-specific context to the base decision description so the text alert
     * contains enough information to decide whether to let the system roll strikes,
     * override with a date roll, or take manual action.
     *
     * Example output:
     *   AAPL DANGER (P=DANGER C=OK, deepLoss=false, risk=145%) → ROLL_PUT
     *   DTE:12  P&L:-$124 (-145%)
     *   PUT: delta:-0.31  OTM:4.2%  → 480/475 $0.18cr
     *   ⚠ Low DTE — consider date roll
     */
    private String enrichRollAlert(
            String baseDescription,
            CondorDefenseDecision decision,
            IronCondorMonitorResponse resp,
            RollMode rollMode
    ) {
        StringBuilder sb = new StringBuilder(baseDescription);

        // --- Line 2: DTE + P&L ---
        double riskPct = resp.getRiskPctOfOpeningCredit() != null
                ? resp.getRiskPctOfOpeningCredit() * 100.0
                : 0.0;
        sb.append(String.format(
                "\nDTE:%d  P&L:$%.0f (%.0f%%)",
                resp.getDte(),
                resp.getCurrentProfitDollars(),
                riskPct
        ));

        String edgeReason = resp.getEdgeLossReason();
        if (edgeReason != null && !edgeReason.isBlank()) {
            sb.append("  edge:").append(edgeReason);
        }

        // --- Line 3+: per-side metrics and roll target ---
        boolean rollPut  = decision == CondorDefenseDecision.ROLL_PUT
                        || decision == CondorDefenseDecision.ROLL_BOTH;
        boolean rollCall = decision == CondorDefenseDecision.ROLL_CALL
                        || decision == CondorDefenseDecision.ROLL_BOTH;

        if (rollPut) {
            sb.append(String.format(
                    "\nPUT: delta:%.2f  OTM:%.1f%%",
                    resp.getDeltaPut(),
                    resp.getOtmPercentPut()
            ));
            SpreadWithNumbers target = resp.getRollToPutSpread();
            if (target != null && target.getSpread() != null) {
                sb.append(String.format(
                        "  → %s/%s $%.2fcr",
                        fmtStrike(target.getSpread().getFirst().getStrike()),
                        fmtStrike(target.getSpread().getSecond().getStrike()),
                        target.getSpreadFee()
                ));
            } else {
                sb.append("  → no ranked target (L1 fallback)");
            }
        }

        if (rollCall) {
            sb.append(String.format(
                    "\nCALL: delta:%.2f  OTM:%.1f%%",
                    resp.getDeltaCall(),
                    resp.getOtmPercentCall()
            ));
            SpreadWithNumbers target = resp.getRollToCallSpread();
            if (target != null && target.getSpread() != null) {
                sb.append(String.format(
                        "  → %s/%s $%.2fcr",
                        fmtStrike(target.getSpread().getFirst().getStrike()),
                        fmtStrike(target.getSpread().getSecond().getStrike()),
                        target.getSpreadFee()
                ));
            } else {
                sb.append("  → no ranked target (L1 fallback)");
            }
        }

        // --- Last line: roll-mode advisory ---
        if (rollMode == RollMode.STRIKE_AND_DATE) {
            sb.append(String.format(
                    "\n⚠ DTE:%d — STRIKE_AND_DATE recommended → %s",
                    resp.getDte(),
                    resp.getNextExpDate() != null ? resp.getNextExpDate() : "no next exp found"
            ));
        } else if (rollMode == RollMode.DATE_ONLY) {
            sb.append(String.format(
                    "\n⚠ DTE:%d — DATE_ONLY recommended → %s (strike-roll credit too thin)",
                    resp.getDte(),
                    resp.getNextExpDate() != null ? resp.getNextExpDate() : "no next exp found"
            ));
        }

        return sb.toString();
    }

    /**
     * Determines how to roll based on DTE and available strike-roll credit.
     *
     * STRIKE_AND_DATE — DTE ≤ 7 and a next expiration is available.
     *                   Gamma risk is acute; a pure strike roll within the same
     *                   expiration doesn't buy enough time.
     *
     * DATE_ONLY       — DTE 8–13 and the best strike-roll candidate doesn't
     *                   collect enough credit (< MIN). Rolling dates at the same
     *                   strikes is the better option.
     *
     * STRIKE_ONLY     — Everything else; current behavior, no date change.
     */
    private RollMode classifyRollMode(CondorDefenseDecision decision, IronCondorMonitorResponse resp) {

        int dte = resp.getDte();
        String nextExp = resp.getNextExpDate();

        if (dte <= 7 && nextExp != null) {
            return RollMode.STRIKE_AND_DATE;
        }

        if (dte <= 13 && nextExp != null) {
            float credit = bestStrikeRollCredit(decision, resp);
            if (credit < STRIKE_ROLL_MIN_CREDIT) {
                return RollMode.DATE_ONLY;
            }
        }

        return RollMode.STRIKE_ONLY;
    }

    private float bestStrikeRollCredit(CondorDefenseDecision decision, IronCondorMonitorResponse resp) {
        float putCredit  = 0f;
        float callCredit = 0f;

        if ((decision == CondorDefenseDecision.ROLL_PUT || decision == CondorDefenseDecision.ROLL_BOTH)
                && resp.getRollToPutSpread() != null) {
            putCredit = resp.getRollToPutSpread().getSpreadFee();
        }
        if ((decision == CondorDefenseDecision.ROLL_CALL || decision == CondorDefenseDecision.ROLL_BOTH)
                && resp.getRollToCallSpread() != null) {
            callCredit = resp.getRollToCallSpread().getSpreadFee();
        }

        // For ROLL_BOTH: require BOTH sides to clear the minimum; if either fails, date roll is better
        if (decision == CondorDefenseDecision.ROLL_BOTH) {
            return Math.min(putCredit, callCredit);
        }
        return Math.max(putCredit, callCredit);
    }

    /**
     * If VIX has spiked intraday, upgrade effective risk so positions get
     * reviewed/acted on even when delta and OTM% thresholds haven't been breached.
     *
     * VIX +15% → floor all sides at WARN (starts persistence timer)
     * VIX +30% → floor all sides at DANGER (immediate action)
     */
    private EffectiveRisk applyVixSpikeUpgrade(EffectiveRisk base, int positionId) {
        double changePct = fetchVixChangePct();
        if (changePct < vixWarnThresholdPct) {
            return base;
        }

        RiskLevel floor = changePct >= vixDangerThresholdPct ? RiskLevel.DANGER : RiskLevel.WARN;
        RiskLevel call    = worst(base.call,    floor);
        RiskLevel put     = worst(base.put,     floor);
        RiskLevel overall = worst(base.overall, floor);

        if (overall != base.overall) {
            log.warn("VIX SPIKE DEFENSE posId={} vixChange=+{}% → risk upgraded {} → {}",
                    positionId, String.format("%.1f", changePct), base.overall, overall);
        }

        boolean vixEscalated = overall == RiskLevel.DANGER && overall != base.overall;
        return new EffectiveRisk(call, put, overall, overall == RiskLevel.DANGER, vixEscalated);
    }

    /** Returns VIX intraday % change, or 0.0 if unavailable. Result is cached via GetQuotes. */
    private double fetchVixChangePct() {
        try {
            Quote q = getQuotes.getSingleQuote("VIX");
            if (q == null || q.getPrevclose() <= 0) return 0.0;
            return (q.getChangePercentage());
        } catch (Exception e) {
            log.debug("VIX spike check failed: {}", e.getMessage());
            return 0.0;
        }
    }

    private RiskLevel worst(RiskLevel a, RiskLevel b) {
        return a.ordinal() >= b.ordinal() ? a : b;
    }

    private String fmtStrike(double strike) {
        return (strike == Math.rint(strike))
                ? String.valueOf((int) strike)
                : String.valueOf(strike);
    }

    private void alertOnly(IronCondorMonitorResponse resp, String reason) {
        log.warn("FAST DEFENSE ALERT ONLY {} {} → {}",
                resp.getUnderlyingSymbol(),
                resp.getExpDate(),
                reason);
    }
    
    private DefensiveExecutionMode executionModeFor(
            EdgeLossSeverity severity,
            Boolean edgeLost
    ) {
        if (!Boolean.TRUE.equals(edgeLost)) {
            return DefensiveExecutionMode.MONITOR;
        }

        return switch (severity) {
            case WARNING     -> DefensiveExecutionMode.PASSIVE_LIMIT;
            case ACTIONABLE  -> DefensiveExecutionMode.AGGRESSIVE_LIMIT;
            case CRITICAL    -> DefensiveExecutionMode.MARKET;
        };
    }
    
    private EffectiveRisk computeEffectiveRisk(
            IronCondorMonitorResponse resp,
            FastDefenseState state,
            Instant now
    ) {
        // Existing WARN persistence tracking
        state.updateWarnWindow(resp.getOverallRisk(), now);

        long warnMinutes = state.minutesInWarnWindow(now);
        
        boolean isIronCondor = resp.isHasCallSpread() && resp.isHasPutSpread();
        boolean isVertical = resp.isHasCallSpread() ^ resp.isHasPutSpread();

        // For OTM-compressed verticals use a shorter window — 15 min matches the
        // soft-WARN gate bypass threshold and avoids waiting 45 min with stale greeks.
        long warnLimit;
        if (isIronCondor) {
            warnLimit = 90;
        } else if (isVertical) {
            double challengedOtm = resp.isHasPutSpread()
                    ? resp.getOtmPercentPut()
                    : resp.getOtmPercentCall();
            warnLimit = (challengedOtm < 5.0) ? 15 : 45;
        } else {
            warnLimit = 90;
        }

        // ------------------------------------------------------------
        // Vertical soft-WARN gate:
        // If we're WARN but deltas are still small, don't escalate yet —
        // UNLESS the position shows confirmed edge loss or is deeply OTM-compressed,
        // both of which indicate real distress even when delta reads are stale.
        // ------------------------------------------------------------
        if (isVertical && resp.getOverallRisk() == RiskLevel.WARN) {

            double absPut  = Math.abs(resp.getDeltaPut());
            double absCall = Math.abs(resp.getDeltaCall());

            if (absCall < 0.25 && absPut < 0.25) {
                // Bypass the gate if OTM% is dangerously thin or edge loss is confirmed at
                // ACTIONABLE+ severity. WARNING-level signals (e.g. delta expanding) should not
                // bypass — consistent with the edgeAccelerated threshold below.
                boolean otmCritical = (resp.isHasPutSpread()  && resp.getOtmPercentPut()  < 5.0)
                                   || (resp.isHasCallSpread() && resp.getOtmPercentCall() < 5.0);
                boolean edgeLossConfirmed = Boolean.TRUE.equals(resp.getEdgeLost())
                        && resp.getEdgeLossSeverity() != null
                        && resp.getEdgeLossSeverity().ordinal() >= EdgeLossSeverity.ACTIONABLE.ordinal();

                if (!otmCritical && !edgeLossConfirmed) {
                    return new EffectiveRisk(
                            resp.getCallRisk(),
                            resp.getPutRisk(),
                            resp.getOverallRisk(),
                            false, false
                    );
                }
                log.warn(
                    "SOFT-WARN GATE BYPASSED posId={} delta={} otmPut={}% otmCall={}% edgeLost={}",
                    resp.getPositionId(),
                    Math.max(absPut, absCall),
                    resp.getOtmPercentPut(),
                    resp.getOtmPercentCall(),
                    resp.getEdgeLost()
                );
            }
        }
        
    	boolean persistentWarn = resp.getOverallRisk() == RiskLevel.WARN && warnMinutes >= warnLimit;

        // Require minimum WARN dwell before edgeAccelerated fires — prevents first-tick
        // escalation when ACTIONABLE edge loss co-occurs with the initial WARN signal
        // (both triggered at delta 0.30). Telemetry: 7/33 WARN stop-losses recovered
        // within 30 min; all 7 were stopped before that window closed under DEF=5/6.
        boolean edgeAccelerated =
                Boolean.TRUE.equals(resp.getEdgeLost())
                && resp.getEdgeLossSeverity() != null
                && resp.getEdgeLossSeverity().ordinal() >= EdgeLossSeverity.ACTIONABLE.ordinal()
                && warnMinutes >= EDGE_ACCEL_MIN_DWELL_MIN;

        boolean escalateToDanger = persistentWarn || edgeAccelerated;

        // ===============================
        // HYSTERESIS LOGIC
        // ===============================

        if (escalateToDanger) {
            // Entering or staying in danger → reset cooloff
            state.resetDangerCooloff();

            return escalatedEffectiveRisk(resp);
        }

        // Not escalating — check if we are cooling off from prior danger
        if (state.getDangerClearedAt() == null) {
            // First tick below danger → start cooloff
            state.markDangerCleared(now);
        }

        // If cooloff not satisfied, HOLD effective DANGER
        if (!state.dangerCooloffSatisfied(now, DANGER_COOLOFF)) {
            return escalatedEffectiveRisk(resp);
        }

        // Cooloff satisfied → allow downgrade
        EffectiveRisk base = new EffectiveRisk(
                resp.getCallRisk(),
                resp.getPutRisk(),
                resp.getOverallRisk(),
                false, false
        );
        return applyVixSpikeUpgrade(base, resp.getPositionId());
    }

    private EffectiveRisk escalatedEffectiveRisk(IronCondorMonitorResponse resp) {
        RiskLevel effectiveCall =
                resp.getCallRisk() != null
                && resp.getCallRisk().ordinal() >= RiskLevel.WARN.ordinal()
                ? RiskLevel.DANGER
                : resp.getCallRisk();

        RiskLevel effectivePut =
                resp.getPutRisk() != null
                && resp.getPutRisk().ordinal() >= RiskLevel.WARN.ordinal()
                ? RiskLevel.DANGER
                : resp.getPutRisk();

        return new EffectiveRisk(
                effectiveCall,
                effectivePut,
                RiskLevel.DANGER,
                true, false
        );
    }
    
    private FastDefenseConfig loadConfigFromPrefs(AccountContext ctx) {
        long uid = ctx.userId();
        FastDefenseConfig c = new FastDefenseConfig();
        c.setUserId(uid);
        c.setAutoRollCloseEnabled(prefsService.getBoolean(uid, PrefKeys.DEFENSE_AUTO_ROLL_CLOSE_ENABLED,        false));
        c.setAutoDateRollEnabled( prefsService.getBoolean(uid, PrefKeys.DEFENSE_AUTO_DATE_ROLL_ENABLED,          false));
        c.setSendTextAlert(       prefsService.getBoolean(uid, PrefKeys.DEFENSE_SEND_TEXT_ALERT,                 true));
        c.setSendFollowUpTextAlerts(prefsService.getInt(  uid, PrefKeys.DEFENSE_SEND_FOLLOW_UP_TEXT_ALERTS,      0));
        c.setMaxFastRollsPerDay(  prefsService.getInt(    uid, PrefKeys.DEFENSE_MAX_FAST_ROLLS_PER_DAY,          2));
        c.setCooldown(Duration.ofMinutes(prefsService.getInt(uid, PrefKeys.DEFENSE_COOLDOWN_MINUTES,             30)));
        c.setMinGapToSlowMonitor(Duration.ofMinutes(prefsService.getInt(uid, PrefKeys.DEFENSE_MIN_GAP_TO_SLOW_MONITOR_MINUTES, 5)));
        c.setDeltaVelocityDanger(prefsService.getDouble(  uid, PrefKeys.DEFENSE_DELTA_VELOCITY_DANGER,          0.08));
        return c;
    }

    private boolean isWithinMarketOpenImmunity(Instant now) {
        var t = now.atZone(java.time.ZoneId.of("America/New_York")).toLocalTime();
        var open = java.time.LocalTime.of(MARKET_OPEN_HOUR, MARKET_OPEN_MINUTE);
        var end  = open.plusMinutes(MARKET_OPEN_IMMUNITY_MINUTES);
        return !t.isBefore(open) && t.isBefore(end);
    }

    private static boolean isRollDecision(CondorDefenseDecision d) {
        return d == CondorDefenseDecision.ROLL_PUT
            || d == CondorDefenseDecision.ROLL_CALL
            || d == CondorDefenseDecision.ROLL_BOTH;
    }

    private static CondorDefenseDecision toCloseDecision(CondorDefenseDecision roll) {
        return switch (roll) {
            case ROLL_PUT  -> CondorDefenseDecision.CLOSE_PUT;
            case ROLL_CALL -> CondorDefenseDecision.CLOSE_CALL;
            case ROLL_BOTH -> CondorDefenseDecision.CLOSE_BOTH;
            default        -> roll;
        };
    }

    private boolean isExtremeRisk(IronCondorMonitorResponse resp) {

        Double riskPct = resp.getRiskPctOfOpeningCredit();
        if (riskPct != null && riskPct <= -2.0) {
            return true;
        }
        // Spread at or past full max loss — overnight gap scenario, don't wait out immunity
        if (riskPct != null && riskPct <= -1.0) {
            log.warn("FAST DEFENSE EXTREME RISK: full loss override posId={} riskPct={}",
                    resp.getPositionId(), riskPct);
            return true;
        }

        double absPut = Math.abs(resp.getDeltaPut());
        double absCall = Math.abs(resp.getDeltaCall());
        double maxAbsDelta = Math.max(absPut, absCall);

        if (maxAbsDelta >= 0.35) {
            log.debug(
                "FAST DEFENSE DELTA CHECK posId={} absPut={} absCall={} maxAbs={}",
                resp.getPositionId(),
                absPut,
                absCall,
                maxAbsDelta
            );
        }

        return maxAbsDelta >= 0.45;
    }

}

