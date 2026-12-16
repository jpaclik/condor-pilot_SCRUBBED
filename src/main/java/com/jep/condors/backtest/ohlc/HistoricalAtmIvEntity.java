package com.jep.condors.backtest.ohlc;

import java.time.LocalDate;
import java.time.LocalDateTime;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

@Entity
@Table(
    name = "historical_atm_iv",
    uniqueConstraints = @UniqueConstraint(columnNames = {"symbol", "trade_date"}),
    indexes = @Index(name = "idx_hatmiv_symbol_date", columnList = "symbol, trade_date")
)
@Getter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class HistoricalAtmIvEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "symbol", nullable = false, length = 20)
    private String symbol;

    @Column(name = "trade_date", nullable = false)
    private LocalDate tradeDate;

    /** Average implied vol of near-ATM options (|delta| 0.45–0.55) across all loaded expirations. */
    @Column(name = "atm_iv", nullable = false)
    private Double atmIv;

    @Column(name = "captured_at", nullable = false)
    private LocalDateTime capturedAt;
}
