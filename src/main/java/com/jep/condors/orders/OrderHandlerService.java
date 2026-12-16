package com.jep.condors.orders;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

import org.springframework.data.util.Pair;
import org.springframework.stereotype.Service;

import com.jep.condors.data.orders.OrderRow;
import com.jep.condors.data.orders.OrderRowRepository;
import com.jep.condors.data.orders.SmartPricingAttempt;
import com.jep.tw.shared.data.SessionBean;
import com.jep.tw.shared.data.tradier.Option;
import com.jep.tw.shared.data.tradier.OptionChainsResponse;
import com.jep.tw.shared.service.tasty.orders.request.Leg;
import com.jep.tw.shared.service.tasty.orders.request.Order;
import com.jep.tw.shared.service.tasty.orders.response.PricingApproachEnum;
import com.jep.tw.shared.service.tasty.orders.response.PricingProfile;
import com.jep.tw.shared.service.tradier.marketdata.CachedOptionChainService;
import com.jep.tw.shared.service.tradier.marketdata.OptionChainHelper;
import com.jep.tw.shared.service.tradier.marketdata.OptionParameters;
import com.jep.tw.shared.service.tradier.trading.OccSymbolHelper;

import jakarta.transaction.Transactional;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.RequiredArgsConstructor;
import lombok.Setter;
import lombok.extern.slf4j.Slf4j;

@Service
@Slf4j
@RequiredArgsConstructor
public class OrderHandlerService {
	
	private final OrderRowRepository orderRowRepository;
	private final CachedOptionChainService	cachedOptionChainService;
	private final OptionChainHelper optionChainHelper;
	private final SessionBean sessionBean;
	
	@Getter @Setter @AllArgsConstructor
	public class LegPricingData {		// Pricing data needed for each leg of an order
		private String occSymbol;
		private float bid;
		private float ask;
		private boolean isShort;
	}
	
	/*
	 * Called when opening a new position from the web page
	 * Order legs have to be in this order: putLong, putShort, callShort, callLong
	 */
	public PricingProfile priceManagedOrder( Order order, PricingApproachEnum paEnum, boolean isPreview, boolean isCredit ) {
		OptionChainsResponse optionChain = null;
		
		List<LegPricingData> priceDataList = new ArrayList<>();
		for( Leg leg : order.getLegs()) {
			OptionParameters oParms = OccSymbolHelper.decodeOccSymbol( leg.getSymbol());  	
			if( optionChain == null ) {
				optionChain = cachedOptionChainService.getOptionChains( order.getUnderlyingSymbol(), oParms.getExpDate());
			}
			Option opt = optionChainHelper.getOptionForNearestStrike( oParms.isCall(), (double)oParms.getStrike(), optionChain );
			boolean isShort = leg.getAction().toLowerCase().startsWith("sell");
			priceDataList.add( new LegPricingData(leg.getSymbol(), opt.getBid(), opt.getAsk(), isShort));
		}
			
		// If smart pricing not selected, this is a limit order
		PricingProfile profile = new PricingProfile( paEnum );
		createProfiledOrder( isPreview ? "Preview" : "Active", order, isCredit, profile, priceDataList );
		return profile;
	}
	
	private long createProfiledOrder( String status, Order order, boolean isCredit, PricingProfile profile, List<LegPricingData> priceDataList  ) 
	{
		OrderRow orderRow = new OrderRow( sessionBean.getUserId(), LocalDateTime.now(), order );
		orderRow.setStatus(status);
		
		// Simple LIMIT order
		if( profile.getPricingApproach() == PricingApproachEnum.Limit ) {
			orderRow.getPricingAttempts().add( new SmartPricingAttempt( 0, order.getPrice()));
			profile.getPrices().add( order.getPrice());
		} 
		// "Smart pricing" order
		else {
			List<Pair<Integer,Float>> profileNumbersList = PricingProfile.getProfileNumbers( isCredit, profile.getPricingApproach());
			for( Pair<Integer,Float> setOfNumbers : profileNumbersList ) {
	    		String price = IronCondorPricer.calculateLimitPrice( priceDataList, .50f, setOfNumbers.getSecond());
	    		int delaySeconds = setOfNumbers.getFirst();
				orderRow.getPricingAttempts().add( new SmartPricingAttempt( delaySeconds, price ));
				profile.getPrices().add(price);
			}
		}
		
		OrderRow savedRow = orderRowRepository.save( orderRow );
		profile.setOrderId( savedRow.getId());
		
		//////////////////////////////////////   TESTING!!!!!
		//profile.addFiftyCentsForTesting();
		//////////////////////////////////////   TESTING!!!!!
		return savedRow.getId();
	}
	
	// Delete DB rows for this canceled position
	@Transactional
	public void cancelOrderRows( String orderGroupIdId ) {
		orderRowRepository.deleteById( Long.parseLong(orderGroupIdId));			
	}
	
}
