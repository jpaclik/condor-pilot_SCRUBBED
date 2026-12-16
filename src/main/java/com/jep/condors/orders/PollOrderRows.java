package com.jep.condors.orders;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

import org.springframework.stereotype.Service;

import com.jep.condors.analytics.snapshot.EntryCandidateSnapshotRepository;
import com.jep.condors.data.orders.OrderRow;
import com.jep.condors.data.orders.OrderRowRepository;
import com.jep.condors.data.orders.PricingAttemptEnum;
import com.jep.condors.data.orders.SmartPricingAttempt;
import com.jep.condors.service.TwilioService;
import com.jep.tw.shared.data.AccountContext;
import com.jep.tw.shared.service.tasty.CancelTastyOrder;
import com.jep.tw.shared.service.tasty.CreateOrder;
import com.jep.tw.shared.service.tasty.GetOrders;
import com.jep.tw.shared.service.tasty.OrderType;
import com.jep.tw.shared.service.tasty.orders.request.Order;
import com.jep.tw.shared.service.tasty.orders.response.OrderWithData;
import com.jep.tw.shared.service.tasty.orders.response.SingleOrderResponse;

import jakarta.transaction.Transactional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Service
@Slf4j
@RequiredArgsConstructor
public class PollOrderRows {
	
	private final CreateOrder createOrder;
	private final GetOrders getOrders;
	private final CancelTastyOrder cancelTastyOrder;
	private final OrderRowRepository orderRowRepository;
	private final TwilioService twilioService;
	private final EntryCandidateSnapshotRepository entryCandidateSnapshotRepository;
	
	@Transactional
	public void processOrderRowRecords(boolean isTesting, AccountContext ctx) {
		OrderType orderType = ctx.orderType();
		if( isTesting ) {
			for( OrderRow row : orderRowRepository.findByUserId( ctx.userId())) {
				processOneRow( row, orderType, isTesting, ctx );
			}
		} else {
			// Get all DB rows. There could be more than one position represented...
			Iterable<OrderRow> orderRows = orderRowRepository.findByUserId(ctx.userId());
			// Go through each DB row to see if the timestamp has passed, and the row is actionable
			for( OrderRow row : orderRows ) {
				//log.debug("Now: " + LocalDateTime.now() + ", row.getTimestamp(): " + row.getTimestamp());
				if( row.getTimestamp().isBefore( LocalDateTime.now())) {
					processOneRow( row, orderType, isTesting, ctx );
				}
			}
		}
	}
	
	protected void processOneRow(OrderRow row, OrderType orderType, boolean isTesting, AccountContext ctx) {
	    if (ctx.isPaperMoney()) {
	        processPaperRow(row);
	        return;
	    }
	    Order order = row.getOrderObject();
	    if ("Filled".equalsIgnoreCase(row.getStatus())) {
	        return;		// Filled rows are invisible to polling
	    }

	    if (row.getStatus().equalsIgnoreCase("Active")) {
	        boolean breakAttemptLoop = false;
	        List<SmartPricingAttempt> pricingAttempts = row.getPricingAttempts(); // Get the list of attempts
	        int totalAttempts = pricingAttempts.size();
	        boolean isLimitOrder = totalAttempts == 1;		// A Limit order only has one pricing attempt row

	        for (int i = 0; i < totalAttempts; i++) {
	            SmartPricingAttempt attempt = pricingAttempts.get(i);
	            boolean lastOne = (i == totalAttempts - 1); // Check if this is the last attempt

	            switch (attempt.getState()) {
	                case NoAttempt:
	                    attempt.setState( isLimitOrder ? PricingAttemptEnum.Complete : PricingAttemptEnum.Attempted );
	                    LocalDateTime ldt = LocalDateTime.now(); // Add the delay in seconds before the next attempt is ready
	                    LocalDateTime futureLdt = ldt.plusSeconds(attempt.getDelaySeconds());
	                    log.debug(attempt.getId() + ": case NoAttempt, current timestamp: " + ldt + ", future timestamp: " + futureLdt );
	                    row.setTimestamp( futureLdt );
	                    order.setPrice(attempt.getPrice());
    	                orderRowRepository.save( row );
	                    OrderWithData createOrderResponse = createOrder.createOrder(orderType, order);
	                    if (createOrderResponse != null) {
	                        attempt.setOrderStatus(createOrderResponse.getOrder().getStatus());
	                        attempt.setTastyOrderId(createOrderResponse.getOrder().getId());
	                        if (createOrderResponse.getOrder().isTerminalPhase()) {
	                            orderCompleted( createOrderResponse.getOrder(), row );
	                        }
	                        long tastyOrderId = createOrderResponse.getOrder().getId();
	                        if (row.getEntryCandidateSnapshotId() > 0) {
	                            entryCandidateSnapshotRepository.markOrderPlaced(row.getEntryCandidateSnapshotId(), tastyOrderId, Instant.now());
	                        }

	                    } else {
	                        log.error("Bad response creating order " + order.orderSummary());
	                        attempt.setState(PricingAttemptEnum.Complete); // Try this price again next time
	                    }
	                    orderRowRepository.save(row);
	                    breakAttemptLoop = true;	// Exit this polling cycle after creating an order
	                    break;
	                    
	                case Attempted:
	                    SingleOrderResponse getOrderResponse =
	                        getOrders.getSingleOrder(orderType, attempt.getTastyOrderId() + "");

	                    Order tastyOrder = getOrderResponse.getData();
	                    attempt.setOrderStatus(tastyOrder.getStatus());

	                    log.debug(attempt.getId() + ": case Attempted, Order status: "
	                            + tastyOrder.getStatus() + ", Tasty order ID: " + tastyOrder.getId());

	                    // HARD STOP: FILLED overrides everything
	                    if ("Filled".equalsIgnoreCase(tastyOrder.getStatus())) {
	                        orderCompleted(tastyOrder, row);
	                        orderRowRepository.save(row);
	                        return;   // ⛔ exit processOneRow entirely
	                    }

	                    if (Order.isTerminalPhase(tastyOrder.getStatus())) {
	                        orderCompleted(tastyOrder, row);
	                        orderRowRepository.save(row);
	                        return;
	                    }

	                    // Still live → cancel and move to next price
	                    cancelTastyOrder.cancelOrder(orderType, attempt.getTastyOrderId() + "");
	                    attempt.setState(PricingAttemptEnum.Complete);
	                    orderRowRepository.save(row);
	                    break;
	                    
	                case Complete:
	                    // Never fail a row that already succeeded
	                    if ("Filled".equalsIgnoreCase(row.getStatus())) {
	                        break;
	                    }

	                    if ((isLimitOrder && isBeforeToday(row.getTimestamp())) ||
	                        (lastOne && !isLimitOrder)) {

	                        row.setStatus("Failed");
	                        orderRowRepository.save(row);

	                        twilioService.sendTextMessage(
	                            "[LIVE] Order not filled: " + order.shortOrderSummary()
	                        );
	                        break;
	                    }
	                default:
	                    break;
	            }
	            if( breakAttemptLoop ) {
	            	break;
	            }
	        }
	    }
	}
	
	private void processPaperRow(OrderRow row) {
	    if ("Filled".equalsIgnoreCase(row.getStatus())) {
	        return;
	    }
	    if (!row.getStatus().equalsIgnoreCase("Active")) {
	        return;
	    }

	    SmartPricingAttempt attempt = row.getPricingAttempts().stream()
	            .filter(a -> a.getState() == PricingAttemptEnum.NoAttempt)
	            .findFirst()
	            .orElse(null);

	    if (attempt == null) {
	        log.debug("PAPER_FILL: no pending attempt for rowId={}", row.getId());
	        return;
	    }

	    Order order = row.getOrderObject();
	    order.setPrice(attempt.getPrice());

	    // Synthetic order ID — large enough to never collide with real Tasty sequential IDs
	    long syntheticOrderId = System.currentTimeMillis();
	    attempt.setTastyOrderId(syntheticOrderId);
	    attempt.setOrderStatus("Filled");
	    attempt.setState(PricingAttemptEnum.Complete);

	    // Defense-generated exit/roll rows have entryCandidateSnapshotId == 0
	    if (row.getEntryCandidateSnapshotId() != 0) {
	        entryCandidateSnapshotRepository.markOrderPlaced(
	                row.getEntryCandidateSnapshotId(), syntheticOrderId, Instant.now());
	    }

	    row.markPricingSuccessful();
	    row.setStatus("Filled");
	    row.setTimestamp(LocalDateTime.now());
	    orderRowRepository.save(row);

	    log.info("PAPER_FILL rowId={} syntheticId={} price={}",
	            row.getId(), syntheticOrderId, attempt.getPrice());

	    twilioService.sendTextMessage("Paper fill: " + order.shortOrderSummary());
	}

	private boolean isBeforeToday( LocalDateTime ldt ) {
        if (ldt == null) {
            return false; // or throw exception if you prefer
        }
        LocalDate today = LocalDate.now();
        return ldt.toLocalDate().isBefore(today);
    }
	
	private void orderCompleted(Order order, OrderRow row) {
	    row.markPricingSuccessful();
	    row.setStatus("Filled");
	    row.setTimestamp(LocalDateTime.now());
	}
}
