package com.jep.condors.controllers;

import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

import com.jep.condors.orders.PollOrderRows;
import com.jep.tw.shared.data.AccountContext;
import com.jep.tw.shared.data.SessionBean;
import com.jep.tw.shared.service.tasty.CancelTastyOrder;
import com.jep.tw.shared.service.tasty.GetOrders;
import com.jep.tw.shared.service.tasty.OrderType;
import com.jep.tw.shared.service.tasty.orders.request.Order;
import com.jep.tw.shared.service.tasty.orders.response.MultipleOrdersResponse;
import com.jep.tw.shared.service.tasty.orders.response.SingleOrderResponse;

import lombok.RequiredArgsConstructor;

@RestController
@RequiredArgsConstructor
public class OrderTestingController {

	private final GetOrders getOrder;
	private final CancelTastyOrder cancelOrder;
	private final PollOrderRows pollOrderRows;
	private final SessionBean sessionBean;
	
	
	@GetMapping(value = "/poll-order-table/{testMode}", produces = MediaType.TEXT_PLAIN_VALUE)
	public String pollOrderTable(  @PathVariable boolean testMode ) {
		pollOrderRows.processOrderRowRecords(testMode, AccountContext.from(sessionBean));
		return "OK";
	}

	@GetMapping(value = "/get-all-orders", produces = MediaType.TEXT_PLAIN_VALUE)
	public String getAllOrders() {
		MultipleOrdersResponse response = getOrder.getAllOrders( OrderType.Live );
		StringBuilder sb = new StringBuilder();
		for( Order o : response.getData().getItems()) {
			sb.append( o.orderSummary() + "\n");
			sb.append( o.shortOrderSummary() + "\n");
		}
		return sb.toString();
	}

	@GetMapping(value = "/get-single-order/{orderId}", produces = MediaType.TEXT_PLAIN_VALUE)
	public String getSingleOrder( @PathVariable String orderId) {
		SingleOrderResponse toResponse = getOrder.getSingleOrder( OrderType.Live, orderId );
		return toResponse.getData().orderSummary();
	}

	@GetMapping(value = "/cancel-order/{orderId}", produces = MediaType.TEXT_PLAIN_VALUE)
	public String cancelOrder( @PathVariable String orderId) {
		SingleOrderResponse toResponse = cancelOrder.cancelOrder( OrderType.Live, orderId );
		if( toResponse != null ) {
			return toResponse.getData().orderSummary();
		}
		return "Error";
	}

	
}
