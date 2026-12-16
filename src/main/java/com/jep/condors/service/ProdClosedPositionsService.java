package com.jep.condors.service;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import org.springframework.stereotype.Service;

import com.jep.condors.data.ProdPositionsClosedRow;
import com.jep.condors.data.ordertxs.OrderTxsContainer;
import com.jep.condors.data.ordertxs.SymbolPositions;
import com.jep.condors.data.ordertxs.SymbolPositionsRepository;
import com.jep.tw.shared.data.SessionBean;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Service
@RequiredArgsConstructor
@Slf4j
public class ProdClosedPositionsService {
	
	private final SymbolPositionsRepository symbolPositionsRepository;
	private final SessionBean sessionBean;
	
	/*
	 * Generates Tabulator table rows for positionsClosed.js in response to url /get-positions-closed-data
	 */

	public List<ProdPositionsClosedRow> generateTableRows() {
		return generateTableRows(sessionBean.getUserId());
	}

	public List<ProdPositionsClosedRow> generateTableRows(long userId) {
		List<OrderTxsContainer> closedPositions = getAllClosedPositions(userId);

		closedPositions = closedPositions.stream()
				.sorted(java.util.Comparator.comparingInt(OrderTxsContainer::getPositionId).reversed())
				.toList();

		List<ProdPositionsClosedRow> returnedRows = new ArrayList<>();
		for (OrderTxsContainer oneClosedPosition : closedPositions) {
			returnedRows.add(ProdPositionsClosedRow.buildFromOrderTxsContainer(oneClosedPosition));
		}
		return returnedRows;
	}

	/*
	 * Generates Tabulator table rows for showClosedDetailsDialog.js in response to url /get-positions-closed-details/{positionId}
	 */

	public OrderTxsContainer generateClosedPositionDetails(int positionId) {
		return generateClosedPositionDetails(positionId, sessionBean.getUserId());
	}

	public OrderTxsContainer generateClosedPositionDetails(int positionId, long userId) {
		List<OrderTxsContainer> closedPositions = getAllClosedPositions(userId);

		Optional<OrderTxsContainer> thePositionOpt = closedPositions.stream()
				.filter(p -> p.getPositionId() == positionId)
				.findFirst();
		if (thePositionOpt.isPresent()) {
			return thePositionOpt.get();
		} else {
			// Not necessarily an error: caller may probe several bot userIds before finding the owner.
			log.debug("Position ID {} not found for userId {}", positionId, userId);
			return null;
		}
	}

	private List<OrderTxsContainer> getAllClosedPositions(long userId) {
		List<OrderTxsContainer> closedPositions = new ArrayList<>();
		for (SymbolPositions sps : symbolPositionsRepository.findByUserId(userId)) {
			for (OrderTxsContainer otc : sps.getPositionContainers()) {
				if (otc.getStatus().equalsIgnoreCase("Closed")) {
					closedPositions.add(otc);
				}
			}
		}
		return closedPositions;
	}
}
