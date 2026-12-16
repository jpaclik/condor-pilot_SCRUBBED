package com.jep.condors.econ;

import java.util.List;

import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import lombok.RequiredArgsConstructor;

@RestController
@RequestMapping(path = "/api/econ-calendar", produces = MediaType.APPLICATION_JSON_VALUE)
@RequiredArgsConstructor
public class EconCalendarController {

    private final EconCalendarService econCalendarService;

    @GetMapping("/upcoming")
    public List<EconCalendarService.EconEvent> upcoming(
            @RequestParam(defaultValue = "45") int days) {
        return econCalendarService.getUpcoming(days);
    }
}
