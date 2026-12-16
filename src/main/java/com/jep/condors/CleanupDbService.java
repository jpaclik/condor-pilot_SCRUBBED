package com.jep.condors;


import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.jep.condors.data.orders.OrderRow;
import com.jep.condors.data.orders.OrderRowRepository;
import com.jep.tw.shared.data.AccountContext;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Service
@RequiredArgsConstructor
@Slf4j
public class CleanupDbService {

    private final OrderRowRepository orderRowRepository;

    /**
     * Clean up any "active" orders from previous app run, so they aren't executed now
     */
    @Transactional
    public void resetStaleState() {
        for (AccountContext ctx : AccountContext.ALL_ACCOUNTS) {
            for (OrderRow row : orderRowRepository.findByUserId(ctx.userId())) {
                if (row.getStatus().equalsIgnoreCase("Active")) {
                    row.getPricingAttempts().clear();
                    row.setStatus("Expired");
                    orderRowRepository.save(row);
                    log.debug("Disabled order row ID: " + row.getId());
                }
            }
        }
    }
}

