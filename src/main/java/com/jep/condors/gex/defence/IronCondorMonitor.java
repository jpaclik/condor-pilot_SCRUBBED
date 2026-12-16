package com.jep.condors.gex.defence;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

import com.jep.condors.analytics.snapshot.PositionGexSnapshotEntity;
import com.jep.condors.analytics.snapshot.PositionGexSnapshotRepository;
import com.jep.condors.analytics.snapshot.PositionTechSnapshotEntity;
import com.jep.condors.analytics.snapshot.PositionTechSnapshotRepository;
import com.jep.condors.data.SpreadWithNumbers;
import com.jep.condors.data.ordertxs.OrderTxsContainer;
import com.jep.condors.data.ordertxs.PositionsDataHelper;
import com.jep.condors.data.ordertxs.SymbolPositions;
import com.jep.condors.data.ordertxs.SymbolPositionsRepository;
import com.jep.condors.econ.EconCalendarService;
import com.jep.condors.econ.EconCalendarService.EconEvent;
import com.jep.condors.orders.CloseOptions;
import com.jep.tw.shared.data.tasty.positions.PositionItem;
import com.jep.tw.shared.data.tradier.Option;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * Primary authoritative decision engine for open Iron Condor positions.
 * Responsible for CLOSE / ROLL / HOLD decisions.
 *
 * Runs on a slow cadence (15–30 min).
 * FastDefenseService may only perform emergency rolls between runs.
 */

@Slf4j
@Service
@RequiredArgsConstructor
public class IronCondorMonitor {
	
	private final SymbolPositionsRepository symbolPositionsRepository;
	private final PositionsDataHelper positionsDataHelper;
	private final PositionTechSnapshotRepository techRepo;
	private final PositionGexSnapshotRepository gexRepo;
	private final GexStructuralDriftService driftService;
	private final EconCalendarService econCalendarService;

	/** DTE at or below which upcoming expiration-proximity events trigger an early close. */
	private static final int ECON_EVENT_CLOSE_DTE    = 14;
	/** Days before expiration within which a FOMC/CPI event counts as "near expiration". */
	private static final int ECON_EVENT_WINDOW_DAYS  = 3;
	
	// Configurable thresholds
	public final double SPREAD_VALUE_THRESHOLD = 0.5; 		// 50% of max width
	public final double BID_ASK_SPREAD_THRESHOLD = 0.10; 	// 10% of option price
	public final int OPEN_INTEREST_THRESHOLD = 1000;
	public final double DELTA_CHANGE_THRESHOLD = 0.05;		// Looking for accelerated delta - which will be reflected by a high gamma
	public final double THETA_THRESHOLD = 0.02;

	// P&L-duration floor thresholds (% of opening credit).
	// Elevates overall risk when P&L is severely negative regardless of delta.
	// Catches slow bleeds where delta stays sub-threshold while the position deteriorates.
	private static final float PL_DURATION_WARN_THRESHOLD   = -30.0f;
	private static final float PL_DURATION_DANGER_THRESHOLD = -60.0f;

	// Store last delta values for gamma movement calculation
	private final Map<String, Double> previousDeltaMap = new HashMap<>();

	@Transactional(readOnly = true)
	public IronCondorMonitorResponse monitorPosition( long userId, String symbol, Option longPut, Option shortPut, Option shortCall, Option longCall,
			double underlyingPrice, double entryIv, int dte, String expDate, String nextExpDate,
			SpreadWithNumbers rollToPutSpread, SpreadWithNumbers rollToCallSpread, List<PositionItem> legs, boolean enableStructuralDrift )
	{
		IronCondorMonitorResponse response = new IronCondorMonitorResponse();
		response.setSpreadDecisionPut("HOLD");
		response.setSpreadDecisionCall("HOLD");
		response.setUnderlyingSymbol(symbol);
		response.setExpDate(expDate);
		response.setNextExpDate(nextExpDate);
		response.setDte(dte);
		response.setRollToPutSpread(rollToPutSpread);
		response.setRollToCallSpread(rollToCallSpread);
		response.setLegs(legs);
		int positionId = getOpenPositionId( userId, response.getUnderlyingSymbol(), response.getExpDate());
		response.setPositionId( positionId );
		response.setCurrentUnderlyingPrice( (float) underlyingPrice );
		response.setTimestamp( LocalDateTime.now().toString());
		response.setCapturedAt(Instant.now());
		
		int contracts = legs.stream()
		        .map(PositionItem::getQuantity)
		        .map(Math::abs)
		        .min(Integer::compare)
		        .orElse(1);
		response.setNumberContracts(contracts);
		
		// Handle possible vertical spread only (2 legs)
		response.setHasCallSpread( shortCall != null && longCall != null );
		response.setHasPutSpread( shortPut != null && longPut != null );
		
		// Delta and OTM thresholds depend on DTE
		// Delta sensitivity threshold for alerting, not for decision-making.
		float deltaThreshold = 0;
		if (dte <= 21) {
			deltaThreshold = 0.25f;
		} else if (dte <= 45) {
			deltaThreshold =  0.30f;
		} else {
			deltaThreshold =  0.35f;
		}

		if ( response.isHasCallSpread()) {
			response.setShortCallOption(shortCall);
			response.setLongCallOption(longCall);
			monitorSpread(shortCall, longCall, underlyingPrice, entryIv, dte, true, deltaThreshold, response);
		}
		if ( response.isHasPutSpread()) {
			response.setShortPutOption(shortPut);
			response.setLongPutOption(longPut);
			monitorSpread(shortPut, longPut, underlyingPrice, entryIv, dte, false, deltaThreshold, response);
		}
		
	    // Get current position's value
	    double spreadValueCall = response.getSpreadValueCall() != 0.0 ? response.getSpreadValueCall() : 0.0;
	    double spreadValuePut = response.getSpreadValuePut() != 0.0 ? response.getSpreadValuePut() : 0.0;
	    response.setCurrentPositionValue(spreadValuePut + spreadValueCall);

		// ==========================
		// Position Accounting Model
		// ==========================
		// Convention:
		// - Container totalProfit = TOTAL spread-price across contracts
		// - currentPositionValue = spread-price PER contract
		// - Dollars = spreadPrice * 100

		OrderTxsContainer otContainer = positionsDataHelper.getOrderTxsContainer(userId, symbol, expDate);

		if (otContainer != null) {
			float entrySpreadPriceTotal = otContainer.getTotalProfit(); // e.g. 1.56

			// currentPositionValue is PER CONTRACT spread price
			float markSpreadPriceTotal = (float) response.getCurrentPositionValue() * contracts;

			// Convert to dollars
			float profitDollars = 100f * (entrySpreadPriceTotal - markSpreadPriceTotal);
			float maxProfitDollars = 100f * Math.abs(entrySpreadPriceTotal);
			float profitPercent = maxProfitDollars != 0f ? (profitDollars / maxProfitDollars) * 100f : 0f;

			response.setCurrentProfitDollars(profitDollars);
			response.setCurrentProfitPct(profitPercent);

			// Risk % relative to original credit
			float openingSpreadPriceTotal = otContainer.getOpeningCredit();
			double riskPct = 0.0;
			if (openingSpreadPriceTotal > 0f) {
				double openingCreditDollars = openingSpreadPriceTotal * 100.0;
				riskPct = profitDollars / openingCreditDollars;
			}
			response.setRiskPctOfOpeningCredit(riskPct);
			log.debug(String.format("entrySpread=%.4f, markSpread=%.4f, profit($)=%.2f, profit(%%)=%.2f",
					entrySpreadPriceTotal, markSpreadPriceTotal, profitDollars, profitPercent));
		}

		// Has position hit the profit percentage target?
		float targetProfitPct = 100 * CloseOptions.profitTargetForDte(dte);

		// Guard: Tradier intermittently returns bid=0/ask=0/OI=0 for valid options.
		// spreadValue=0 + OI=0 is a data-quality failure, not a genuine zero-value spread.
		// Skip profit-target exit on stale data to avoid $0.00 limit orders.
		boolean putDataStale  = response.isHasPutSpread()
		        && response.getSpreadValuePut()  == 0.0
		        && response.getOpenInterestPut() == 0;
		boolean callDataStale = response.isHasCallSpread()
		        && response.getSpreadValueCall()  == 0.0
		        && response.getOpenInterestCall() == 0;
		if (putDataStale || callDataStale) {
		    log.warn("STALE_OPTION_DATA {} — zero bid/ask/OI from Tradier (put={} call={}), skipping profit-target check",
		            symbol, putDataStale, callDataStale);
		}

		if (!putDataStale && !callDataStale && response.getCurrentProfitPct() >= targetProfitPct) {

		    response.setHitTargetProfit(true);
		    response.setExitTrigger(IronCondorMonitorResponse.ExitTrigger.PROFIT_TARGET);

		    if (response.getProfitTargetTriggeredAt() == null) {
		        response.setProfitTargetTriggeredAt(Instant.now());
		        response.setProfitTargetMidAtTrigger(response.getCurrentPositionValue());
		    }

		    if (response.isHasCallSpread()) {
		        response.setSpreadDecisionCall("PROFIT_TARGET");
		    }
		    if (response.isHasPutSpread()) {
		        response.setSpreadDecisionPut("PROFIT_TARGET");
		    }

		    log.info(
		        "PROFIT EXIT {} profitPct={} >= targetPct={} (DTE={})",
		        symbol,
		        String.format("%.1f", response.getCurrentProfitPct()),
		        String.format("%.1f", targetProfitPct),
		        dte
		    );
		    return response;
		}

		// DTE gate: if profitable at ≤ 21 DTE, close regardless of how much profit.
		// At this point the standard profit target has not fired (position < 75%),
		// but holding into accelerating gamma with insufficient runway is not worth it.
		if (dte <= 21 && !putDataStale && !callDataStale && response.getCurrentProfitPct() > 0) {
		    response.setHitTargetProfit(true);
		    response.setExitTrigger(IronCondorMonitorResponse.ExitTrigger.DTE_GATE);
		    if (response.getProfitTargetTriggeredAt() == null) {
		        response.setProfitTargetTriggeredAt(Instant.now());
		        response.setProfitTargetMidAtTrigger(response.getCurrentPositionValue());
		    }
		    if (response.isHasCallSpread()) response.setSpreadDecisionCall("CLOSE (DTE_GATE)");
		    if (response.isHasPutSpread())  response.setSpreadDecisionPut("CLOSE (DTE_GATE)");
		    log.warn("DTE_GATE {} profitPct={} DTE={} — profitable at ≤21 DTE, closing",
		        symbol, String.format("%.1f", response.getCurrentProfitPct()), dte);
		    return response;
		}

		// ── Capital efficiency exit (per side) ─────────────────────────────
		// Close any spread leg whose remaining mark value has decayed below the
		// DTE-tiered residual floor defined in CloseOptions.maxResidualValueForDte().
		// This frees margin and avoids holding near-worthless premium through
		// unnecessary gamma risk.  Each side is evaluated independently so a
		// still-live put spread is not forced closed just because the call side
		// has already decayed to pennies.
		float residualThreshold = CloseOptions.maxResidualValueForDte(dte);
		if (response.isHasCallSpread()
		        && response.getSpreadValueCall() > 0
		        && response.getSpreadValueCall() <= residualThreshold) {
		    log.info("RESIDUAL_VALUE CALL {} spreadValue={} <= threshold={} DTE={}",
		            symbol,
		            String.format("%.3f", response.getSpreadValueCall()),
		            String.format("%.2f", residualThreshold),
		            dte);
		    response.setSpreadDecisionCall("CLOSE (RESIDUAL_VALUE)");
		}
		if (response.isHasPutSpread()
		        && response.getSpreadValuePut() > 0
		        && response.getSpreadValuePut() <= residualThreshold) {
		    log.info("RESIDUAL_VALUE PUT {} spreadValue={} <= threshold={} DTE={}",
		            symbol,
		            String.format("%.3f", response.getSpreadValuePut()),
		            String.format("%.2f", residualThreshold),
		            dte);
		    response.setSpreadDecisionPut("CLOSE (RESIDUAL_VALUE)");
		}
		// If both sides are now covered (closing or not present), return early
		boolean callHandled = !response.isHasCallSpread()
		        || response.getSpreadDecisionCall().startsWith("CLOSE");
		boolean putHandled  = !response.isHasPutSpread()
		        || response.getSpreadDecisionPut().startsWith("CLOSE");
		if (callHandled && putHandled) {
		    if (response.getExitTrigger() == IronCondorMonitorResponse.ExitTrigger.NONE) {
		        response.setExitTrigger(IronCondorMonitorResponse.ExitTrigger.CAPITAL);
		    }
		    return response;
		}

		// ── Econ event proximity close ──────────────────────────────────────
		// If a high-impact macro event (FOMC or CPI) falls within 3 days of
		// expiration and we are within 14 DTE, close proactively.
		// Rationale: at ≤ 14 DTE a gap through the short strikes has no time
		// to recover, so holding through the event is not worth the risk.
		// Profit target should already have fired by this point; this gate
		// catches the remaining "grinding, not profitable yet" positions.
		if (dte <= ECON_EVENT_CLOSE_DTE) {
		    LocalDate expLocalDate = LocalDate.parse(expDate);
		    List<EconEvent> nearEvents =
		            econCalendarService.getNearExpiration(expLocalDate, ECON_EVENT_WINDOW_DAYS);
		    if (!nearEvents.isEmpty()) {
		        String eventNames = nearEvents.stream()
		                .map(e -> e.name() + " " + e.date())
		                .reduce((a, b) -> a + ", " + b)
		                .orElse("event");
		        log.warn(
		            "ECON_EVENT_CLOSE {} dte={} profitPct={} — {} within {} days of expiration {}",
		            symbol, dte,
		            String.format("%.1f", response.getCurrentProfitPct()),
		            eventNames, ECON_EVENT_WINDOW_DAYS, expDate
		        );
		        response.setExitTrigger(IronCondorMonitorResponse.ExitTrigger.ECON_EVENT);
		        if (response.isHasCallSpread()) response.setSpreadDecisionCall("CLOSE (ECON_EVENT)");
		        if (response.isHasPutSpread())  response.setSpreadDecisionPut("CLOSE (ECON_EVENT)");
		        return response;
		    }
		}

		// ── DTE floor — unconditional close ────────────────────────────────
		// Safety net for any position that survived profit-target, residual-value,
		// and ECON_EVENT exits.  Holding into the final week exposes the position
		// to accelerating gamma with no realistic time to recover if price moves.
		// This fires for ALL months, not just event months.
		if (dte <= 7) {
		    log.warn("DTE_FLOOR {} dte={} profitPct={} — unconditional close at ≤7 DTE",
		            symbol, dte,
		            String.format("%.1f", response.getCurrentProfitPct()));
		    response.setExitTrigger(IronCondorMonitorResponse.ExitTrigger.CAPITAL);
		    if (response.isHasCallSpread()) response.setSpreadDecisionCall("CLOSE (DTE_FLOOR)");
		    if (response.isHasPutSpread())  response.setSpreadDecisionPut("CLOSE (DTE_FLOOR)");
		    return response;
		}

	    // P&L-duration floor: elevate overall risk when P&L is severely negative independent of delta.
	    // Catches slow bleeds where delta stays sub-threshold across multiple sessions (GDX-style).
	    // WARN at -30%: urgent monitoring; DANGER at -60%: forces fast-defense escalation path.
	    if (otContainer != null) {
	        double currentPl = response.getCurrentProfitPct();
	        if (currentPl <= PL_DURATION_DANGER_THRESHOLD) {
	            if (response.getOverallRisk().ordinal() < IronCondorMonitorResponse.RiskLevel.DANGER.ordinal()) {
	                log.warn("PL_DURATION_FLOOR {} posId={} profitPct={} — P&L danger threshold, elevating risk to DANGER",
	                        symbol, response.getPositionId(), String.format("%.1f", currentPl));
	                response.setOverallRisk(IronCondorMonitorResponse.RiskLevel.DANGER);
	            }
	        } else if (currentPl <= PL_DURATION_WARN_THRESHOLD) {
	            if (response.getOverallRisk().ordinal() < IronCondorMonitorResponse.RiskLevel.WARN.ordinal()) {
	                log.warn("PL_DURATION_FLOOR {} posId={} profitPct={} — P&L warn threshold, elevating risk to WARN",
	                        symbol, response.getPositionId(), String.format("%.1f", currentPl));
	                response.setOverallRisk(IronCondorMonitorResponse.RiskLevel.WARN);
	            }
	        }
	    }

	    SpreadType spreadType;
	    if (response.isHasCallSpread() && response.isHasPutSpread()) {
	        spreadType = SpreadType.IRON_CONDOR;
	    } else if (response.isHasCallSpread()) {
	        spreadType = SpreadType.CALL_CREDIT;
	    } else if (response.isHasPutSpread()) {
	        spreadType = SpreadType.PUT_CREDIT;
	    } else {
	        spreadType = null;
	    }
	    
	    PositionTechSnapshotEntity tech = techRepo.findByPositionId((long) response.getPositionId()).orElse(null);
	    PositionGexSnapshotEntity gex = gexRepo.findByPositionId((long) response.getPositionId()).orElse(null);
	    
	    Optional<EdgeLossResult> edge = response.evaluateEdgeLoss(spreadType, tech, gex);

	    GexStructuralDriftAnalyzer.StructuralDrift drift = null;
	    if (enableStructuralDrift) {
	        drift = driftService.analyzePosition( (long) response.getPositionId());
	        if (drift != null) {
	            log.debug(
	                "DRIFT {} posId={} score={} slope={} migrated={}",
	                symbol,
	                response.getPositionId(),
	                String.format("%.3f", drift.driftScore()),
	                String.format("%.3f", drift.driftSlope()),
	                drift.wallMigrated()
	            );
	        }
	    }
	    
	    if (edge.isPresent() && edge.get().edgeLost() && drift != null) {

	        boolean driftAgainst =
	                drift.driftScore() >= 0.70
	                && drift.direction() == GexStructuralDriftAnalyzer.DriftDirection.AGAINST_POSITION;

	        if (driftAgainst) {

	            EdgeLossSeverity escalated = escalateOneTier(edge.get().severity());

	            response.setEdgeLossSeverity(escalated);
	            response.setEdgeLossReason(
	                    edge.get().reason() + "_STRUCTURAL_DRIFT"
	            );

	            log.warn(
	                "STRUCTURAL DRIFT ESCALATION {} posId={} base={} driftScore={}",
	                symbol,
	                response.getPositionId(),
	                edge.get().severity(),
	                String.format("%.3f", drift.driftScore())
	            );
	        }
	    }
	    
	    if (edge.isPresent() && edge.get().edgeLost()) {
	        response.setExitTrigger(IronCondorMonitorResponse.ExitTrigger.RISK);
	        EdgeLossSeverity effectiveSeverity = response.getEdgeLossSeverity();

	        if (effectiveSeverity == EdgeLossSeverity.CRITICAL) {	            if (response.isHasCallSpread()) {
	                response.setSpreadDecisionCall("CLOSE");
	            }
	            if (response.isHasPutSpread()) {
	                response.setSpreadDecisionPut("CLOSE");
	            }
	        }
	    }
		
		return response;
	}
	
	private EdgeLossSeverity escalateOneTier(EdgeLossSeverity base) {

	    if (base == EdgeLossSeverity.WARNING) {
	        return EdgeLossSeverity.ACTIONABLE;
	    }

	    if (base == EdgeLossSeverity.ACTIONABLE) {
	        return EdgeLossSeverity.CRITICAL;
	    }

	    return base;
	}

	private void monitorSpread(Option shortLeg, Option longLeg, double underlyingPrice, double entryIv, int dte, boolean isCall, float deltaThreshold,
			IronCondorMonitorResponse response) {

		// Tradier can omit the "greeks" key for illiquid options — bail out rather than NPE.
		if (shortLeg.getGreeks() == null || longLeg.getGreeks() == null) {
		    log.warn("NULL_GREEKS {} {} — Tradier returned no greeks for short={} long={}, skipping spread analysis",
		            response.getUnderlyingSymbol(), isCall ? "CALL" : "PUT",
		            shortLeg.getSymbol(), longLeg.getSymbol());
		    return;
		}

		// Record greeks for the short leg
		double deltaShortLeg = shortLeg.getGreeks().getDelta();
		double thetaShortLeg = shortLeg.getGreeks().getTheta();
		double gammaShortLeg = shortLeg.getGreeks().getGamma();
		double vegaShortLeg  = shortLeg.getGreeks().getVega();
		
		double otmPercentActual = isCall ? ((shortLeg.getStrike() - underlyingPrice) / underlyingPrice) * 100
				: ((underlyingPrice - shortLeg.getStrike()) / underlyingPrice) * 100;
		
		
		
		double shortMid = (shortLeg.getBid() + shortLeg.getAsk()) / 2.0;
		double longMid = (longLeg.getBid() + longLeg.getAsk()) / 2.0;
		double spreadValue = Math.abs(shortMid - longMid);
		double maxSpreadWidth = Math.abs(shortLeg.getStrike() - longLeg.getStrike());
		double spreadValueThreshold = SPREAD_VALUE_THRESHOLD * maxSpreadWidth;
		log.debug( String.format("spreadValue=%4.2f, maxSpreadWidth=%4.2f, spreadValueThreshold=%4.2f", spreadValue, maxSpreadWidth, spreadValueThreshold ));

		double bidAskSpread = shortLeg.getAsk() - shortLeg.getBid();
		double bidAskPercent = bidAskSpread / shortMid;

		int openInterest = shortLeg.getOpenInterest();

		String deltaKey = shortLeg.getSymbol() + "|" + response.getPositionId();
		double currentDelta = shortLeg.getGreeks().getDelta();
		double previousDelta = previousDeltaMap.getOrDefault( deltaKey, 0.0 );
		double deltaChange = previousDelta != 0.0 ? Math.abs(currentDelta - previousDelta) : 0.0;
		//log.debug( String.format("currentDelta=%4.2f, previousDelta=%4.2f, deltaChange=%4.2f", currentDelta, previousDelta, deltaChange ));
		previousDeltaMap.put( deltaKey, currentDelta );

		double thetaSpread = shortLeg.getGreeks().getTheta() - longLeg.getGreeks().getTheta();

		// Log leg status
		String legType = isCall ? "Call" : "Put ";
		String logMessage = String.format(
			    "[%s Leg] Delta: %s, OTM%%: %.2f, Spread Value: %s, Bid/Ask %%: %s, OI: %d, Delta Change: %s, Theta: %s",
			    legType,
			    formatWithThreshold(Math.abs(deltaShortLeg), deltaThreshold),
			    otmPercentActual,
			    formatWithThreshold(spreadValue, maxSpreadWidth * SPREAD_VALUE_THRESHOLD),
			    formatWithThreshold(bidAskPercent, BID_ASK_SPREAD_THRESHOLD),
			    openInterest,
			    formatWithThreshold(deltaChange, DELTA_CHANGE_THRESHOLD),
			    formatWithThreshold(thetaSpread, THETA_THRESHOLD, true)
			);
		log.debug(logMessage);

		if (isCall) {
			response.setDeltaCall(deltaShortLeg);
			response.setThetaCall(thetaShortLeg);
			response.setGammaCall(gammaShortLeg);
			response.setVegaCall(vegaShortLeg);
			response.setOtmPercentCall(otmPercentActual );
			response.setSpreadValueCall(spreadValue);
			response.setBidAskPercentCall(bidAskPercent);
			response.setOpenInterestCall(openInterest);
			response.setGammaChangeCall(deltaChange);

			IronCondorMonitorResponse.RiskLevel deltaRisk = riskFromDelta( Math.abs(deltaShortLeg));
		    IronCondorMonitorResponse.RiskLevel otmRisk = riskFromOtm( otmPercentActual );
		    IronCondorMonitorResponse.RiskLevel callRisk = worst(deltaRisk, otmRisk);
		    response.setCallRisk(callRisk);
		    log.debug(String.format(
		            "FAST CALL %s Δ=%4.2f OTM=%4.2f%% → %s",
		            response.getUnderlyingSymbol(),
		            deltaShortLeg,
		            otmPercentActual,
		            callRisk
		    ));			
		} else {
			response.setDeltaPut(deltaShortLeg);
			response.setThetaPut(thetaShortLeg);
			response.setGammaPut(gammaShortLeg);
			response.setVegaPut(vegaShortLeg);
			response.setOtmPercentPut(otmPercentActual );
			response.setSpreadValuePut(spreadValue);
			response.setBidAskPercentPut(bidAskPercent);
			response.setOpenInterestPut(openInterest);
			response.setGammaChangePut(deltaChange);

			IronCondorMonitorResponse.RiskLevel deltaRisk = riskFromDelta( Math.abs(deltaShortLeg));
		    IronCondorMonitorResponse.RiskLevel otmRisk = riskFromOtm( otmPercentActual );
		    IronCondorMonitorResponse.RiskLevel putRisk = worst(deltaRisk, otmRisk);
		    response.setPutRisk(putRisk);
		    log.debug(String.format(
		            "FAST PUT %s Δ=%4.2f OTM=%4.2f%% → %s",
		            response.getUnderlyingSymbol(),
		            deltaShortLeg,
		            otmPercentActual,
		            putRisk
		    ));			
		}
		
		response.setOverallRisk(
		        worst(response.getPutRisk(), response.getCallRisk())
		);
	}
	
	private IronCondorMonitorResponse.RiskLevel riskFromDelta(double absDelta) {
	    if (absDelta >= 0.38) {
	        return IronCondorMonitorResponse.RiskLevel.DANGER;
	    }
	    if (absDelta >= 0.30) {
	        return IronCondorMonitorResponse.RiskLevel.WARN;
	    }
	    if (absDelta >= 0.20) {
	        return IronCondorMonitorResponse.RiskLevel.INFO;
	    }
	    return IronCondorMonitorResponse.RiskLevel.OK;
	}

	private IronCondorMonitorResponse.RiskLevel riskFromOtm(double otmPct) {
	    if (otmPct < 3.0) {
	        return IronCondorMonitorResponse.RiskLevel.DANGER;
	    }
	    if (otmPct < 5.0) {
	        return IronCondorMonitorResponse.RiskLevel.WARN;
	    }
	    if (otmPct < 7.0) {
	        return IronCondorMonitorResponse.RiskLevel.INFO;
	    }
	    return IronCondorMonitorResponse.RiskLevel.OK;
	}

	private IronCondorMonitorResponse.RiskLevel worst(
	        IronCondorMonitorResponse.RiskLevel a,
	        IronCondorMonitorResponse.RiskLevel b) {

	    return (a.ordinal() > b.ordinal()) ? a : b;
	}
	
	private String formatWithThreshold(double value, double threshold) {
	    String prefix = Math.abs(value) > threshold ? "***" : "";
	    return String.format("%s%.2f", prefix, value);
	}

	private String formatWithThreshold(double value, double threshold, boolean isLessThan) {
	    boolean breach = isLessThan ? Math.abs(value) < threshold : Math.abs(value) > threshold;
	    String prefix = breach ? "***" : "";
	    return String.format("%s%.2f", prefix, value);
	}
    
	private int getOpenPositionId( long userId, String symbol, String expDate ) {
		List<SymbolPositions> spList = symbolPositionsRepository.findByUserIdAndSymbol( userId, symbol);
		String convertedDate = convertDate(expDate);
		for (SymbolPositions sps : spList) {
			for (OrderTxsContainer otContainer : sps.getPositionContainers()) {
				if (otContainer.getStatus().equalsIgnoreCase("Open")
						&& otContainer.getExpDates() != null
						&& otContainer.getExpDates().contains(convertedDate)) {
					return otContainer.getPositionId();
				}
			}
		}
		log.error("Could not look up position records for {} {}", symbol, expDate);
		return 0;
	}
	
	// Convert 2025-10-17 (from table) to 10/17/25 (from DB)
	public static String convertDate(String input) {
        LocalDate date = LocalDate.parse(input, DateTimeFormatter.ISO_LOCAL_DATE);	// Parse input string in ISO_LOCAL_DATE format
        DateTimeFormatter formatter = DateTimeFormatter.ofPattern("M/d/yy");		// Define the output format: MM/dd/yy
        return date.format(formatter);												// Return formatted string
    }	
}
