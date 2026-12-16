package com.jep.condors.controllers;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import com.jep.condors.scheduling.SchedulingService;

import lombok.RequiredArgsConstructor;

/*
 * Test endpoints for SchedulingService
 */

@RestController
@RequiredArgsConstructor
@ConditionalOnProperty(
        name = "condor.scheduling.enabled",
        havingValue = "true",
        matchIfMissing = true
)
public class SchedulingTestController {

	private final SchedulingService schedulingService;
	
	@GetMapping(value = "/schedule-service/five-seconds", produces = MediaType.TEXT_PLAIN_VALUE)
	public String fiveSeconds() {
		schedulingService.everyFiveSeconds(null, null, true);
		return "OK";
	}

	@GetMapping(value = "/schedule-service/thirty-seconds", produces = MediaType.TEXT_PLAIN_VALUE)
	public String thirtySeconds() {
		schedulingService.everyThirtySeconds(null, null, true);
		return "OK";
	}

	@GetMapping(value = "/schedule-service/prep-five-minutes", produces = MediaType.TEXT_PLAIN_VALUE)
	public String prepFiveMinutes() {
		schedulingService.prepForFiveMinuteTasks(null, null, true);
		return "OK";
	}

	@GetMapping(value = "/schedule-service/two-minutes", produces = MediaType.TEXT_PLAIN_VALUE)
	public String twoMinutes() {
		schedulingService.everyTwoMinutes(null, null, true);
		return "OK";
	}

	@GetMapping(value = "/schedule-service/thirty-minutes", produces = MediaType.TEXT_PLAIN_VALUE)
	public String thirtyMinutes() {
		schedulingService.everyThirtyMinutes(null, null, true);
		return "OK";
	}


	
}
