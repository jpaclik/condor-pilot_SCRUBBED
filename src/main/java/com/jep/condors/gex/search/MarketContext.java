package com.jep.condors.gex.search;

import java.time.Instant;
import java.time.LocalDate;

public record MarketContext(
        LocalDate today,
        LocalDate expirationDate,
        long dte,
        Instant now
) {
}
