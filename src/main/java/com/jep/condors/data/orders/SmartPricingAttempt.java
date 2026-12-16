package com.jep.condors.data.orders;

import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import lombok.Data;
import lombok.NoArgsConstructor;

@Entity
@Data
@NoArgsConstructor
public class SmartPricingAttempt {
	
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
	protected Long id;
    
    @Enumerated(EnumType.STRING)
	private PricingAttemptEnum state;
    
	private int delaySeconds;
	private String price;
	private long tastyOrderId;
	private String orderStatus;
	
	public SmartPricingAttempt(int delaySeconds, String price) {
		this.state = PricingAttemptEnum.NoAttempt;
		this.delaySeconds = delaySeconds;
		this.price = price;
		this.tastyOrderId = 0;
		this.orderStatus = "";
	}
	
}
