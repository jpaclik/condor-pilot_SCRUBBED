package com.jep.condors.gex.visual;

import java.time.Instant;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Entity
@Table(name = "gex_chart_snapshot")
@Getter
@Setter
@NoArgsConstructor
public class GexChartSnapshotEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "position_id", nullable = false)
    private Long positionId;

    @Column(name = "symbol", nullable = false, length = 12)
    private String symbol;

    @Column(name = "captured_at", nullable = false)
    private Instant capturedAt;

    @Column(name = "spot", nullable = false)
    private double spot;

    @Lob
    @Column(name = "raw_payload_json", nullable = false, columnDefinition = "LONGTEXT")
    private String rawPayloadJson;

    @Column(name = "logic_version", nullable = false, length = 32)
    private String logicVersion;
}
