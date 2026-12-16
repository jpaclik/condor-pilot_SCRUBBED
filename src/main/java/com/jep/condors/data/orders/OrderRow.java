package com.jep.condors.data.orders;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jep.tw.shared.service.tasty.orders.request.Order;

import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.Lob;
import jakarta.persistence.OneToMany;
import jakarta.persistence.Transient;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Entity
@Data
@NoArgsConstructor
@Slf4j
public class OrderRow {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
	private Long id;
    
    @Column(name = "user_id")
	private Long userId;
    @Column(name = "action_ts")
    private LocalDateTime timestamp;
    
    private long entryCandidateSnapshotId;	// So this new position can be tied to the original entryCandidateSnapshot

    // From web page:    		Preview -> Active -> Tasty order status
    // Order not filled			Failed
    private String status;
    
    @OneToMany(cascade = CascadeType.ALL, orphanRemoval = true)
    @JoinColumn(name = "attempt_id") // owns the foreign key
    @JsonProperty("pricingAttempts")
    List<SmartPricingAttempt> pricingAttempts = new ArrayList<>();
    
    @Lob
    @Column(columnDefinition = "TEXT")
    private String orderJson;

    @Transient
    private Order order;  // not persisted, used for conversion

    public OrderRow( long userId, LocalDateTime timestamp, Order order ) {
    	this.userId = userId;
        this.timestamp = timestamp;
        setOrderObject( order );
    }

    public void setOrderObject( Order order ) {
        this.order = order;
        try {
			this.orderJson = new ObjectMapper().writeValueAsString(order);
		} catch (JsonProcessingException e) {
			log.error("Could not convert order to JSON - " + order.orderSummary());
		}
    }

    public Order getOrderObject() {
        if (this.order == null && this.orderJson != null) {
            try {
				this.order = new ObjectMapper().readValue(this.orderJson, Order.class);
			} catch (JsonProcessingException e) {
				log.error("Could not convert JSON to order - " + this.orderJson);
			}
        }
        return this.order;
    }
    
    public String formattedString() {
		return String.format("DB order row: %d, order status=%s", 
				id, 
				status);
    }
    
    public void markPricingSuccessful() {
    	for( SmartPricingAttempt spa : pricingAttempts ) {
    		spa.setState( PricingAttemptEnum.Complete );
    	}
    }
}
