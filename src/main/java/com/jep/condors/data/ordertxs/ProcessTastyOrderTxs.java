package com.jep.condors.data.ordertxs;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

import org.springframework.stereotype.Service;

import com.jep.condors.data.orders.OrderRow;
import com.jep.condors.data.orders.OrderRowRepository;
import com.jep.tw.shared.data.AccountContext;
import com.jep.tw.shared.data.tasty.transactions.TastyTransactionItem;
import com.jep.tw.shared.data.tasty.transactions.TastyTransactionsResponse;
import com.jep.tw.shared.service.tasty.GetAccountTransactions;
import com.jep.tw.shared.service.tasty.orders.request.Leg;

import jakarta.transaction.Transactional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Service
@Slf4j
@RequiredArgsConstructor
public class ProcessTastyOrderTxs {

	private final SymbolPositionsRepository symbolPositionsRepository;
	private final ArrangePositions arrangePositions;
	private final GetAccountTransactions getAccountTransactions;
	private final OrderRowRepository orderRowRepository;
	
	/*
	 * Tasty only returns 250 records for a GET /transactions call. So we'll make a first pass
	 * to get a list of all the symbols we need. Then call GET /transactions/{symbol} for each
	 * of those symbols and feed each response to ArrangePositions service. 
	 */
	@Transactional
	public void process(AccountContext ctx) {
		if (ctx.isPaperMoney()) {
			processPaper(ctx);
			return;
		}
		// Make the first pass to get a list of symbols
		TastyTransactionsResponse transactions = getAccountTransactions.getAccountTransactions( ctx.orderType());
		if( transactions == null ) {
			log.info("Skipped transactions polling because GET /transactions returned null");
			return;
		}

		List<String> underlyingSymbols = transactions.getData().getItems()
				.stream()
			    .map(TastyTransactionItem::getUnderlyingSymbol)
			    .filter(Objects::nonNull)
			    .map(String::trim)
			    .filter(s -> !s.isEmpty())
			    .distinct()
			    .collect(Collectors.toList());

		/*
		 * For each symbol, call GET /transactions/{symbol} and feed the response to ArrangePositions service.
		 */
		for( String aSymbol : underlyingSymbols ) {
			TastyTransactionsResponse symbolTxs = getAccountTransactions.getOptionTransactionsForSymbol( ctx.orderType(), aSymbol );
			if( symbolTxs == null ) {
				log.info( String.format("Skipped transactions for %s because GET /transactions/{symbol} returned null", aSymbol));
				continue;
			}

			List<SymbolPositions> symbolPositionsList = symbolPositionsRepository.findByUserIdAndSymbol( ctx.userId(), aSymbol);
			// Should only be one per symbol
			if( symbolPositionsList.size() > 1 ) {
				log.error("Query returned more than one SymbolPositions for " + aSymbol );
				continue;
			}
			// create new SymbolPositions here...
			else if( symbolPositionsList.size() == 0 ) {
				SymbolPositions newSP = new SymbolPositions( ctx.userId(), aSymbol );	// Make a copy to potentially modify
				boolean newTxs = arrangePositions.processTastyTxItems( symbolTxs.getData().getItems(), newSP );
				if( newTxs ) {
					log.debug("Adding new symbol to symbol_positions DB table: " + aSymbol);
					symbolPositionsRepository.save( newSP );
				}
			}
			else {
				SymbolPositions activeSP = symbolPositionsList.get(0);	// Make a copy to potentially modify
				boolean newTxs = arrangePositions.processTastyTxItems( symbolTxs.getData().getItems(), activeSP );
				if( newTxs ) {
					log.debug("arrangePositions.processTastyTxItems() reported change(s) for: " + aSymbol);
					symbolPositionsRepository.save( activeSP );
				}
			}
		}
	}

	/* ----------------------------------------------------------------
	 * Paper trading: build synthetic TastyTransactionItems from the
	 * filled OrderRow records already in the DB, then feed them through
	 * the same ArrangePositions logic as the real path.
	 * ---------------------------------------------------------------- */

	private void processPaper(AccountContext ctx) {

	    List<OrderRow> filledRows =
	            orderRowRepository.findByUserIdAndStatus(ctx.userId(), "Filled");

	    if (filledRows.isEmpty()) {
	        log.debug("processPaper: no filled paper rows found");
	        return;
	    }

	    // Group synthetic TastyTransactionItems by underlying symbol
	    Map<String, List<TastyTransactionItem>> bySymbol = new HashMap<>();

	    for (OrderRow row : filledRows) {

	        var order = row.getOrderObject();
	        if (order == null || order.getLegs() == null || order.getLegs().isEmpty()) continue;

	        // Get the synthetic order ID stamped in Phase 1
	        long syntheticOrderId = row.getPricingAttempts().stream()
	                .mapToLong(a -> a.getTastyOrderId())
	                .filter(id -> id != 0)
	                .findFirst()
	                .orElse(0L);

	        if (syntheticOrderId == 0) {
	            log.warn("processPaper: filled row id={} has no synthetic orderId — skipping", row.getId());
	            continue;
	        }

	        String symbol = order.getUnderlyingSymbol();
	        if (symbol == null || symbol.isBlank()) continue;

	        List<TastyTransactionItem> items =
	                bySymbol.computeIfAbsent(symbol, k -> new ArrayList<>());

	        List<Leg> legs = order.getLegs();
	        String priceEffect = order.getPriceEffect(); // "Credit" or "Debit"

	        for (int i = 0; i < legs.size(); i++) {
	            Leg leg = legs.get(i);
	            TastyTransactionItem item = new TastyTransactionItem();
	            item.setOrderId(syntheticOrderId);
	            item.setUnderlyingSymbol(symbol);
	            item.setSymbol(leg.getSymbol());     // OCC-format option symbol
	            item.setAction(leg.getAction());     // "Sell to Open", "Buy to Close", etc.
	            item.setValueEffect(priceEffect);    // sign for orderPrice summing

	            // Put the full spread price only on the first leg; zero the rest.
	            // OrderTxsGroup.getOrderPrice() sums (price * sign * qty), so the
	            // first-leg carries the whole net credit/debit correctly.
	            if (i == 0) {
	                try {
	                    item.setPrice(new BigDecimal(order.getPrice()));
	                } catch (NumberFormatException ex) {
	                    item.setPrice(BigDecimal.ZERO);
	                }
	            } else {
	                item.setPrice(BigDecimal.ZERO);
	            }

	            item.setQuantity(BigDecimal.valueOf(Math.abs(leg.getQuantity())));
	            items.add(item);
	        }
	    }

	    // Feed each symbol through ArrangePositions — identical to real path
	    for (Map.Entry<String, List<TastyTransactionItem>> entry : bySymbol.entrySet()) {

	        String aSymbol = entry.getKey();
	        List<TastyTransactionItem> items = entry.getValue();

	        List<SymbolPositions> symbolPositionsList =
	                symbolPositionsRepository.findByUserIdAndSymbol(ctx.userId(), aSymbol);

	        if (symbolPositionsList.size() > 1) {
	            log.error("processPaper: more than one SymbolPositions for {}", aSymbol);
	            continue;
	        } else if (symbolPositionsList.isEmpty()) {
	            SymbolPositions newSP = new SymbolPositions(ctx.userId(), aSymbol);
	            if (arrangePositions.processTastyTxItems(items, newSP)) {
	                symbolPositionsRepository.save(newSP);
	                log.debug("processPaper: created SymbolPositions for {}", aSymbol);
	            }
	        } else {
	            SymbolPositions activeSP = symbolPositionsList.get(0);
	            if (arrangePositions.processTastyTxItems(items, activeSP)) {
	                symbolPositionsRepository.save(activeSP);
	                log.debug("processPaper: updated SymbolPositions for {}", aSymbol);
	            }
	        }
	    }
	}
}
