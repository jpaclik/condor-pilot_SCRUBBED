package com.jep.condors.gex.open;

import org.apache.commons.lang3.StringUtils;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import com.jep.condors.gex.maintain.DebitCloseExecutor;
import com.jep.condors.orders.OrderHandlerService;
import com.jep.tw.shared.data.AccountContext;
import com.jep.tw.shared.data.SessionBean;
import com.jep.tw.shared.service.tasty.orders.response.PreviewOrderData;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@RestController
@RequiredArgsConstructor
@Slf4j
public class GexTradeController {

    private final OpenNewPosition openNewPosition;
    private final OrderHandlerService orderHandlerService;
    private final ManualDebitPositionOpener manualDebitPositionOpener;
    private final DebitCloseExecutor debitCloseExecutor;
    private final SessionBean sessionBean;

    @PostMapping(value = "/gex-preview-order", consumes = MediaType.APPLICATION_JSON_VALUE)
    public PreviewOrderData previewOrder(@RequestBody PreviewOrderClientData pocData) {
        return openNewPosition.previewOrder(pocData);
    }

    /**
     * Open a directional DEBIT vertical from the candidate table's "Open" button (paper only).
     * Separate from the credit preview/trigger flow: a debit is a synthetic paper fill that never
     * touches the Tasty API or the credit smart-pricing engine. Strikes arrive as "sold/bought".
     */
    @PostMapping(value = "/gex-open-debit", consumes = MediaType.APPLICATION_JSON_VALUE,
            produces = MediaType.APPLICATION_JSON_VALUE)
    public ManualDebitPositionOpener.Result openDebit(@RequestBody PreviewOrderClientData pocData) {
        String type = pocData.getPositionType() == null ? "" : pocData.getPositionType().toLowerCase();
        if (!type.contains("debit")) {
            return new ManualDebitPositionOpener.Result(false, "Not a debit row", 0L);
        }
        boolean isCall = type.contains("call");
        String strikesStr = isCall ? pocData.getCallStrikes() : pocData.getPutStrikes();
        if (StringUtils.isEmpty(strikesStr) || !strikesStr.contains("/")) {
            return new ManualDebitPositionOpener.Result(false, "Bad strikes: " + strikesStr, 0L);
        }
        String[] parts = strikesStr.split("/");
        float soldStrike, boughtStrike, midDebit;
        try {
            soldStrike   = Float.parseFloat(parts[0].trim());   // short leg (far OTM)
            boughtStrike = Float.parseFloat(parts[1].trim());   // long leg (near ATM)
            midDebit     = Float.parseFloat(pocData.getLimitPrice().replaceAll("[$,]", "").trim());
        } catch (NumberFormatException | NullPointerException e) {
            return new ManualDebitPositionOpener.Result(false, "Bad numbers: " + e.getMessage(), 0L);
        }
        AccountContext ctx = AccountContext.from(sessionBean);
        Long snapshotId = pocData.getEntryCandidateSnapshotId() > 0 ? pocData.getEntryCandidateSnapshotId() : null;
        log.info("MANUAL_DEBIT_OPEN_REQUEST symbol={} type={} sold@{} bought@{} debit={} contracts={}",
                pocData.getSymbol(), pocData.getPositionType(), soldStrike, boughtStrike, midDebit, pocData.getNumberContracts());
        return manualDebitPositionOpener.open(ctx, pocData.getSymbol(), pocData.getExpirationDate(),
                pocData.getNumberContracts(), soldStrike, boughtStrike, midDebit, isCall, snapshotId);
    }

    /**
     * Close a directional DEBIT vertical from the positions dashboard (paper only). Mirror of
     * /gex-open-debit: a synthetic credit-side close that never touches the Tasty API. Strikes
     * arrive as "sold/bought"; limitPrice carries the current spread mark (exit credit).
     */
    @PostMapping(value = "/gex-close-debit", consumes = MediaType.APPLICATION_JSON_VALUE,
            produces = MediaType.APPLICATION_JSON_VALUE)
    public DebitCloseExecutor.Result closeDebit(@RequestBody PreviewOrderClientData pocData) {
        String type = pocData.getPositionType() == null ? "" : pocData.getPositionType().toLowerCase();
        if (!type.contains("debit")) {
            return new DebitCloseExecutor.Result(false, "Not a debit row", 0L);
        }
        boolean isCall = type.contains("call");
        String strikesStr = isCall ? pocData.getCallStrikes() : pocData.getPutStrikes();
        if (StringUtils.isEmpty(strikesStr) || !strikesStr.contains("/")) {
            return new DebitCloseExecutor.Result(false, "Bad strikes: " + strikesStr, 0L);
        }
        String[] parts = strikesStr.split("/");
        float soldStrike, boughtStrike, exitCredit;
        try {
            soldStrike   = Float.parseFloat(parts[0].trim());   // short leg (far OTM)
            boughtStrike = Float.parseFloat(parts[1].trim());   // long leg (near ATM)
            exitCredit   = Float.parseFloat(pocData.getLimitPrice().replaceAll("[$,]", "").trim());
        } catch (NumberFormatException | NullPointerException e) {
            return new DebitCloseExecutor.Result(false, "Bad numbers: " + e.getMessage(), 0L);
        }
        AccountContext ctx = AccountContext.from(sessionBean);
        log.info("MANUAL_DEBIT_CLOSE_REQUEST posId={} symbol={} type={} sold@{} bought@{} exitCredit={}",
                pocData.getPositionId(), pocData.getSymbol(), pocData.getPositionType(), soldStrike, boughtStrike, exitCredit);
        return debitCloseExecutor.close(ctx, pocData.getPositionId(), pocData.getSymbol(),
                pocData.getExpirationDate(), pocData.getNumberContracts(), boughtStrike, soldStrike, isCall, exitCredit);
    }

    @GetMapping(value = "/gex-trigger-the-order/{orderRowId}/{entryCandidateSnapshotId}",
            produces = MediaType.TEXT_PLAIN_VALUE)
    public String triggerOrder(@PathVariable String orderRowId,
                               @PathVariable String entryCandidateSnapshotId) {
        return openNewPosition.pullTheTrigger(orderRowId, entryCandidateSnapshotId);
    }

    /**
     * Cancels a previewed order before it is triggered. Deletes the pending DB order row.
     * Note: no live Tasty order exists at this point; the trigger has not been pulled.
     */
    @PostMapping(value = "/cancel-order/{orderRowId}", produces = MediaType.TEXT_PLAIN_VALUE)
    public String cancelOrder(@PathVariable String orderRowId) {
        orderHandlerService.cancelOrderRows(orderRowId);
        return "OK";
    }
}
