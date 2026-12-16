package com.jep.condors.service;

import com.microsoft.playwright.*;
import com.microsoft.playwright.options.ScreenshotType;

import java.nio.file.Paths;
import java.util.List;

public class OptionAlphaScreenshotCapture {

    // Symbols to capture
    private static final List<String> SYMBOLS = List.of("JNJ", "WMT", "MCD");

    public static void main(String[] args) throws Exception {

        // ---------------------------------------------------------------
        // BEFORE running this program:
        // 1. Launch Chrome with remote debugging enabled:
        //    "C:\Program Files\Google\Chrome\Application\chrome.exe" --remote-debugging-port=9222
        // 2. Manually log in to https://app.optionalpha.com in that Chrome window
        // 3. Then run this program
        // ---------------------------------------------------------------

        try (Playwright playwright = Playwright.create()) {

            System.out.println("Connecting to Chrome via CDP...");
            Browser browser = playwright.chromium().connectOverCDP("http://localhost:9222");

            // Use the existing browser context (your logged-in session)
            BrowserContext context = browser.contexts().get(0);
            Page page = context.pages().get(0);

            System.out.println("Connected. Current URL: " + page.url());

            for (String symbol : SYMBOLS) {
                captureSymbolTabs(page, symbol);
            }

            System.out.println("All done.");

            // Do NOT call browser.close() here — that would close your real Chrome
        }
    }

    private static void captureSymbolTabs(Page page, String symbol) throws Exception {

        System.out.println("Processing symbol: " + symbol);

        // Navigate to the screener or search for the symbol
        // Adjust this URL pattern if Option Alpha uses a different route
        page.navigate("https://app.optionalpha.com/screener/" + symbol);
        page.waitForLoadState();
        page.waitForTimeout(2000); // let the panel fully render

        // --- Locate and click the Stats tab ---
        Locator statsTab = page.locator("text=Stats");
        statsTab.waitFor(new Locator.WaitForOptions().setTimeout(15000));
        statsTab.click();
        page.waitForTimeout(1000);

        captureRightPanel(page, symbol, "stats");

        // --- Click the Technicals tab ---
        page.locator("text=Technicals").click();
        page.waitForTimeout(1000);

        captureRightPanel(page, symbol, "technicals");

        System.out.println("  Saved: " + symbol + "_stats.png and " + symbol + "_technicals.png");
    }

    private static void captureRightPanel(Page page, String symbol, String tabName) {

        String filename = symbol + "_" + tabName + ".png";

        // Try a scoped element screenshot first.
        // Inspect the right panel in Chrome DevTools to confirm the selector.
        // Common candidates are tried in order below.
        String[] panelSelectors = {
            "[class*='symbol-detail']",
            "[class*='right-panel']",
            "[class*='detail-panel']",
            "[class*='stock-detail']",
            "[class*='panel--right']"
        };

        for (String selector : panelSelectors) {
            Locator panel = page.locator(selector).first();
            if (panel.count() > 0) {
                try {
                    panel.screenshot(new Locator.ScreenshotOptions()
                            .setPath(Paths.get(filename))
                            .setType(ScreenshotType.PNG));
                    System.out.println("  Captured with selector: " + selector);
                    return;
                } catch (Exception e) {
                    System.err.println("  Selector " + selector + " found but screenshot failed: " + e.getMessage());
                }
            }
        }

        // Fallback: full page screenshot if no panel selector matched
        System.err.println("  No panel selector matched — saving full page screenshot for " + filename);
        page.screenshot(new Page.ScreenshotOptions()
                .setPath(Paths.get(filename))
                .setType(ScreenshotType.PNG)
                .setFullPage(false));
    }
}