package com.jep.condors.data.ordertxs;

import java.util.ArrayList;
import java.util.List;

import com.fasterxml.jackson.annotation.JsonProperty;

import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.OneToMany;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import lombok.Data;
import lombok.NoArgsConstructor;

@Entity
@Table(uniqueConstraints = @UniqueConstraint(columnNames = {"user_id", "symbol"}))
@NoArgsConstructor
@Data
public class SymbolPositions {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
	protected Long id;
	
    @Column(name = "user_id")
	private Long userId;
    
	private String symbol;														// Underlying symbol
	private float totalProfitForSymbol;											// P/L across all positions
	private long maxOrderId;													// To keep track of when new transactions are in for this symbol
	
    @OneToMany(cascade = CascadeType.ALL, orphanRemoval = true)
    @JoinColumn(name = "container_id") // owns the foreign key
    @JsonProperty("positionContainers")
	private List<OrderTxsContainer> positionContainers = new ArrayList<>();		// One record for each position

	public SymbolPositions( long userId, String symbol) {
		this.symbol = symbol;
		this.userId = userId;
	}

    
}
