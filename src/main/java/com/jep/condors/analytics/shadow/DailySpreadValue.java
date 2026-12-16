package com.jep.condors.analytics.shadow;

import java.time.LocalDate;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;

import lombok.Getter;
import lombok.Setter;

@Entity
@Table(
    name = "daily_shadow_spread_value",
    indexes = {
        @Index(name = "idx_dsv_symbol_exp_date", columnList = "symbol, expiration, price_date")
    }
)
@Getter
@Setter
public class DailySpreadValue {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, length = 16)
    private String symbol;

    @Column(nullable = false)
    private LocalDate expiration;

    @Column(name = "price_date", nullable = false)
    private LocalDate date;

    @Column(name = "spread_mid", nullable = false)
    private double spreadMid;
}
