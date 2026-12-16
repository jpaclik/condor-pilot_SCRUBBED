package com.jep.condors.service;

import java.text.DecimalFormat;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jep.condors.data.ordertxs.OrderTxsContainer;
import com.jep.condors.data.ordertxs.OrderTxTableRow;
import com.jep.condors.data.ordertxs.PositionsDataHelper;
import com.jep.condors.data.ordertxs.SymbolPositions;
import com.jep.condors.data.ordertxs.SymbolPositionsRepository;
import com.jep.condors.gex.defence.IronCondorMonitorResponse;
import com.jep.condors.gex.defence.IronCondorMonitorResponseRepository;
import com.jep.condors.gex.entry.regime.MarketRegimeService;
import com.jep.condors.orders.CloseOptions;
import com.jep.tw.shared.data.AccountContext;
import com.jep.tw.shared.data.SessionBean;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/*
 * Generates Tabulator table rows for positionsDashboard.js in response to url /get-positions-dashboard-data
 */

@Service
@RequiredArgsConstructor
@Slf4j
public class GenerateOpenPositionsTableData {
	
	private final AnalyzeTastyPositions analyzeTastyPositions;
	private final PositionsDataHelper positionsDataHelper;
	private final MarketRegimeService marketRegimeService;
	private final SessionBean sessionBean;
	private final SymbolPositionsRepository symbolPositionsRepository;
	private final IronCondorMonitorResponseRepository monitorResponseRepository;

	@Value("${app.market-hours-gate.enabled:true}")
	private boolean marketHoursGateEnabled;

	private static final ZoneId ET = ZoneId.of("America/New_York");
	private static final LocalTime MARKET_START = LocalTime.of(9, 0);
	private static final LocalTime MARKET_END   = LocalTime.of(16, 30);

	public String generate() {
		return generate(sessionBean.getUserId(), AccountContext.from(sessionBean));
	}

	@Transactional(readOnly = true)
	public String generate(long userId, AccountContext ctx) {
		boolean isBotUserId = userId >= com.jep.condors.bot.BotEntity.BOT_USER_ID_BASE;
		if (isBotUserId) {
			return generateFromDb(userId);
		}
    	if (marketHoursGateEnabled) {
	    	LocalTime etNow = ZonedDateTime.now(ET).toLocalTime();
	    	if (etNow.isBefore(MARKET_START) || etNow.isAfter(MARKET_END)) {
	    	    log.debug("get-positions-dashboard-data: market closed, skipping live analysis");
	    	    return "[]";
	    	}
    	}

    	List<Map<String, Object>> tableData = new ArrayList<>();
    	List<IronCondorMonitorResponse> responses = analyzeTastyPositions.processPositions(true, ctx);
    	for (IronCondorMonitorResponse resp : responses) {
			Map<String, Object> row = new HashMap<>();
			row.put("symbol", resp.getUnderlyingSymbol()); // Add symbol if available
			row.put("userId", userId);
			row.put("currentUnderlyingPrice", String.format("$%4.2f", resp.getCurrentUnderlyingPrice()));
			row.put("expDate", resp.getExpDate());
			row.put("numContracts", resp.getNumberContracts());
			row.put("dte", String.format("%s (%d DTE)", formatDateWithoutYear( resp.getExpDate()), resp.getDte()));
			String strikeList = "";

			DecimalFormat df = new DecimalFormat(".00");
			if( resp.isHasPutSpread()) {
				strikeList = String.format("%s/%s/", resp.getLongPutOption().formattedStrike(), resp.getShortPutOption().formattedStrike());
				
				// Put leg metrics
				row.put("greeksPut", df.format( resp.getDeltaPut()) + "/" + df.format( resp.getThetaPut()));
				row.put("otmPercentPut", dblFormat(resp.getOtmPercentPut()));
				row.put("spreadValuePut", "$" + dblFormat(resp.getSpreadValuePut()));
				
				row.put("decisionPut", resp.getSpreadDecisionPut());
				if ("HOLD".equals(resp.getSpreadDecisionPut())
				        && resp.getPutRisk() == IronCondorMonitorResponse.RiskLevel.WARN) {

				    row.put(
				        "decisionPut",
				        "HOLD – WARN: Δ="
				            + String.format("%.2f", Math.abs(resp.getDeltaPut()))
				            + ", OTM="
				            + String.format("%.2f", resp.getOtmPercentPut())
				            + "%"
				    );
				}
			}
			
			if( resp.isHasCallSpread()) {
				strikeList += String.format("%s/%s/", resp.getShortCallOption().formattedStrike(), resp.getLongCallOption().formattedStrike());

				// Call leg metrics
				row.put("greeksCall",  df.format( resp.getDeltaCall()) + "/" + df.format( resp.getThetaCall()));
				row.put("otmPercentCall", dblFormat(resp.getOtmPercentCall()));
				row.put("spreadValueCall", "$" + dblFormat(resp.getSpreadValueCall()));

				row.put("decisionCall", resp.getSpreadDecisionCall());
				if ("HOLD".equals(resp.getSpreadDecisionCall())
				        && resp.getCallRisk() == IronCondorMonitorResponse.RiskLevel.WARN) {

				    row.put(
				        "decisionCall",
				        "HOLD – WARN: Δ="
				            + String.format("%.2f", Math.abs(resp.getDeltaCall()))
				            + ", OTM="
				            + String.format("%.2f", resp.getOtmPercentCall())
				            + "%"
				    );
				}
			}
			
			// --------------------------------------------------
			// System-recommended action (explicit)
			// --------------------------------------------------
			String recommendedAction = "HOLD";

			if ("CLOSE".equalsIgnoreCase(resp.getSpreadDecisionPut())
			        || "CLOSE".equalsIgnoreCase(resp.getSpreadDecisionCall())) {
			    recommendedAction = "CLOSE";
			} else if ("ROLL".equalsIgnoreCase(resp.getSpreadDecisionPut())
			        || "ROLL".equalsIgnoreCase(resp.getSpreadDecisionCall())) {
			    recommendedAction = "ROLL";
			}

			row.put("recommendedAction", recommendedAction);

			// --------------------------------------------------
			// Price previews (simple, conservative estimates)
			// --------------------------------------------------
			if ("CLOSE".equals(recommendedAction)) {
			    double closeVal =
			            resp.isHasPutSpread()
			                ? resp.getSpreadValuePut()
			                : resp.getSpreadValueCall();

			    row.put(
			        "closePricePreview",
			        String.format("$%.2f %s",
			            closeVal,
			            closeVal >= 0 ? "debit" : "credit")
			    );
			}

			if ("ROLL".equals(recommendedAction)) {
			    // Placeholder until you add real roll pricing
			    row.put("rollPricePreview", "Preview available");
			}
			
			row.put("strikeCombo", strikeList.substring(0, strikeList.length()-1));
			row.put("currentProfit", "$" + String.format("%4.2f (%3.0f%%)", resp.getCurrentProfitDollars(), resp.getCurrentProfitPct()));
			row.put("currentProfitPct", resp.getCurrentProfitPct());
			if (resp.getDte() <= 21) {
			    row.put("profitTarget", "DTE gate");
			    row.put("profitTargetPct", 0);
			} else {
			    float profitTargetFraction = CloseOptions.profitTargetForDte(resp.getDte());
			    row.put("profitTarget", String.format("%.0f%%", profitTargetFraction * 100));
			    row.put("profitTargetPct", profitTargetFraction * 100);
			}
			row.put("positionId", resp.getPositionId());
			
			OrderTxsContainer otContainer = positionsDataHelper.getOrderTxsContainer(userId, resp.getUnderlyingSymbol(), resp.getExpDate());
			if( otContainer != null ) {
				row.put("txsTotal", String.format("$%4.2f", 100*otContainer.getTotalProfit()));
				row.put("numberTransactions", otContainer.getNumberTransactions());
			}
			
			row.put("overallRisk", resp.getOverallRisk().name());
			row.put("putRisk", resp.getPutRisk().name());
			row.put("callRisk", resp.getCallRisk().name());
			row.put("hasPutSpread",  resp.isHasPutSpread());
			row.put("hasCallSpread", resp.isHasCallSpread());
			
			// CLOSE preview (existing spread value)
			row.put("closePricePreview",
			    "≈ " + (resp.isHasPutSpread()
			        ? "$" + dblFormat(resp.getSpreadValuePut())
			        : "$" + dblFormat(resp.getSpreadValueCall()))
			);

			// ROLL preview placeholder (until real preview logic exists)
			row.put("rollPricePreview", "preview");

			tableData.add(row);

		}
        try {
			return new ObjectMapper().writeValueAsString(tableData);
		} catch (JsonProcessingException e) {
			e.printStackTrace();
		}
		return null;
    }
	
	private String dblFormat( double value ) {
		return String.format("%4.2f", value);
	}
	
	public String generateSummary() {
		return generateSummary(sessionBean.getUserId(), AccountContext.from(sessionBean));
	}

	public String generateSummary(long userId, AccountContext ctx) {
		boolean isBotUserId = userId >= com.jep.condors.bot.BotEntity.BOT_USER_ID_BASE;
		if (!isBotUserId && marketHoursGateEnabled) {
			LocalTime etNow = ZonedDateTime.now(ET).toLocalTime();
			if (etNow.isBefore(MARKET_START) || etNow.isAfter(MARKET_END)) {
				return "{}";
			}
		}

		List<IronCondorMonitorResponse> responses = analyzeTastyPositions.processPositions(true, ctx);

		int icCount = 0, putCount = 0, callCount = 0;
		int dangerCount = 0, warnCount = 0, okCount = 0;
		double netDelta = 0, netThetaDaily = 0, netVega = 0, unrealizedPnl = 0;

		for (IronCondorMonitorResponse resp : responses) {
			boolean hasPut  = resp.isHasPutSpread();
			boolean hasCall = resp.isHasCallSpread();
			int contracts   = resp.getNumberContracts();

			if (hasPut && hasCall) icCount++;
			else if (hasPut)       putCount++;
			else                   callCount++;

			switch (resp.getOverallRisk()) {
				case DANGER -> dangerCount++;
				case WARN   -> warnCount++;
				default     -> okCount++;
			}

			// Short-leg deltas are raw option deltas (put: negative, call: positive).
			// Being SHORT flips the sign: net position delta = -optionDelta × contracts.
			if (hasPut)  netDelta      += -resp.getDeltaPut()  * contracts;
			if (hasCall) netDelta      += -resp.getDeltaCall() * contracts;

			// Option thetas are negative; short position earns that decay daily.
			// × 100 converts per-share to dollars.
			if (hasPut)  netThetaDaily += -resp.getThetaPut()  * contracts * 100.0;
			if (hasCall) netThetaDaily += -resp.getThetaCall() * contracts * 100.0;

			// Vega: option vega is positive; short position has negative vega exposure.
			// × 100 converts per-share to dollars per 1-point IV move.
			if (hasPut)  netVega += -resp.getVegaPut()  * contracts * 100.0;
			if (hasCall) netVega += -resp.getVegaCall() * contracts * 100.0;

			unrealizedPnl += resp.getCurrentProfitDollars();
		}

		int total = responses.size();
		Map<String, Object> s = new HashMap<>();
		s.put("totalPositions", total);
		s.put("icCount",        icCount);
		s.put("putCount",       putCount);
		s.put("callCount",      callCount);
		s.put("dangerCount",    dangerCount);
		s.put("warnCount",      warnCount);
		s.put("okCount",        okCount);
		s.put("netDelta",       String.format("%+.2f", netDelta));
		s.put("netThetaDaily",  String.format("%+.2f", netThetaDaily));
		s.put("netVega",        String.format("%+.2f", netVega));
		s.put("unrealizedPnl",  String.format("%+.2f", unrealizedPnl));

		MarketRegimeService.VixLevel vix = null;
		try { vix = marketRegimeService.getVixLevel(); } catch (Exception e) { log.warn("VIX fetch failed: {}", e.getMessage()); }
		s.put("vixSpot",   vix != null ? String.format("%.1f", vix.spot())   : "—");
		s.put("vixBucket", vix != null ? vix.bucket() : "—");

		try {
			return new ObjectMapper().writeValueAsString(s);
		} catch (JsonProcessingException e) {
			log.error("generateSummary serialization failed", e);
			return "{}";
		}
	}

	private String formatDateWithoutYear(String dateString) {
        LocalDate date = LocalDate.parse(dateString, DateTimeFormatter.ofPattern("yyyy-MM-dd"));
        DateTimeFormatter formatter = DateTimeFormatter.ofPattern("MMM d");
        return date.format(formatter);
    }

	/**
	 * Builds position rows directly from DB for bot accounts.
	 * Each open OrderTxsContainer gets its own row, so multiple positions
	 * in the same symbol are all visible with their actual strikes.
	 * No live market data is used — defense monitoring is unaffected.
	 */
	private String generateFromDb(long userId) {
		List<Map<String, Object>> tableData = new ArrayList<>();

		for (SymbolPositions sp : symbolPositionsRepository.findByUserId(userId)) {
			for (OrderTxsContainer container : sp.getPositionContainers()) {
				if (!"Open".equalsIgnoreCase(container.getStatus())) continue;

				Map<String, Object> row = new HashMap<>();
				row.put("symbol", container.getSymbol());
				row.put("userId", userId);
				row.put("positionId", container.getPositionId());

				// Expiration & DTE — expDates stored as "7/17/26" (M/d/yy)
				String dteDisplay = formatDteFromExpDates(container.getExpDates());
				row.put("dte", dteDisplay);
				row.put("expDate", container.getExpDates());

				// Profit target — derived from DTE alone, no live data needed
				long dte = computeDteFromExpDates(container.getExpDates());
				if (dte <= 21) {
					row.put("profitTarget",    "DTE gate");
					row.put("profitTargetPct", 0);
				} else {
					float targetFraction = CloseOptions.profitTargetForDte((int) dte);
					row.put("profitTarget",    String.format("%.0f%%", targetFraction * 100));
					row.put("profitTargetPct", targetFraction * 100);
				}

				// Strikes, contracts, and type — parsed from the first OPEN legsSummary
				OrderTxTableRow openRow = container.getOrderTxTableRows().stream()
						.filter(r -> r != null && "open".equalsIgnoreCase(r.getComment()))
						.findFirst().orElse(null);

				if (openRow != null && openRow.getLegsSummary() != null) {
					parseLegsSummaryIntoRow(openRow.getLegsSummary(), row);
				}

				// Opening credit in dollars
				row.put("txsTotal", String.format("$%.2f", 100 * container.getOpeningCredit()));

				// Enrich with latest monitor response (Greeks, OTM%, spread value, decisions, risk)
				enrichFromMonitor(container.getPositionId(), row);

				tableData.add(row);
			}
		}

		try {
			return new ObjectMapper().writeValueAsString(tableData);
		} catch (JsonProcessingException e) {
			log.error("generateFromDb serialization failed", e);
			return "[]";
		}
	}

	/**
	 * Looks up the most recent IronCondorMonitorResponse for this position and copies
	 * live Greeks, OTM%, spread values, decisions, P&L, and risk into the row map.
	 * Falls back to "OK" risk defaults if no monitor record exists yet.
	 */
	private void enrichFromMonitor(long positionId, Map<String, Object> row) {
		IronCondorMonitorResponse m = monitorResponseRepository
				.findTopByPositionIdOrderByCapturedAtDesc(positionId);

		if (m == null) {
			row.put("overallRisk", "OK");
			row.put("putRisk",     "OK");
			row.put("callRisk",    "OK");
			return;
		}

		DecimalFormat df = new DecimalFormat(".00");

		if (m.isHasPutSpread()) {
			row.put("greeksPut",    df.format(m.getDeltaPut()) + "/" + df.format(m.getThetaPut()));
			row.put("otmPercentPut",  dblFormat(m.getOtmPercentPut()));
			row.put("spreadValuePut", "$" + dblFormat(m.getSpreadValuePut()));
			String dec = m.getSpreadDecisionPut();
			if ("HOLD".equals(dec) && m.getPutRisk() == IronCondorMonitorResponse.RiskLevel.WARN) {
				dec = "HOLD – WARN: Δ=" + String.format("%.2f", Math.abs(m.getDeltaPut()))
						+ ", OTM=" + String.format("%.2f", m.getOtmPercentPut()) + "%";
			}
			row.put("decisionPut", dec);
		}

		if (m.isHasCallSpread()) {
			row.put("greeksCall",    df.format(m.getDeltaCall()) + "/" + df.format(m.getThetaCall()));
			row.put("otmPercentCall",  dblFormat(m.getOtmPercentCall()));
			row.put("spreadValueCall", "$" + dblFormat(m.getSpreadValueCall()));
			String dec = m.getSpreadDecisionCall();
			if ("HOLD".equals(dec) && m.getCallRisk() == IronCondorMonitorResponse.RiskLevel.WARN) {
				dec = "HOLD – WARN: Δ=" + String.format("%.2f", Math.abs(m.getDeltaCall()))
						+ ", OTM=" + String.format("%.2f", m.getOtmPercentCall()) + "%";
			}
			row.put("decisionCall", dec);
		}

		row.put("currentUnderlyingPrice", String.format("$%4.2f", m.getCurrentUnderlyingPrice()));
		row.put("currentProfitPct", m.getCurrentProfitPct());
		row.put("currentProfit", String.format("$%4.2f (%3.0f%%)",
				m.getCurrentProfitDollars(), m.getCurrentProfitPct()));

		String recommended = "HOLD";
		if ("CLOSE".equalsIgnoreCase(m.getSpreadDecisionPut())
				|| "CLOSE".equalsIgnoreCase(m.getSpreadDecisionCall())) {
			recommended = "CLOSE";
		} else if ("ROLL".equalsIgnoreCase(m.getSpreadDecisionPut())
				|| "ROLL".equalsIgnoreCase(m.getSpreadDecisionCall())) {
			recommended = "ROLL";
		}
		row.put("recommendedAction", recommended);

		row.put("overallRisk", m.getOverallRisk().name());
		row.put("putRisk",     m.getPutRisk().name());
		row.put("callRisk",    m.getCallRisk().name());
	}

	/**
	 * Parses the legsSummary string (e.g. "-1 Jul 17 220 P STO\n 1 Jul 17 210 P BTO")
	 * and populates: strikeCombo, numContracts, hasPutSpread, hasCallSpread.
	 */
	private void parseLegsSummaryIntoRow(String legsSummary, Map<String, Object> row) {
		String shortStrike = null;
		String longStrike  = null;
		boolean isCall = false;
		int qty = 1;

		for (String line : legsSummary.split("\n")) {
			String[] parts = line.trim().split("\\s+");
			// parts: [qty, month, day, strike, C|P, action]  (6 tokens)
			if (parts.length < 6) continue;

			try {
				int lineQty = Math.abs(Integer.parseInt(parts[0]));
				if (lineQty > qty) qty = lineQty; // take the highest (should all match)
				String cp     = parts[4]; // "P" or "C"
				String action = parts[5]; // "STO", "BTO", "STC", "BTC"
				isCall = "C".equalsIgnoreCase(cp);

				if ("STO".equalsIgnoreCase(action)) {
					shortStrike = parts[3];
				} else if ("BTO".equalsIgnoreCase(action)) {
					longStrike = parts[3];
				}
			} catch (NumberFormatException ignored) {}
		}

		if (shortStrike != null && longStrike != null) {
			row.put("strikeCombo", shortStrike + "/" + longStrike);
		}
		row.put("numContracts",  qty);
		row.put("hasPutSpread",  !isCall);
		row.put("hasCallSpread", isCall);
	}

	/**
	 * Converts expDates ("7/17/26") to "Jul 17 (N DTE)" display string.
	 */
	private String formatDteFromExpDates(String expDates) {
		if (expDates == null || expDates.isBlank()) return "—";
		String first = expDates.split(",")[0].trim();
		try {
			DateTimeFormatter fmt = DateTimeFormatter.ofPattern("M/d/yy");
			LocalDate expDate = LocalDate.parse(first, fmt);
			long dte = ChronoUnit.DAYS.between(LocalDate.now(), expDate);
			DateTimeFormatter monthDay = DateTimeFormatter.ofPattern("MMM d");
			return expDate.format(monthDay) + " (" + dte + " DTE)";
		} catch (Exception e) {
			return first;
		}
	}

	private long computeDteFromExpDates(String expDates) {
		if (expDates == null || expDates.isBlank()) return 45;
		String first = expDates.split(",")[0].trim();
		try {
			LocalDate expDate = LocalDate.parse(first, DateTimeFormatter.ofPattern("M/d/yy"));
			return ChronoUnit.DAYS.between(LocalDate.now(), expDate);
		} catch (Exception e) {
			return 45;
		}
	}

}
