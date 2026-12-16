package com.jep.condors.service;

import org.springframework.stereotype.Service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.jep.condors.data.ordertxs.OrderTxsContainer;
import com.jep.condors.data.ordertxs.PositionsDataHelper;

import lombok.RequiredArgsConstructor;

/*
 * Generates Tabulator table rows for showOpenDetailsDialog.js in response to url /get-position-details/{symbol}/{expDate}
 */

@Service
@RequiredArgsConstructor
public class GenerateOrderTxTableRows {

	private final PositionsDataHelper positionsDataHelper;
	
	public String generate( long userId, String symbol, String expDate ) {
		OrderTxsContainer otContainer = positionsDataHelper.getOrderTxsContainer(userId, symbol, expDate);
		if( otContainer != null ) {
	        try {
	        	ObjectMapper mapper = new ObjectMapper()
	        	        .registerModule(new JavaTimeModule())
	        	        .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
				String returnStr = mapper.writeValueAsString( otContainer.getOrderTxTableRows());
				return returnStr;
			} catch (JsonProcessingException e) {
				e.printStackTrace();
			}
		}
		return "[{\"comment\": \"Does not compute\"}]";
	}
}
