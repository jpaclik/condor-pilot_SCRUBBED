package com.jep.condors.gex.search.stage.support;

import java.time.Instant;

import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

@Entity
@Table(name = "tuning_knob")
@Getter
@Setter
public class TuningKnobEntity {

    @Id
    @GeneratedValue
    private Long id;

    private String stageKey;

    private String knobName;

    private String value;

    private Instant updatedAt;

}