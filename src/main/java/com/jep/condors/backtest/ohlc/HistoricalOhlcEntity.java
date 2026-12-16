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
import lombok.Setter;

@Entity
@Table(
    name = "historical_ohlc_snapshot",
    uniqueConstraints = @UniqueConstraint(
        name = "uq_ohlc_symbol_date",
        columnNames = {"symbol", "trade_date"}
    ),
    indexes = {
        @Index(name = "idx_ohlc_symbol_date", columnList = "symbol, trade_date")
    }
)
@Getter @Setter @Builder @NoArgsConstructor @AllArgsConstructor
public class HistoricalOhlcEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, length = 16)
    private String symbol;

    @Column(name = "trade_date", nullable = false)
    private LocalDate tradeDate;

    private Double open;
    private Double high;
    private Double low;
    private Double close;
    private Long   volume;

    @Column(length = 16)
    private String source;

    @Column(name = "captured_at")
    private LocalDateTime capturedAt;
}
