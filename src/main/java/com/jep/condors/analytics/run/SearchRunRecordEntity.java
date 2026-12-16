package com.jep.condors.analytics.run;

import java.time.Instant;
import java.time.LocalDate;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

@Entity
@Table(name = "search_run_record")
@Getter @Setter
public class SearchRunRecordEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "ran_at", nullable = false)
    private Instant ranAt;

    @Column(name = "profile", nullable = false, length = 32)
    private String profile;

    @Column(name = "expiration_date", nullable = false)
    private LocalDate expirationDate;

    @Column(name = "logic_version", nullable = false, length = 32)
    private String logicVersion;

    @Column(name = "candidate_count", nullable = false)
    private int candidateCount;

    // JSON map of every knob accessed during this run with its resolved value.
    // Enables "why did last Tuesday's run pick that spread?" and regression-detecting knob changes.
    @Column(name = "knobs_json", columnDefinition = "TEXT")
    private String knobsJson;
}
