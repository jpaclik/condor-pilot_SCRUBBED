package com.jep.condors.analytics.outcome.postprocess;

import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import com.jep.condors.data.ordertxs.LegSignatureUtil.LegSig;
import com.jep.condors.data.ordertxs.OrderTxTableRow;
import com.jep.tw.shared.data.tasty.transactions.TastyTransactionItem;
import static com.jep.condors.data.ordertxs.LegSignatureUtil.sigFrom;

public final class LegStateResolver {

    private LegStateResolver() {}

    public static Set<LegSig> resolveOpenLegsAtEntry(
            List<OrderTxTableRow> rows) {

        Set<LegSig> open = new HashSet<>();

        rows.stream()
            .sorted(Comparator.comparing(OrderTxTableRow::getOrderId))
            .forEach(r -> {
                if (r.getTastyTxItems() == null) {
                    return;
                }

                for (TastyTransactionItem t : r.getTastyTxItems()) {
                    if (t == null || t.getAction() == null) {
                        continue;
                    }

                    LegSig sig = sigFrom(t);
                    if (sig == null) {
                        continue;
                    }

                    String a = t.getAction().toLowerCase();
                    if (a.contains("to open")) {
                        open.add(sig);
                    } else if (a.contains("to close")) {
                        open.remove(sig);
                    }
                }
            });

        return open;
    }
}

