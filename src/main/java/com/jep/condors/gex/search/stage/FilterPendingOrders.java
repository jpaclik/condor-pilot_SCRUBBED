package com.jep.condors.gex.search.stage;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

import org.springframework.stereotype.Component;

import com.jep.condors.data.orders.OrderRow;
import com.jep.condors.data.orders.OrderRowRepository;
import com.jep.condors.gex.open.UiSpreadCandidateRow;
import com.jep.condors.gex.search.stage.support.AbstractSearchStage;
import com.jep.condors.gex.search.stage.support.StageResult;
import com.jep.tw.shared.data.AccountContext;
import com.jep.tw.shared.service.tasty.GetOrders;
import com.jep.tw.shared.service.tasty.OrderType;
import com.jep.tw.shared.service.tasty.orders.request.Order;
import com.jep.tw.shared.service.tasty.orders.response.MultipleOrdersResponse;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * Removes candidates that already have an active pending limit order at Tastytrade
 * for the same symbol and expiration. Prevents duplicate or conflicting entries.
 *
 * For live accounts: queries the Tastytrade orders API.
 * For paper/bot accounts: checks OrderRow records with status='Active'.
 *
 * Runs after FilterOpenPositionSide (stageOrder=9), before FilterRegimeConflicts (stageOrder=11).
 */
@Component
@Slf4j
@RequiredArgsConstructor
public class FilterPendingOrders extends AbstractSearchStage {

    private final OrderRowRepository orderRowRepository;
    private final GetOrders getOrders;

    @Override
    public String stageKey() { return "filter-pending-orders"; }

    @Override
    public String stageTitle() { return "Filter Pending Orders"; }

    @Override
    public int stageOrder() { return 10; }

    @Override
    protected void executeStage(SearchLedger ledger, StageResult result) {
        List<UiSpreadCandidateRow> rows = ledger.getUiRows();
        if (rows == null || rows.isEmpty()) {
            result.setSummary("No rows — nothing to filter");
            return;
        }

        AccountContext ctx = ledger.getAccountContext();
        String expirationDate = ledger.getExpirationDate(); // ISO "2026-07-17"

        Set<String> blockedSymbols = ctx.isPaperMoney()
                ? pendingSymbolsPaper(ctx.userId(), expirationDate)
                : pendingSymbolsLive(expirationDate);

        if (blockedSymbols.isEmpty()) {
            result.setData(rows);
            result.setSummary(rows.size() + " rows — no pending orders");
            return;
        }

        List<UiSpreadCandidateRow> filtered = rows.stream()
                .filter(row -> {
                    if (blockedSymbols.contains(row.getSymbol())) {
                        log.info("PENDING_ORDER blocking {} {} — active order exists",
                                row.getSymbol(), row.getPositionType());
                        return false;
                    }
                    return true;
                })
                .toList();

        int removed = rows.size() - filtered.size();
        ledger.setUiRows(filtered);
        result.setData(filtered);
        result.funnel("rows", filtered.size());
        result.setSummary("After pending-order filter: " + filtered.size() + " rows (" + removed + " blocked)");
    }

    private Set<String> pendingSymbolsPaper(long userId, String expirationDate) {
        Set<String> blocked = new HashSet<>();
        try {
            for (OrderRow row : orderRowRepository.findByUserId(userId)) {
                if (!"Active".equalsIgnoreCase(row.getStatus())) continue;
                Order o = row.getOrderObject();
                if (o == null || o.getLegs() == null || o.getLegs().isEmpty()) continue;
                if (expirationDate.equals(o.expirationDate())) {
                    blocked.add(o.getUnderlyingSymbol());
                }
            }
        } catch (Exception e) {
            log.warn("PENDING_ORDER paper lookup failed: {}", e.getMessage());
        }
        return blocked;
    }

    private Set<String> pendingSymbolsLive(String expirationDate) {
        Set<String> blocked = new HashSet<>();
        try {
            MultipleOrdersResponse resp = getOrders.getAllOrders(OrderType.Live);
            if (resp == null || resp.getData() == null) return blocked;
            for (Order o : resp.getData().getItems()) {
                if (!o.isWorkingPhase() && !o.isSubmissionPhase()) continue;
                if (o.getLegs() == null || o.getLegs().isEmpty()) continue;
                if (expirationDate.equals(o.expirationDate())) {
                    blocked.add(o.getUnderlyingSymbol());
                    log.debug("PENDING_ORDER live {} {} flagged", o.getUnderlyingSymbol(), o.expirationDate());
                }
            }
        } catch (Exception e) {
            log.warn("PENDING_ORDER live lookup failed: {}", e.getMessage());
        }
        return blocked;
    }
}
