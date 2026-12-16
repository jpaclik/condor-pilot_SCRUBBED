package com.jep.condors.gex.profile;

import java.util.List;
import java.util.Objects;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.jep.condors.data.ScoredSpread;

@RestController
@RequestMapping(path = "/gex/profile", produces = MediaType.APPLICATION_JSON_VALUE)
public class GexProfileController {

    private final GexProfileService gexProfileService;

    @Autowired
    public GexProfileController(GexProfileService gexProfileService) {
        this.gexProfileService = gexProfileService;
    }

    @GetMapping("/table")
    public GexProfileResponse loadTable(
            @RequestParam("symbol") String symbol,
            @RequestParam("exp") String expDate,
            @RequestParam(name = "rowsPerSide", required = false, defaultValue = "10") int rowsPerSide) {

        String sym = Objects.requireNonNull(symbol, "symbol").trim().toUpperCase();
        String exp = Objects.requireNonNull(expDate, "exp").trim();

        GexProfileResponse full = gexProfileService.generateGexProfile(sym, exp);

        // Trim to the requested number of rows per side (CALL vs PUT),
        // keeping existing sort order (CALL half first, then PUT; both strike desc).
        List<ScoredSpread> trimmed = GexRowLimiter.limitBySide(full.getRows(), rowsPerSide);

        return GexProfileResponse.builder()
                .symbol(full.getSymbol())
                .expDate(full.getExpDate())
                .currentPrice(full.getCurrentPrice())
                .maxPutStrike(full.getMaxPutStrike())
                .minCallStrike(full.getMinCallStrike())
                .maxPainStrike(full.getMaxPainStrike())
                .atmIv(full.getAtmIv())
                .rows(trimmed)
                .build();
    }
}
