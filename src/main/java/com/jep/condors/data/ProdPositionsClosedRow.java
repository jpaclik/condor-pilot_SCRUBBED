package com.jep.condors.data;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;

import com.jep.condors.data.ordertxs.OrderTxTableRow;
import com.jep.condors.data.ordertxs.OrderTxsContainer;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@AllArgsConstructor
@NoArgsConstructor
@Builder
public class ProdPositionsClosedRow {
	private String symbol;
	private String expirationDate;
	private String profitLoss;
	private String rolls;
	private String dateOpened;
	private String dateClosed;
	private String daysInTrade;
	private int positionId;
	
	public static ProdPositionsClosedRow buildFromOrderTxsContainer( OrderTxsContainer container ) {
		// Get the roll count and date ranges for this position
		int rollCount = 0;
		LocalDate earliest = LocalDate.now();
		LocalDate latest = LocalDate.of(2000, 1, 1);
		for( OrderTxTableRow row : container.getOrderTxTableRows()) {
			LocalDateTime rowDateTime = LocalDateTime.parse(row.getTimestamp(), OrderTxTableRow.dateTimeFormatter);
			LocalDate rowDate = rowDateTime.toLocalDate();			
			if( rowDate.isBefore( earliest )) {
				earliest = rowDate;
			}
			if( rowDate.isAfter( latest )) {
				latest = rowDate;
			}
			if( row.getComment().toLowerCase().contains("roll")) {
				rollCount++;
			}
		}
		
		long daysBetween = ChronoUnit.DAYS.between(earliest, latest);
		
		return ProdPositionsClosedRow.builder()
				.symbol( container.getSymbol())
				.expirationDate( container.getExpDates())
				.profitLoss( String.format("%.2f", container.getTotalProfit()))
				.rolls( rollCount+"")
				.dateOpened( earliest.toString())
				.dateClosed( latest.toString())
				.daysInTrade( daysBetween+"")
				.positionId( container.getPositionId())
				.build();
	}
}
