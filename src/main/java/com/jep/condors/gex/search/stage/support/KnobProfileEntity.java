package com.jep.condors.gex.search.stage.support;

import java.time.Instant;

import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

@Entity
@Table(name = "knob_profile")
@Getter
@Setter
public class KnobProfileEntity {

	@PrePersist
	public void onCreate() {
	    this.createdAt = Instant.now();
	}
	
    @Id
    @GeneratedValue
    private Long id;

    private String profileName;

    private String description;

    private boolean systemGenerated;

    private Instant createdAt;
}