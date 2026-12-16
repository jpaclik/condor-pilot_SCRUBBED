package com.jep.condors.gex.maintain;

import java.time.LocalDateTime;
import java.util.List;

import org.springframework.stereotype.Service;

import com.jep.condors.data.orders.OrderRow;
import com.jep.condors.data.orders.OrderRowRepository;
import com.jep.condors.data.orders.PricingAttemptEnum;
import com.jep.condors.data.orders.SmartPricingAttempt;
import com.jep.condors.gex.defence.CondorDefenseDecision;
import com.jep.condors.gex.defence.DefensiveExecutionMode;
import com.jep.condors.gex.defence.IronCondorMonitorResponse;
import com.jep.tw.shared.data.AccountContext;
import com.jep.tw.shared.data.tradier.Option;
import com.jep.tw.shared.service.tasty.CreateOrder;
import com.jep.tw.shared.service.tasty.OrderType;
import com.jep.tw.shared.service.tasty.orders.PositionOrderBuilder;
import com.jep.tw.shared.service.tasty.orders.request.Order;
import com.jep.tw.shared.service.tasty.orders.response.OrderWithData;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Service
@RequiredArgsConstructor
@Slf4j
public class FastCloseExecutor {

    private final CreateOrder createOrder;
    private final OrderRowRepository orderRowRepository;
    
    public boolean close(
            IronCondorMonitorResponse icmResponse,
            DefensiveExecutionMode deMode,
            CondorDefenseDecision decision,
            AccountContext ctx
    ) {
		Order order = null;
		
		// Current Options 
		Option currentPutShortOpt = icmResponse.getShortPutOption();
		Option currentPutLongOpt = icmResponse.getLongPutOption();
		Option currentCallShortOpt = icmResponse.getShortCallOption();
		Option currentCallLongOpt = icmResponse.getLongCallOption();

		float limit;
        switch (decision) {
            case CLOSE_PUT:
            	limit = closeLimitPriceFor(deMode, icmResponse.getSpreadValuePut());
	            order = PositionOrderBuilder.closePositionLimitOrder(
	                    icmResponse.getNumberContracts(),
	                    limit,
	                    "Debit",
	                    currentPutLongOpt,
	                    currentPutShortOpt,
	                    null, null, null
	            );
            	return closeSide( order, icmResponse, deMode, "PUT", ctx);

            case CLOSE_CALL:
            	limit = closeLimitPriceFor(deMode, icmResponse.getSpreadValueCall());
            	order = PositionOrderBuilder.closePositionLimitOrder(
            	        icmResponse.getNumberContracts(),
            	        limit,
            	        "Debit",
            	        null, null,
            	        currentCallShortOpt,
            	        currentCallLongOpt,
            	        null
            	);
            	return closeSide( order, icmResponse, deMode, "CALL", ctx);
            	
            case CLOSE_BOTH:
                boolean putClosed = false;
                boolean callClosed = false;

                if (currentPutShortOpt != null && currentPutLongOpt != null) {
                    limit = closeLimitPriceFor(deMode, icmResponse.getSpreadValuePut());
                    Order putOrder = PositionOrderBuilder.closePositionLimitOrder(
                            icmResponse.getNumberContracts(),
                            limit,
                            "Debit",
                            currentPutLongOpt,
                            currentPutShortOpt,
                            null, null, null
                    );
                    putClosed = closeSide(putOrder, icmResponse, deMode, "PUT", ctx);
                }

                if (currentCallShortOpt != null && currentCallLongOpt != null) {
                    limit = closeLimitPriceFor(deMode, icmResponse.getSpreadValueCall());
                    Order callOrder = PositionOrderBuilder.closePositionLimitOrder(
                            icmResponse.getNumberContracts(),
                            limit,
                            "Debit",
                            null, null,
                            currentCallShortOpt,
                            currentCallLongOpt,
                            null
                    );
                    callClosed = closeSide(callOrder, icmResponse, deMode, "CALL", ctx);
                }
                return putClosed || callClosed;

            default:
                throw new IllegalStateException("Invalid CLOSE decision");
        }
    }
    
    private boolean closeSide(
    		Order order,
            IronCondorMonitorResponse resp,
            DefensiveExecutionMode deMode,
            String sideLabel,
            AccountContext ctx
    ) {
        if (ctx.isPaperMoney()) {
            return paperClose(order, resp, sideLabel, ctx);
        }

        OrderWithData preview = createOrder.createOrder(OrderType.DryRun, order);

        if (preview == null || preview.getOrder() == null) {
            log.warn("FAST CLOSE {} dry-run failed – no preview returned", sideLabel);
            return false;
        }

        if (deMode == DefensiveExecutionMode.MARKET) {
            log.warn(
                "FAST CLOSE {} MARKET mode → forcing immediate close at {}",
                sideLabel,
                preview.getOrder().getFormattedDollarAmount()
            );
        }

        log.info(
        	    "FAST CLOSE {} mode={} validated {} {} debit={}",
        	    sideLabel,
        	    deMode,
        	    resp.getUnderlyingSymbol(),
        	    resp.getExpDate(),
        	    preview.getOrder().getFormattedDollarAmount()
        	);

        OrderWithData createOrderResponse = createOrder.createOrder( OrderType.Live, order );
        if (createOrderResponse == null || createOrderResponse.getOrder() == null) {
            log.error("FAST CLOSE {} failed {}", sideLabel, order.orderSummary());
            return false;
        }
        enqueueCloseForRepricing(order, createOrderResponse.getOrder().getId(), resp, sideLabel, ctx);
        return true;
    }

    private void enqueueCloseForRepricing(
            Order order,
            long tastyOrderId,
            IronCondorMonitorResponse resp,
            String sideLabel,
            AccountContext ctx
    ) {
        String initialPrice = order.getPrice();
        float initial = Float.parseFloat(initialPrice);
        String aggressivePrice = String.format("%.2f", Math.round((initial + 0.05f) * 100) / 100f);
        String marketablePrice = String.format("%.2f", Math.round((initial + 0.15f) * 100) / 100f);

        // Attempt 0: already submitted — PollOrderRows will poll it after 5 min and cancel/reprice if unfilled
        SmartPricingAttempt attempt0 = new SmartPricingAttempt(0, initialPrice);
        attempt0.setState(PricingAttemptEnum.Attempted);
        attempt0.setTastyOrderId(tastyOrderId);

        // Attempt 1: mid + $0.05 after 5 min (AGGRESSIVE_LIMIT)
        SmartPricingAttempt attempt1 = new SmartPricingAttempt(300, aggressivePrice);

        // Attempt 2: mid + $0.15 after 5 more min (marketable limit); failure triggers SMS
        SmartPricingAttempt attempt2 = new SmartPricingAttempt(0, marketablePrice);

        OrderRow row = new OrderRow(ctx.userId(), LocalDateTime.now().plusMinutes(5), order);
        row.setStatus("Active");
        row.getPricingAttempts().addAll(List.of(attempt0, attempt1, attempt2));
        orderRowRepository.save(row);

        log.info("FAST CLOSE {} repricing queued posId={} orderId={} prices=[{}, {}, {}]",
                sideLabel, resp.getPositionId(), tastyOrderId,
                initialPrice, aggressivePrice, marketablePrice);
    }

    private boolean paperClose(Order order, IronCondorMonitorResponse resp, String sideLabel, AccountContext ctx) {
        OrderRow row = new OrderRow(ctx.userId(), LocalDateTime.now(), order);
        row.setStatus("Active");
        row.getPricingAttempts().add(new SmartPricingAttempt(0, order.getPrice()));
        orderRowRepository.save(row);
        log.info("PAPER CLOSE {} queued posId={} symbol={} price={}",
                sideLabel, resp.getPositionId(), resp.getUnderlyingSymbol(), order.getPrice());
        return true;
    }
    
    private float closeLimitPriceFor(
            DefensiveExecutionMode mode,
            double midSpreadValue
    ) {
        float mid = (float) midSpreadValue;

        // IMPORTANT: these are "debit" closes (you pay). Higher = more aggressive.
        return switch (mode) {
            case PASSIVE_LIMIT    -> mid;                 // near mid, may not fill
            case AGGRESSIVE_LIMIT -> mid + 0.05f;         // cross part of spread
            case MARKET           -> mid + 0.15f;         // marketable limit (NOT true market)
            default               -> mid;
        };
    }
}

