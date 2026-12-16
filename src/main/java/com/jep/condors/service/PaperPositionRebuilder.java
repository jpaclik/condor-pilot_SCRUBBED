package com.jep.condors.service;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.stereotype.Service;

import com.jep.condors.data.ordertxs.OrderTxTableRow;
import com.jep.condors.data.ordertxs.OrderTxsContainer;
import com.jep.condors.data.ordertxs.SymbolPositions;
import com.jep.condors.data.ordertxs.SymbolPositionsRepository;
import com.jep.tw.shared.data.tasty.positions.PositionItem;
import com.jep.tw.shared.data.tasty.transactions.TastyTransactionItem;
import com.jep.tw.shared.service.tradier.marketdata.OptionParameters;
import com.jep.tw.shared.service.tradier.trading.OccSymbolHelper;

import jakarta.transaction.Transactional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * Rebuilds the current open position legs for a paper-money user from stored
 * OrderTxTableRow / TastyTransactionItem records, returning the same
 * List<List<PositionItem>> shape that GetAccountPositions.groupLegsIntoPositions()
 * returns for real accounts.
 *
 * Must be @Transactional so that Hibernate's lazy collections (orderTxTableRows,
 * tastyTxItems) are accessible within a single session.
 */
@Service
@Slf4j
@RequiredArgsConstructor
public class PaperPositionRebuilder {

    private final SymbolPositionsRepository symbolPositionsRepository;

    @Transactional
    public List<List<PositionItem>> rebuildCurrentPositions(long userId) {

        List<List<PositionItem>> result = new ArrayList<>();

        List<SymbolPositions> allSymbol =
                symbolPositionsRepository.findByUserId(userId);

        for (SymbolPositions sp : allSymbol) {

            for (OrderTxsContainer container : sp.getPositionContainers()) {

                if ("Closed".equalsIgnoreCase(container.getStatus())) {
                    continue;
                }

                // Replay open/close actions to find currently-open legs
                // Key: OCC symbol, Value: direction ("Short"/"Long")
                Map<String, String> openLegs = new LinkedHashMap<>();
                Map<String, Integer> openQty  = new LinkedHashMap<>();

                List<OrderTxTableRow> rows = new ArrayList<>(container.getOrderTxTableRows());
                rows.sort(Comparator.comparingLong(OrderTxTableRow::getOrderId));

                for (OrderTxTableRow row : rows) {
                    if (row.getTastyTxItems() == null) continue;
                    for (TastyTransactionItem item : row.getTastyTxItems()) {
                        if (item == null || item.getAction() == null || item.getSymbol() == null) {
                            continue;
                        }
                        String action = item.getAction().toLowerCase();
                        String occ = item.getSymbol();
                        if (action.contains("to open")) {
                            openLegs.put(occ, action.startsWith("sell") ? "Short" : "Long");
                            int qty = item.getQuantity() != null
                                    ? item.getQuantity().abs().intValue()
                                    : 1;
                            openQty.put(occ, qty);
                        } else if (action.contains("to close")) {
                            openLegs.remove(occ);
                            openQty.remove(occ);
                        }
                    }
                }

                if (openLegs.isEmpty()) {
                    log.debug("PaperRebuild: container posId={} symbol={} has no open legs — skipping",
                            container.getPositionId(), sp.getSymbol());
                    continue;
                }

                List<PositionItem> legs = new ArrayList<>();
                for (Map.Entry<String, String> entry : openLegs.entrySet()) {
                    String occ = entry.getKey();
                    String direction = entry.getValue();

                    PositionItem pi = new PositionItem();
                    pi.setSymbol(occ);
                    pi.setUnderlyingSymbol(sp.getSymbol());
                    pi.setQuantityDirection(direction);
                    pi.setQuantity(openQty.getOrDefault(occ, 1));
                    pi.setInstrumentType("Equity Option");

                    try {
                        OptionParameters params = OccSymbolHelper.decodeOccSymbol(occ);
                        if (params != null) {
                            // expDate is "YYYY-MM-DD"; AnalyzeTastyPositions.parseTimestamp()
                            // expects ISO-8601 instant format
                            pi.setExpiresAt(params.getExpDate() + "T20:00:00.000+00:00");
                        }
                    } catch (Exception e) {
                        log.warn("PaperRebuild: cannot decode OCC symbol {} — expiresAt will be null", occ);
                    }

                    legs.add(pi);
                }

                log.debug("PaperRebuild: posId={} symbol={} → {} open legs",
                        container.getPositionId(), sp.getSymbol(), legs.size());
                result.add(legs);
            }
        }

        log.debug("PaperRebuild: returning {} open position groups", result.size());
        return result;
    }
}
