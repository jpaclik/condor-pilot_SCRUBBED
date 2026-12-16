package com.jep.condors.gex.defence;

import lombok.AllArgsConstructor;
import lombok.Data;

@Data
@AllArgsConstructor
public class CondorDefenseAnnotatedDecision {
	private CondorDefenseDecision decisionEnum;
	private String description;
}
