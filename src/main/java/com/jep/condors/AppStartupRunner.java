package com.jep.condors;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Component
@Order(1)
@RequiredArgsConstructor
@Slf4j
public class AppStartupRunner implements ApplicationRunner {

    private final CleanupDbService cleanupService;

    // This runs on app startup
    @Override
    public void run(ApplicationArguments args) {
        cleanupService.resetStaleState();
    }
}
