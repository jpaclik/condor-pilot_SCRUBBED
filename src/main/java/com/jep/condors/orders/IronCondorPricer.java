package com.jep.condors.orders;

import java.util.List;

import lombok.extern.slf4j.Slf4j;

@Slf4j
public class IronCondorPricer {

    /**
     * Calculates the best starting limit price for selling an iron condor.
     *
     * @param longBidAskOffset Offset for long legs (0.0 - 1.0, where 0.5 is the midpoint).
     * @param shortBidAskOffset Offset for short legs (0.0 - 1.0, where 0.5 is the midpoint).
     * @return The total limit price for the iron condor.
     */
    public static String calculateLimitPrice( List<OrderHandlerService.LegPricingData> priceDataList, float longBidAskOffset, float shortBidAskOffset ) {
        // Validate input values
        if (longBidAskOffset < 0.0 || longBidAskOffset > 1.0) {
            throw new IllegalArgumentException("longBidAskOffset must be between 0.0 and 1.0");
        }
        if (shortBidAskOffset < 0.0 || shortBidAskOffset > 1.0) {
            throw new IllegalArgumentException("shortBidAskOffset must be between 0.0 and 1.0");
        }
        
        float totalPrice = 0;
        for( OrderHandlerService.LegPricingData lpData : priceDataList ) {
        	float legPrice = calculateLegPrice( lpData.getBid(), lpData.getAsk(), lpData.isShort() ? shortBidAskOffset : longBidAskOffset, lpData.isShort());
        	//log.debug("legPrice={}", String.format("%.2f", legPrice));
        	totalPrice += legPrice;
        }
        return String.format("%4.2f", Math.abs(totalPrice));
    }
    
    /**
     * Calculates the price of a single leg based on bid/ask and an offset.
     *
     * @param offset   The offset to use (0.0 = bid, 1.0 = ask, 0.5 = midpoint).
     * @param isShort  Whether the leg is short (true) or long (false).
     * @return The calculated price for the leg.
     */
    private static float calculateLegPrice(float bid, float ask, float offset, boolean isShort) {
        //float midpoint = (option.bid + option.ask) / 2.0f;
        float price = bid + offset * (ask - bid);

        // For short legs, we want to add credit (positive value)
        // For long legs, we want to subtract debit (negative value)
        return isShort ? price : -price;
    }
}
