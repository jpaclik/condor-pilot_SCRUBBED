package com.jep.condors.data.ordertxs;

import java.util.List;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;


import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Component
@RequiredArgsConstructor
@Slf4j
public class PositionsDataHelper {
	private final SymbolPositionsRepository symbolPositionsRepository;

	// Transactional so the lazy orderTxTableRows collection can be force-initialized within an open
	// session. Callers in a non-transactional / no-OSIV context (e.g. the scheduled debit monitor
	// seam in AnalyzeTastyPositions, which reads getOpeningCredit()) would otherwise hit a
	// LazyInitializationException. The credit path only worked because IronCondorMonitor is itself
	// @Transactional; initializing here makes the helper safe for every caller.
	@Transactional(readOnly = true)
	public OrderTxsContainer getOrderTxsContainer( long userId, String symbol, String expDate ) {
		List<SymbolPositions> spList = symbolPositionsRepository.findByUserIdAndSymbol( userId, symbol);
		String convertedDate = convertDate(expDate);
		for (SymbolPositions sps : spList) {
			for (OrderTxsContainer otContainer : sps.getPositionContainers()) {
				if (otContainer.getStatus().equalsIgnoreCase("Open")
						&& otContainer.getExpDates() != null
						&& otContainer.getExpDates().contains(convertedDate)) {
					// Force lazy init within this transaction so getOpeningCredit()/getTotalProfit()
					// stay readable after the session closes (the returned container is detached).
					otContainer.getOrderTxTableRows().size();
					return otContainer;
				}
			}
		}
		log.error("Could not find OrderTxsContainer for {} {}", symbol, expDate);
		return null;
	}

	// Convert ISO date "2026-07-17" to DB format "7/17/26". Already-converted dates pass through.
	private static String convertDate(String input) {
		if (input == null) return "";
		if (input.contains("/")) return input;
		java.time.LocalDate date = java.time.LocalDate.parse(input,
				java.time.format.DateTimeFormatter.ISO_LOCAL_DATE);
		return date.format(java.time.format.DateTimeFormatter.ofPattern("M/d/yy"));
	}
	
	private boolean containsFutureDate(String str) {
	    if (str == null || str.isBlank()) return false;
	    var fmt = new java.time.format.DateTimeFormatterBuilder()
	            .parseLenient()
	            .appendPattern("M/d/")
	            .appendValueReduced(java.time.temporal.ChronoField.YEAR, 2, 2, 2000)
	            .toFormatter(java.util.Locale.US);
	    var today = java.time.LocalDate.now(java.time.ZoneId.of("America/New_York"));
	    for (String tok : str.split(",")) {
	        try {
	            if (java.time.LocalDate.parse(tok.trim(), fmt).isAfter(today)) return true;
	        } catch (java.time.format.DateTimeParseException ignored) {}
	    }
	    return false;
	}

}
