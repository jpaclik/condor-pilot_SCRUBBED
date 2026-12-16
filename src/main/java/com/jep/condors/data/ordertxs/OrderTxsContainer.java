package com.jep.condors.data.ordertxs;

import java.util.ArrayList;
import java.util.List;

import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.OneToMany;
import lombok.Data;
import lombok.NoArgsConstructor;

@Entity
@NoArgsConstructor
@Data
public class OrderTxsContainer {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
	protected Long id;

    @Column(name = "user_id", nullable = false)
    private long userId;

    private int positionId;
    private String symbol;			// Underlying symbol
    private String expDates;		// Expiration date(s) - comma-separated
    private String status;			// Open, Closed
    private float totalProfit;
    private int numberRolls;
    private int numberTransactions;

    @Column(nullable = false)
    private float capitalExit;
    
    @OneToMany(cascade = CascadeType.ALL, orphanRemoval = true, fetch = FetchType.LAZY)
    @JoinColumn(name = "container_id", nullable = false) // FK exists on ORDER_TX_TABLE_ROW
    private List<OrderTxTableRow> orderTxTableRows = new ArrayList<>();

	public OrderTxsContainer(String symbol, String expDate) {
		this.symbol = symbol;
		this.expDates = expDate;
		this.status = "Open";
		this.capitalExit = 0.0f; 
	}
    
	/**
	 * totalProfit = TOTAL spread-price across all contracts.
	 * NOT dollars.
	 */
	public void updateTotalProfit() {
	    float totalSpreadPrice = 0f;

	    for (OrderTxTableRow ot : this.orderTxTableRows) {
	        if (ot != null) {
	            totalSpreadPrice += ot.getPrice();
	        }
	    }

	    this.totalProfit = totalSpreadPrice;
	}
    
	/**
	 * Returns TOTAL opening spread-price across contracts.
	 * Supports scaling entries (multiple OPEN rows).
	 */
	public float getOpeningCredit() {
	    float totalOpeningSpreadPrice = 0f;

	    for (OrderTxTableRow row : orderTxTableRows) {
	        if (row != null && "OPEN".equalsIgnoreCase(row.getComment())) {
	            totalOpeningSpreadPrice += row.getPrice();
	        }
	    }

	    return totalOpeningSpreadPrice;
	}
    
    public void markAsClosed() {
    	status = "Closed";
    	updateTotalProfit();
    	this.capitalExit = totalProfit;
    }
    
    public boolean isActive() {
    	return !status.equalsIgnoreCase("Closed");
    }

    public boolean containsOrder(long orderId) {
        return orderTxTableRows != null &&
               orderTxTableRows.stream()
                   .anyMatch(tx -> tx != null && tx.getOrderId() == orderId);
    }

    public void addOrderTransaction(OrderTxTableRow tx) {
        if (tx != null) {
            orderTxTableRows.add(tx);
        	updateTotalProfit();
        	this.numberTransactions++;
        }
    }
}
