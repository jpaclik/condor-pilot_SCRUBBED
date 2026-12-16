package com.jep.condors.gex.search;

import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;

import org.springframework.stereotype.Component;

@Component
public class MarketContextBuilder {

    public MarketContext build(String expirationDate) {

        Instant now = Instant.now();
        LocalDate today = LocalDate.now();
        LocalDate expDateLdt = LocalDate.parse(expirationDate);
        long dte = ChronoUnit.DAYS.between(today, expDateLdt);

        return new MarketContext(today, expDateLdt, dte, now);
    }

}
