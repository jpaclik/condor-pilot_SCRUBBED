package com.jep.condors.backtest.outcome;

import java.util.List;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import lombok.RequiredArgsConstructor;

@RestController
@RequestMapping("/backtest/outcome")
@RequiredArgsConstructor
public class BacktestOutcomeController {

    private static final List<String> ALL_EXPIRATIONS = List.of(
            // 2022: bear market / rate-shock
            "2022-03-18", "2022-06-17", "2022-09-16", "2022-12-16",
            // 2023: recovery + AI bull run
            "2023-03-17", "2023-06-16", "2023-09-15", "2023-12-15",
            // 2024: pre-election bull, Yen-carry VIX spike, Trump rally
            "2024-03-15", "2024-06-21", "2024-09-20", "2024-12-20",
            // 2026: original window — bull run, tariff crash, recovery
            "2026-01-16", "2026-02-20", "2026-03-20",
            "2026-04-17", "2026-05-15", "2026-06-18", "2026-07-17"
    );

    private final BacktestOutcomeRunner           runner;
    private final BacktestEntryOutcomeRepository  repository;

    /** POST /backtest/outcome/run?expiration=2026-05-15 */
    @PostMapping("/run")
    public String run(@RequestParam String expiration,
                      @RequestParam(defaultValue = "2.0") double stopMultiplier) {
        int n = runner.runForExpiration(expiration, stopMultiplier);
        return String.format("exp=%s stopMult=%.1f → %d outcomes", expiration, stopMultiplier, n);
    }

    /** POST /backtest/outcome/run-all */
    @PostMapping("/run-all")
    public String runAll(@RequestParam(defaultValue = "2.0") double stopMultiplier) {
        int total = 0;
        for (String exp : ALL_EXPIRATIONS) {
            total += runner.runForExpiration(exp, stopMultiplier);
        }
        return String.format("stopMult=%.1f → %d total outcomes across %d expirations",
                stopMultiplier, total, ALL_EXPIRATIONS.size());
    }

    /** GET /backtest/outcome/count?expiration=2026-05-15 */
    @GetMapping("/count")
    public long count(@RequestParam String expiration) {
        return repository.countByExpiration(expiration);
    }
}
