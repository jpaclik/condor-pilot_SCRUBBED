package com.jep.condors.econ;

import java.util.List;

import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import lombok.RequiredArgsConstructor;

@RestController
@RequestMapping(path = "/api/market-calendar", produces = MediaType.APPLICATION_JSON_VALUE)
@RequiredArgsConstructor
public class MarketCalendarPageController {

    private final MarketCalendarPageService service;

    @GetMapping
    public List<MarketCalendarPageService.MonthView> get(
            @RequestParam(defaultValue = "14") int months) {
        return service.buildCalendar(months);
    }
}
