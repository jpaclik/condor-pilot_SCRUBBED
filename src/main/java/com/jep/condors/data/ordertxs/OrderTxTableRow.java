package com.jep.condors.data.ordertxs;

import java.time.LocalDateTime;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.jep.tw.shared.data.tasty.transactions.TastyTransactionItem;

import jakarta.persistence.CascadeType;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.OneToMany;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Entity
@NoArgsConstructor
@Data
@Slf4j
@Builder
@AllArgsConstructor
public class OrderTxTableRow {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
	protected Long id;
	
	private String timestamp;
	private long orderId;
	private String legsSummary;
	
	/**
	 * price = TOTAL spread-price across all contracts.
	 *
	 * Example:
	 * 3 contracts at 0.52 credit →
	 * price = 1.56
	 *
	 * NOT per-contract price.
	 * NOT dollars.
	 * Dollars = price * 100.
	 */
	private float price;
	
	private String comment;			// open, close, roll_strikes, roll_dates
	
    @OneToMany(cascade = CascadeType.ALL, orphanRemoval = true)
    @JoinColumn(name = "tx_item_id") // owns the foreign key
    @JsonProperty("tastyTxItems")
	List<TastyTransactionItem> tastyTxItems;
	
	public static final DateTimeFormatter dateTimeFormatter = DateTimeFormatter.ofPattern("M/d/yyyy  HH:mm:ss", Locale.US);

	public static OrderTxTableRow buildFromOrderTxsGroup( long orderId, OrderTxsGroup otxGroup ) {
		String rowTimestamp = null;
		if( otxGroup.getTxItems() != null && otxGroup.getTxItems().size() > 0 ) {
			TastyTransactionItem firstItem = otxGroup.getTxItems().get(0);
			ZonedDateTime zdt = firstItem.getExecutedAt();
			rowTimestamp = dateTimeFormatter.format( zdt != null ? zdt.toLocalDateTime() : LocalDateTime.now());
		} else {
			rowTimestamp = dateTimeFormatter.format( LocalDateTime.now());
		}
		return OrderTxTableRow.builder()
				.timestamp( rowTimestamp )
				.orderId( orderId )
				.legsSummary( otxGroup.getLegsSummary())
				.price( otxGroup.getOrderPrice())
				.comment( otxGroup.getOrderType().toString())
				.build();
	}
	
    
}
