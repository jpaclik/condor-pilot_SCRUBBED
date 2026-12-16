package com.jep.condors.gex.search.stage.support;

import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

@Entity
@Table(
	    name = "knob_profile_value",
	    indexes = {
	        @Index(name="idx_profile", columnList="profileId"),
	        @Index(name="idx_profile_stage", columnList="profileId,stageKey")
	    }
	)
@Getter
@Setter
public class KnobProfileValueEntity {

    @Id
    @GeneratedValue
    private Long id;

    private Long profileId;

    private String stageKey;

    private String knobName;

    private String value;
}
