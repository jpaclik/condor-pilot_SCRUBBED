package com.jep.condors.service;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import org.springframework.stereotype.Service;

import com.jep.condors.analytics.snapshot.EntryCandidateSnapshotEntity;
import com.jep.condors.analytics.snapshot.EntryCandidateSnapshotRepository;
import com.jep.condors.data.SpreadWithNumbers;
import com.jep.condors.data.ordertxs.OrderTxsContainer;
import com.jep.condors.data.ordertxs.PositionsDataHelper;
import com.jep.condors.data.ordertxs.SymbolPositions;
import com.jep.condors.data.ordertxs.SymbolPositionsRepository;
import com.jep.condors.gex.defence.CondorDefenseAnnotatedDecision;
import com.jep.condors.gex.defence.DebitAccounting;
import com.jep.condors.gex.defence.DebitMonitorResponseMapper;
import com.jep.condors.gex.defence.DebitSpreadMonitor;
import com.jep.condors.gex.defence.CondorDefenseDecision;
import com.jep.condors.gex.defence.CondorRiskSnapshot;
import com.jep.condors.gex.defence.EdgeLossSeverity;
import com.jep.condors.gex.defence.DefensiveRollsFinder;
import com.jep.condors.gex.defence.GexCondorDefenseAdvisor;
import com.jep.condors.gex.defence.IronCondorMonitor;
import com.jep.condors.gex.defence.IronCondorMonitorResponse;
import com.jep.tw.shared.data.AccountContext;
import com.jep.tw.shared.data.tasty.positions.PositionItem;
import com.jep.tw.shared.data.tradier.Option;
import com.jep.tw.shared.data.tradier.OptionChainsResponse;
import com.jep.tw.shared.data.tradier.quotes.Quote;
import com.jep.tw.shared.data.tradier.expirations.Expiration;
import com.jep.tw.shared.data.tradier.expirations.ExpirationsWrapper;
import com.jep.tw.shared.service.tasty.GetAccountPositions;
import com.jep.tw.shared.service.tradier.marketdata.CachedOptionChainService;
import com.jep.tw.shared.service.tradier.marketdata.CachedOptionExpirations;
import com.jep.tw.shared.service.tradier.marketdata.GetQuotes;
import com.jep.tw.shared.service.tradier.marketdata.OptionChainHelper;
import com.jep.tw.shared.service.tradier.marketdata.OptionParameters;
import com.jep.tw.shared.service.tradier.trading.OccSymbolHelper;
import com.jep.condors.gex.maintain.DebitCloseExecutor;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Service
@Slf4j
@RequiredArgsConstructor
public class AnalyzeTastyPositions {
	
	private final GetAccountPositions getAccountPositions;
	private final CachedOptionChainService cachedOptionChainService;
	private final CachedOptionExpirations cachedOptionExpirations;
	private final OptionChainHelper optionChainHelper;
	private final IronCondorMonitor ironCondorMonitor;
	private final GetQuotes getQuotes;
	private final GexCondorDefenseAdvisor gexCondorDefenseAdvisor;
	private final DefensiveRollsFinder defensiveRollsFinder;
	private final EntryCandidateSnapshotRepository entryCandidateSnapshotRepository;
	private final PaperPositionRebuilder paperPositionRebuilder;
	private final DebitSpreadMonitor debitSpreadMonitor;
	private final DebitMonitorResponseMapper debitMonitorResponseMapper;
	private final DebitCloseExecutor debitCloseExecutor;
	private final PositionsDataHelper positionsDataHelper;
	private final SymbolPositionsRepository symbolPositionsRepository;

	private static final int NEXT_EXP_MIN_DTE = 21;

	/** Stall window (minutes without directional progress) before the debit monitor closes. Tunable. */
	private static final long DEBIT_STALL_THRESHOLD_MINUTES = 2880; // ~2 trading days
	/** Minimum increase in directional-progress fraction counted as "improvement". */
	private static final double DEBIT_MIN_PROGRESS_DELTA = 0.02;
	
	/*
	 * Get account positions from tastytrade API. Each "position" is one option leg,
	 * so we have to group the legs into spreads and ICs.
	 * Call IronCondorMonitor.monitor() for each spread/IC and return the responses.
	 */
	public List<IronCondorMonitorResponse> processPositions(boolean isSlowMonitor, AccountContext ctx) {
		List<IronCondorMonitorResponse> responses = new ArrayList<>();

        List<List<PositionItem>> positions = ctx.isPaperMoney()
                ? paperPositionRebuilder.rebuildCurrentPositions(ctx.userId())
                : getAccountPositions.groupLegsIntoPositions(ctx.orderType());
    	
    	for( List<PositionItem> aPosition : positions ) {
    		List<PositionItem> legs = orderPositionLegs( aPosition );		// Order the legs by ascending strike
    		
    		// --- Handle SINGLE-leg positions explicitly ---
    		if (legs.size() == 1) {
    		    PositionItem leg = legs.get(0);
    		    OptionParameters p = OccSymbolHelper.decodeOccSymbol(leg.getSymbol());

    		    log.warn(
    		        "SINGLE LEG POSITION detected: {} {} strike={} qtyDir={}",
    		        p.getSymbol(),
    		        p.isCall() ? "CALL" : "PUT",
    		        p.getStrike(),
    		        leg.getQuantityDirection()
    		    );

    		    // For now: skip monitoring singles (no spread to monitor)
    		    // Later: you may auto-close naked shorts here
    		    continue;
    		}

    		// --- Skip butterfly / broken-wing butterfly (3 unique strikes) ---
    		if (legs.size() == 3) {
    		    OptionParameters p0 = OccSymbolHelper.decodeOccSymbol(legs.get(0).getSymbol());
    		    log.warn(
    		        "BUTTERFLY POSITION skipped (3 legs, no defense): {} exp={}",
    		        p0.getSymbol(), p0.getExpDate()
    		    );
    		    continue;
    		}

    		// --- Skip same-type 4-leg positions (put condor, call condor) ---
    		if (legs.size() == 4) {
    		    long callCount = legs.stream()
    		        .map(l -> OccSymbolHelper.decodeOccSymbol(l.getSymbol()))
    		        .filter(OptionParameters::isCall)
    		        .count();
    		    if (callCount == 0 || callCount == 4) {
    		        OptionParameters p0 = OccSymbolHelper.decodeOccSymbol(legs.get(0).getSymbol());
    		        log.warn(
    		            "SAME-TYPE 4-LEG POSITION skipped ({}, no defense): {} exp={}",
    		            callCount == 4 ? "all-call" : "all-put",
    		            p0.getSymbol(), p0.getExpDate()
    		        );
    		        continue;
    		    }
    		}

			// Get the Options for either two or four legs
			OptionParameters oParms0 = OccSymbolHelper.decodeOccSymbol( legs.get(0).getSymbol());  	
			OptionParameters oParms1 = OccSymbolHelper.decodeOccSymbol( legs.get(1).getSymbol());  	
			String underlyingSymbol = oParms0.getSymbol();
			log.debug( String.format("%s %s %s", underlyingSymbol, legs.size() == 4 ? "IC" : "Vertical", " ============================================================="));
			log.debug(
				    "DECODED LEGS: [{} {} strike={}]  [{} {} strike={}]  totalLegs={}",
				    oParms0.isCall() ? "CALL" : "PUT", oParms0.getSymbol(), oParms0.getStrike(),
				    oParms1.isCall() ? "CALL" : "PUT", oParms1.getSymbol(), oParms1.getStrike(),
				    legs.size()
			);
			
			// Get current underlying price using API call
        	Quote quote = getQuotes.getSingleQuote( underlyingSymbol );
        	if( quote == null ) {
        		// TODO Send alert to users? Backend API was down for all afternoon on 10/20/25
        		continue;
        	}
			double currentUnderlyingPrice = quote.getLast();
			if (currentUnderlyingPrice <= 0) {
			    log.warn("STALE_QUOTE {} — last price is {} (zero/negative), skipping position", underlyingSymbol, currentUnderlyingPrice);
			    continue;
			}
			
        	int dte = (int)OccSymbolHelper.calculateDTE( oParms0.getExpDate());
			double shortLegsIv = 0.0;
			
			Option optionLP = null;
			Option optionSP = null;
			Option optionSC = null;
			Option optionLC = null;
			
            // Get option chain for this symbol and expiration date
            Instant instant = parseTimestamp( legs.get(0).getExpiresAt());		// Get expiration date from timestamp example: "2025-03-21T20:15:00.000+00:00"
            ZoneId zoneId = ZoneId.systemDefault(); 							// Get system's default time zone
            LocalDate expDate = instant.atZone(zoneId).toLocalDate(); 			// Convert to LocalDate
			OptionChainsResponse optionChain = cachedOptionChainService.getOptionChains( legs.get(0).getUnderlyingSymbol(), expDate.toString());
			
			// Resolve legs by ROLE (Long / Short), NOT by index
        	boolean hasCall = false;		// Both will be TRUE for an IC
        	boolean hasPut = false;
			for (PositionItem leg : legs) {
			    OptionParameters p = OccSymbolHelper.decodeOccSymbol(leg.getSymbol());

			    Option opt = optionChainHelper.getOptionForNearestStrike(
			        p.isCall(),
			        (double) p.getStrike(),
			        optionChain
			    );

			    if (p.isCall()) {
			        hasCall = true;
			        if ("Short".equalsIgnoreCase(leg.getQuantityDirection())) {
			            optionSC = opt;
			        } else {
			            optionLC = opt;
			        }
			    } else {
			        hasPut = true;
			        if ("Short".equalsIgnoreCase(leg.getQuantityDirection())) {
			            optionSP = opt;
			        } else {
			            optionLP = opt;
			        }
			    }
			}
			
			if (hasPut && optionSP != null && optionLP == null) {
			    log.error("INVALID PUT SPREAD: short leg exists but long leg is missing");
			}
			if (hasCall && optionSC != null && optionLC == null) {
			    log.error("INVALID CALL SPREAD: short leg exists but long leg is missing");
			}
			
			// Take IV from the appropriate short leg
			if (hasCall && optionSC != null && optionSC.getGreeks() != null) {
			    shortLegsIv = optionSC.getGreeks().getMidIv();
			} else if (hasPut && optionSP != null && optionSP.getGreeks() != null) {
			    shortLegsIv = optionSP.getGreeks().getMidIv();
			} else {
			    log.warn("Missing greeks for {}, skipping IV-based logic", underlyingSymbol);
			    shortLegsIv = 0.0;
			}
			
			List<SpreadWithNumbers> rankedCallSpreads = null;
			List<SpreadWithNumbers> rankedPutSpreads = null;
			if (hasPut && optionSP != null) {
			    rankedPutSpreads =
			        defensiveRollsFinder.rankVerticalSpreads(
			            optionChain.getOptions().getOption(),
			            optionSP.getStrike(),
			            currentUnderlyingPrice,
			            "put",
			            5, 20
			        );
			}

			if (hasCall && optionSC != null) {
			    rankedCallSpreads =
			        defensiveRollsFinder.rankVerticalSpreads(
			            optionChain.getOptions().getOption(),
			            optionSC.getStrike(),
			            currentUnderlyingPrice,
			            "call",
			            5, 20
			        );
			}
			
			// Remove any spreads that duplicate a strike from the existing spread. 
			// An order with a duplicate strike will be rejected by the brokerage.
			final double currA = oParms0.getStrike();
			final double currB = oParms1.getStrike();
			if (hasCall) {
			    rankedCallSpreads = filterRankedSpreads(rankedCallSpreads, currA, currB);
			}
			if (hasPut) {
			    rankedPutSpreads = filterRankedSpreads(rankedPutSpreads, currA, currB);
			}
			
			// Resolve next monthly expiration for potential date rolls
			String nextExpDate = resolveNextMonthlyExpDate(underlyingSymbol, oParms0.getExpDate());

			// === DEBIT routing: read position_mode from the most recent entry snapshot ===
			// Debit positions are monitored by DebitSpreadMonitor, not IronCondorMonitor.
			int debitPositionId = resolveOpenPositionId(ctx.userId(), underlyingSymbol, oParms0.getExpDate());
			EntryCandidateSnapshotEntity debitSnap = debitPositionId > 0
					? entryCandidateSnapshotRepository.findTopByPositionId((long) debitPositionId).orElse(null)
					: null;
			boolean isDebitPosition = debitSnap != null && debitSnap.getPositionType() != null
					&& debitSnap.getPositionType().endsWith("_DEBIT_VERTICAL");

			if (isDebitPosition) {
				boolean isCallDebit = debitSnap.getPositionType().startsWith("CALL");
				Option soldLeg   = isCallDebit ? optionSC : optionSP; // Short-direction = sold/far
				Option boughtLeg = isCallDebit ? optionLC : optionLP; // Long-direction  = bought/near
				if (soldLeg == null || boughtLeg == null) {
					log.warn("DEBIT_SKIP {} — missing {} legs for debit monitor", underlyingSymbol, isCallDebit ? "call" : "put");
					continue;
				}

				OrderTxsContainer otc = positionsDataHelper.getOrderTxsContainer(ctx.userId(), underlyingSymbol, oParms0.getExpDate());
				double openingSpreadPrice = otc != null ? otc.getOpeningCredit() : 0.0; // negative for a debit
				double entryDebitTotal = DebitAccounting.entryDebitCost(openingSpreadPrice);

				int contracts = legs.stream().map(PositionItem::getQuantity).map(Math::abs).min(Integer::compare).orElse(1);
				double entryDebitPerContract = contracts > 0 ? entryDebitTotal / contracts : entryDebitTotal;

				double soldMid   = (soldLeg.getBid()   + soldLeg.getAsk())   / 2.0;
				double boughtMid = (boughtLeg.getBid() + boughtLeg.getAsk()) / 2.0;
				double markPerContract = Math.abs(boughtMid - soldMid); // current debit-spread value

				double entrySpot  = debitSnap.getUnderlyingPrice() != null ? debitSnap.getUnderlyingPrice() : currentUnderlyingPrice;
				double soldStrike = soldLeg.getStrike();

				DebitSpreadMonitor.DebitMonitorResult dr = debitSpreadMonitor.evaluate(
						debitPositionId, isCallDebit, entryDebitPerContract, markPerContract, contracts,
						entrySpot, currentUnderlyingPrice, soldStrike, dte, Instant.now(),
						DEBIT_STALL_THRESHOLD_MINUTES, DEBIT_MIN_PROGRESS_DELTA);

				IronCondorMonitorResponse debitResp = debitMonitorResponseMapper.toResponse(
						debitPositionId, underlyingSymbol, oParms0.getExpDate(), dte, isCallDebit,
						currentUnderlyingPrice, dr);
				debitResp.setLegs(legs);
				if (debitSnap.getLogicVersion() != null) debitResp.setLogicVersion(debitSnap.getLogicVersion());

				log.info("DEBIT_MONITOR_ROUTED {} posId={} type={} decision={} pnl%={}",
						underlyingSymbol, debitPositionId, debitSnap.getPositionType(),
						dr.decision(), String.format("%.1f", dr.profitPct()));

				responses.add(debitResp);

				if (shouldAutoCloseDebit(isSlowMonitor, ctx.isPaperMoney(), debitResp.getExitTrigger())) {
					DebitCloseExecutor.Result cr = debitCloseExecutor.close(
							ctx, debitPositionId, underlyingSymbol, oParms0.getExpDate(), contracts,
							(float) boughtLeg.getStrike(), (float) soldLeg.getStrike(), isCallDebit,
							(float) markPerContract);
					log.info("DEBIT_AUTO_CLOSE posId={} symbol={} trigger={} ok={} msg={}",
							debitPositionId, underlyingSymbol, debitResp.getExitTrigger(), cr.ok(), cr.message());
				}
				continue; // do NOT run the credit monitor on a debit position
			}

			// Call IronCondorMonitor
			IronCondorMonitorResponse icmResponse = ironCondorMonitor.monitorPosition( ctx.userId(), underlyingSymbol,
					optionLP, optionSP, optionSC, optionLC, currentUnderlyingPrice, shortLegsIv, dte, oParms0.getExpDate(), nextExpDate,
					rankedPutSpreads  == null || rankedPutSpreads.size() == 0 ? null : rankedPutSpreads.get(0),
					rankedCallSpreads == null || rankedCallSpreads.size() == 0 ? null : rankedCallSpreads.get(0), legs, isSlowMonitor);
			icmResponse.setRollToPutSpreadCandidates(rankedPutSpreads);
			icmResponse.setRollToCallSpreadCandidates(rankedCallSpreads);
			
			EntryCandidateSnapshotEntity entrySnapshot = entryCandidateSnapshotRepository
							.findTopByPositionId((long) icmResponse.getPositionId())
			                .orElse(null);

			if (entrySnapshot != null) {
			    icmResponse.setLogicVersion(entrySnapshot.getLogicVersion());

			    if (!entrySnapshot.getLogicVersion()
			            .equals(icmResponse.getLogicVersion())) {

			    	log.warn(
			    		    "Logic version mismatch posId={} runId={} entry={} monitor={}",
			    		    icmResponse.getPositionId(),
			    		    entrySnapshot.getRunId(),
			    		    entrySnapshot.getLogicVersion(),
			    		    icmResponse.getLogicVersion()
			    		);
			    }
			}

			// The FAST monitor loop will skip this
			if( isSlowMonitor ) {
				applyStrategicDefense( icmResponse );
			}
			responses.add(icmResponse);
    	}
    	log.debug("Number of positions analyzed = " + responses.size());
    	
    	return responses;
    }
	
	/**
	 * Auto-close a debit only on the SLOW monitor loop, on a PAPER account, when the debit monitor
	 * emitted a close decision (any non-NONE exit trigger). Mirrors the credit path's slow-loop
	 * gating; debit positions are paper-only, and DebitCloseExecutor hard-guards live regardless.
	 */
	static boolean shouldAutoCloseDebit(boolean isSlowMonitor, boolean isPaper,
			IronCondorMonitorResponse.ExitTrigger trigger) {
		return isSlowMonitor && isPaper && trigger != IronCondorMonitorResponse.ExitTrigger.NONE;
	}

	private void applyStrategicDefense( IronCondorMonitorResponse icmResponse ) {
		CondorRiskSnapshot snapshot = CondorRiskSnapshot.from( icmResponse );
		CondorDefenseAnnotatedDecision annotatedDecision = gexCondorDefenseAdvisor.evaluate(snapshot);
        CondorDefenseDecision decision = annotatedDecision.getDecisionEnum();
		
		applyDefenseDecision(icmResponse, decision, snapshot);

		// Always log the defense snapshot
		log.debug(
		    "DEFENSE {} @ {} DTE={} | PUT={} CALL={} OVERALL={} | PROFIT_TARGET={} | DECISION={}",
		    snapshot.getSymbol(),
		    String.format("%.2f", snapshot.getUnderlyingPrice()),
		    snapshot.getDte(),
		    snapshot.getPutRisk(),
		    snapshot.getCallRisk(),
		    snapshot.getOverallRisk(),
		    snapshot.isHitTargetProfit(),
		    decision
		);

		// 1) ACTION taken → WARN
		if (decision != CondorDefenseDecision.HOLD) {
		    log.warn(
		        "DEFENSE ACTION {} @ {} DTE={} | PUT={} CALL={} | DECISION={}",
		        snapshot.getSymbol(),
		        String.format("%.2f", snapshot.getUnderlyingPrice()),
		        snapshot.getDte(),
		        snapshot.getPutRisk(),
		        snapshot.getCallRisk(),
		        decision
		    );
		}

		// 2) DANGER but GEX veto → INFO or WARN (your choice)
		else if (snapshot.getOverallRisk().ordinal() >= IronCondorMonitorResponse.RiskLevel.DANGER.ordinal()) {
		    log.info(
		        "DEFENSE HOLD (GEX VETO) {} @ {} DTE={} | PUT={} CALL={} | OVERALL={}",
		        snapshot.getSymbol(),
		        String.format("%.2f", snapshot.getUnderlyingPrice()),
		        snapshot.getDte(),
		        snapshot.getPutRisk(),
		        snapshot.getCallRisk(),
		        snapshot.getOverallRisk()
		    );
		}
	}
	
	// Avoid float fuzz when comparing strikes
	private static final double STRIKE_EPS = 1e-6;

	private static boolean strikeEq(double a, double b) {
	    return Math.abs(a - b) < STRIKE_EPS;
	}

	// Normalize to low:high and quantize to cents so 700/720 == 720/700
	private static String pairKey(double s1, double s2) {
	    double lo = Math.min(s1, s2);
	    double hi = Math.max(s1, s2);
	    long loC = Math.round(lo * 100.0);
	    long hiC = Math.round(hi * 100.0);
	    return loC + ":" + hiC;
	}

	/**
	 * Remove any candidate that shares either current strike (currA or currB),
	 * and collapse duplicates by strike pair (order-independent).
	 */
	private static List<SpreadWithNumbers> filterRankedSpreads(
	        List<SpreadWithNumbers> spreads, double currA, double currB) {

	    List<SpreadWithNumbers> out = new ArrayList<>();
	    Set<String> seen = new LinkedHashSet<>();

	    if (spreads == null) return out;

	    for (SpreadWithNumbers sw : spreads) {
	        if (sw == null || sw.getSpread() == null ||
	            sw.getSpread().getFirst() == null || sw.getSpread().getSecond() == null) {
	            continue;
	        }

	        double sShort = sw.getSpread().getFirst().getStrike();
	        double sLong  = sw.getSpread().getSecond().getStrike();

	        // Exclude candidates that reuse either of the current spread's strikes
	        boolean sharesWithCurrent =
	                strikeEq(sShort, currA) || strikeEq(sShort, currB) ||
	                strikeEq(sLong,  currA) || strikeEq(sLong,  currB);
	        if (sharesWithCurrent) continue;

	        // Dedup by normalized pair
	        String key = pairKey(sShort, sLong);
	        if (seen.add(key)) {
	            out.add(sw);
	        }
	    }
	    return out;
	}
	
	/**
	 * Overwrite the position's put/call decision text with the strategic-defense advisor's
	 * conclusion — UNLESS a terminal condition was already set upstream by IronCondorMonitor,
	 * in which case that decision is authoritative and must be preserved.
	 *
	 * Terminal (do-not-override):
	 *  - profit target hit, or
	 *  - CRITICAL edge loss (incl. a structural-drift ACTIONABLE→CRITICAL escalation), which
	 *    IronCondorMonitor has already turned into a forced CLOSE.
	 */
	static void applyDefenseDecision(IronCondorMonitorResponse icmResponse, CondorDefenseDecision decision, CondorRiskSnapshot snapshot) {
		// Terminal decisions already set upstream by IronCondorMonitor — do not override.
		if (icmResponse.isHitTargetProfit() || isCriticalEdgeLossTerminal(icmResponse)) {
			return;
		}
		// Deep, sustained loss is terminal: force a close even though the advisor would
		// GEX-veto and HOLD. Without this a losing position can sit in ACTIONABLE "limbo"
		// for days while a wall it will never reach vetoes every exit (DVN #497 rode
		// -56% -> -156%; C #538 sat a week to -66%). Realizes the stated intent of the
		// PL_DURATION danger floor, which the advisor's veto otherwise defeats.
		if (isDeepLossTerminal(icmResponse)) {
			String closeText = String.format("CLOSE (PL_DURATION %.0f%%)", icmResponse.getCurrentProfitPct());
			if (icmResponse.isHasPutSpread())  icmResponse.setSpreadDecisionPut(closeText);
			if (icmResponse.isHasCallSpread()) icmResponse.setSpreadDecisionCall(closeText);
			icmResponse.setExitTrigger(IronCondorMonitorResponse.ExitTrigger.RISK);
			return;
		}
		icmResponse.setSpreadDecisionPut(buildDecisionText(decision, snapshot, true));
		icmResponse.setSpreadDecisionCall(buildDecisionText(decision, snapshot, false));
	}

	/**
	 * P&L floor at which a position is force-closed regardless of any GEX-wall veto.
	 * Mirrors {@code IronCondorMonitor.PL_DURATION_DANGER_THRESHOLD} (-60% of opening credit):
	 * that floor already elevates risk to DANGER, but the strategic-defense advisor could
	 * still veto the close — this makes the close terminal.
	 */
	static final double DEEP_LOSS_TERMINAL_PCT = -60.0;

	static boolean isDeepLossTerminal(IronCondorMonitorResponse icmResponse) {
		return icmResponse.getCurrentProfitPct() <= DEEP_LOSS_TERMINAL_PCT;
	}

	/**
	 * A confirmed CRITICAL edge loss is a terminal close, exactly as {@code MonitorGexPositions}
	 * treats it. IronCondorMonitor has already set the CLOSE decision (and a structural-drift
	 * escalation may have raised the severity to CRITICAL); the strategic-defense advisor must
	 * not overwrite it.
	 */
	static boolean isCriticalEdgeLossTerminal(IronCondorMonitorResponse icmResponse) {
		return Boolean.TRUE.equals(icmResponse.getEdgeLost())
				&& icmResponse.getEdgeLossSeverity() == EdgeLossSeverity.CRITICAL;
	}

	private static String buildDecisionText( CondorDefenseDecision decision, CondorRiskSnapshot snapshot, boolean isPutSide) {
	    switch (decision) {
	        case HOLD:
	            // If risk is elevated but we still held, this is effectively a veto
	            IronCondorMonitorResponse.RiskLevel risk = isPutSide ? snapshot.getPutRisk() : snapshot.getCallRisk();
	            if (risk.ordinal() >= IronCondorMonitorResponse.RiskLevel.DANGER.ordinal()) {
	                return "HOLD GEX veto";
	            }
	            return "HOLD";

	        case ROLL_PUT:
	            return isPutSide ? "ROLL put risk=" + snapshot.getPutRisk() : "HOLD";

	        case ROLL_CALL:
	            return !isPutSide ? "ROLL call risk=" + snapshot.getCallRisk() : "HOLD";

	        case ROLL_BOTH:
	            return "ROLL both sides";

	        case CLOSE_PUT:
	            return isPutSide ? closeReason(snapshot) : "HOLD";

	        case CLOSE_CALL:
	            return !isPutSide ? closeReason(snapshot) : "HOLD";

	        case CLOSE_BOTH:
	            return closeReason(snapshot);

	        default:
	            return "HOLD";
	    }
	}
	
	private static String closeReason(CondorRiskSnapshot snapshot) {
	    return snapshot.isHitTargetProfit() ? "CLOSE profit target" : "CLOSE risk escalation";
	}
	
	/** Open position id for symbol+exp, or 0 if none (mirrors IronCondorMonitor.getOpenPositionId). */
	private int resolveOpenPositionId(long userId, String symbol, String expDate) {
		String converted = IronCondorMonitor.convertDate(expDate);
		for (SymbolPositions sp : symbolPositionsRepository.findByUserIdAndSymbol(userId, symbol)) {
			for (OrderTxsContainer otc : sp.getPositionContainers()) {
				if ("Open".equalsIgnoreCase(otc.getStatus())
						&& otc.getExpDates() != null && otc.getExpDates().contains(converted)) {
					return otc.getPositionId();
				}
			}
		}
		return 0;
	}

	/**
	 * Returns the nearest monthly expiration (3rd Friday) that is strictly after
	 * the current position's expiration and has at least NEXT_EXP_MIN_DTE days
	 * remaining, or null if none is found.
	 *
	 * Uses the cached expirations endpoint so it adds no extra API calls per position
	 * when multiple positions share the same symbol.
	 */
	private String resolveNextMonthlyExpDate(String symbol, String currentExpDate) {
	    try {
	        ExpirationsWrapper wrapper = cachedOptionExpirations.getOptionExpirations(symbol, false);
	        if (wrapper == null
	                || wrapper.getExpirations() == null
	                || wrapper.getExpirations().getExpiration() == null) {
	            return null;
	        }

	        LocalDate current = LocalDate.parse(currentExpDate);
	        LocalDate today   = LocalDate.now();

	        for (Expiration exp : wrapper.getExpirations().getExpiration()) {
	            if (!exp.isMonthly()) {
	                continue;
	            }
	            LocalDate expDate = LocalDate.parse(exp.getDate());
	            if (!expDate.isAfter(current)) {
	                continue;
	            }
	            long dte = today.until(expDate, java.time.temporal.ChronoUnit.DAYS);
	            if (dte >= NEXT_EXP_MIN_DTE) {
	                return exp.getDate();
	            }
	        }
	    } catch (Exception e) {
	        log.warn("Could not resolve next monthly exp for {}: {}", symbol, e.getMessage());
	    }
	    return null;
	}

	
	private List<PositionItem> orderPositionLegs(List<PositionItem> legs) {
	    if (legs == null || legs.size() <= 1) {
	        return legs;
	    }

	    List<PositionItem> ordered = new ArrayList<>(legs); // <-- make it mutable

	    ordered.sort((a, b) -> {
	        OptionParameters op1 = OccSymbolHelper.decodeOccSymbol(a.getSymbol());
	        OptionParameters op2 = OccSymbolHelper.decodeOccSymbol(b.getSymbol());
	        return Double.compare(op1.getStrike(), op2.getStrike());
	    });

	    return ordered;
	}
	
    private Instant parseTimestamp(String timestamp) {
        try {
            return Instant.parse(timestamp);
        } catch (DateTimeParseException e) {
            throw new IllegalArgumentException("Invalid timestamp format: " + timestamp, e);
        }
    }
}

