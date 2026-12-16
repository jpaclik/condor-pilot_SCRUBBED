package com.jep.condors.gex.open;

import java.util.Optional;

import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Service;

import com.jep.condors.data.orders.OrderRow;
import com.jep.condors.data.orders.OrderRowRepository;
import com.jep.condors.orders.OrderHandlerService;
import com.jep.tw.shared.service.tasty.CreateOrder;
import com.jep.tw.shared.service.tasty.OrderType;
import com.jep.tw.shared.service.tasty.orders.PositionOrderBuilder;
import com.jep.tw.shared.service.tasty.orders.request.Order;
import com.jep.tw.shared.service.tasty.orders.response.OrderWithData;
import com.jep.tw.shared.service.tasty.orders.response.PreviewOrderData;
import com.jep.tw.shared.service.tasty.orders.response.PricingApproachEnum;
import com.jep.tw.shared.service.tasty.orders.response.PricingProfile;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Service
@Slf4j
@RequiredArgsConstructor
public class OpenNewPosition  {
	
	private final CreateOrder tastyOrderService;
	private final OrderHandlerService orderHandlerService;
	private final OrderRowRepository orderRowRepository;
	
	// Triggered by the "Preview Order" dialog
	public PreviewOrderData previewOrder(PreviewOrderClientData pocData) {
		return internalOpenNewPosition( pocData, pocData.isLimitOrder());
	}
	
	// Triggered by the "Pull the Trigger" dialog
	public String pullTheTrigger( String orderRowId, String entryCandidateSnapshotId ) {
		Optional<OrderRow> rowOpt = orderRowRepository.findById( Long.parseLong( orderRowId ));
		if( rowOpt.isPresent()) {
			OrderRow orderRow = rowOpt.get();
			orderRow.setStatus("Active");
			long candidateId = 0L;
			try {
				candidateId = Long.parseLong(entryCandidateSnapshotId);
			} catch (NumberFormatException e) {
				log.warn("Did not get entryCandidate ID for order row {}", orderRowId );
			}
			rowOpt.get().setEntryCandidateSnapshotId(candidateId);
			orderRowRepository.save( rowOpt.get());
		}
		return "OK";
	}
	
	private PreviewOrderData internalOpenNewPosition( PreviewOrderClientData pocData, boolean isLimitOrder ) {
		float callShortLegStrike = 0f; 
		float callLongLegStrike = 0f;
		
		float putShortLegStrike = 0f;
		float putLongLegStrike = 0f;
		
		if( StringUtils.isNotEmpty( pocData.getCallStrikes())) {
			String callStrikes[] = pocData.getCallStrikes().split("/");
			callShortLegStrike = Float.parseFloat( callStrikes[0]);
			callLongLegStrike = Float.parseFloat( callStrikes[1]);
		}
		
		if( StringUtils.isNotEmpty( pocData.getPutStrikes())) {
			String putStrikes[] = pocData.getPutStrikes().split("/");
			putShortLegStrike = Float.parseFloat( putStrikes[0]);
			putLongLegStrike = Float.parseFloat( putStrikes[1]);
		}
		
		// Create the Tasty order request
		Order openOrder = PositionOrderBuilder.openCondorLimitOrder( pocData.getNumberContracts(), pocData.getSymbol(), 
				pocData.getExpirationDate(), Float.parseFloat( pocData.getLimitPrice()), 
				putLongLegStrike, putShortLegStrike, callShortLegStrike, callLongLegStrike, "");
		
		PricingProfile pricingProfile = null;
		OrderWithData orderWithData = tastyOrderService.createOrder( OrderType.DryRun, openOrder );		
		if( orderWithData.getOrder() != null ) {
			if( isLimitOrder ) {
				// Make API call for a limit order
				pricingProfile = new PricingProfile( PricingApproachEnum.Limit );
				pricingProfile = orderHandlerService.priceManagedOrder( openOrder, PricingApproachEnum.Limit, true, true );
			} else {
				// Set up the "smart pricing" DB rows
				PricingApproachEnum paEnum = pocData.getPricingProfile() == null ? PricingApproachEnum.Limit : PricingApproachEnum.forString( pocData.getPricingProfile());
				pricingProfile = orderHandlerService.priceManagedOrder( openOrder, paEnum, true, true );
			}
			return new PreviewOrderData( orderWithData, pricingProfile, pocData.getEntryCandidateSnapshotId());
		} 
		// Error returned from Tasty brokerage during create order dry run
		else {
			return new PreviewOrderData( orderWithData.getErrorMessage());
		}
	}
}
