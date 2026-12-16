package com.jep.condors.backtest.chain;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestTemplate;
import org.springframework.web.util.UriComponentsBuilder;

/**
 * HTTP client for the ThetaData v3 REST terminal (localhost:25503).
 *
 * All endpoints use format=json and return a flat JSON array of objects,
 * e.g. [{"symbol":"AAPL","expiration":"2024-11-08","strike":220.0,"right":"call",...}, ...]
 */
@Component
public class ThetaDataClient {

    private static final Logger log = LoggerFactory.getLogger(ThetaDataClient.class);
    private static final DateTimeFormatter TD_DATE = DateTimeFormatter.ofPattern("yyyyMMdd");

    private final ThetaDataProperties props;
    private final RestTemplate restTemplate;

    public ThetaDataClient(ThetaDataProperties props) {
        this.props = props;
        this.restTemplate = new RestTemplate();
    }

    /**
     * Lists all available expiration dates for a symbol.
     * Returns dates as "YYYY-MM-DD" strings.
     * Endpoint: GET /v3/option/list/expirations?symbol={symbol}&format=json
     */
    public List<String> fetchExpirations(String symbol) {
        String url = url("/v3/option/list/expirations")
                .queryParam("symbol", symbol)
                .queryParam("format", "json")
                .toUriString();

        List<Map<String, Object>> rows = getList(url);
        return rows.stream()
                .map(r -> str(r, "expiration"))
                .filter(e -> e != null && !e.isBlank())
                .toList();
    }

    /**
     * Lists all available strikes for a symbol+expiration.
     * Endpoint: GET /v3/option/list/strikes?symbol={symbol}&expiration={YYYYMMDD}&format=json
     */
    public List<Double> fetchStrikes(String symbol, String expiration) {
        String url = url("/v3/option/list/strikes")
                .queryParam("symbol", symbol)
                .queryParam("expiration", toTdDate(expiration))
                .queryParam("format", "json")
                .toUriString();

        List<Map<String, Object>> rows = getList(url);
        return rows.stream()
                .map(r -> dbl(r, "strike"))
                .filter(s -> s != null)
                .toList();
    }

    /**
     * Fetches end-of-day OHLC bars for a stock symbol over a date range.
     * Returns one flat map per trading day with fields: date, open, high, low, close, volume.
     *
     * Endpoint: GET /v3/stock/history/ohlc?symbol=…&start_date=…&end_date=…&format=json
     */
    public List<Map<String, Object>> fetchOhlcEod(String symbol, LocalDate startDate, LocalDate endDate) {
        String url = url("/v3/stock/history/ohlc")
                .queryParam("symbol", symbol)
                .queryParam("start_date", startDate.format(TD_DATE))
                .queryParam("end_date", endDate.format(TD_DATE))
                .queryParam("format", "json")
                .toUriString();
        return getList(url);
    }

    /**
     * Fetches end-of-day greeks for ALL strikes and BOTH rights for a symbol+expiration on a date.
     * Returns one flat map per (strike, right) with contract fields merged into the data row.
     *
     * Merged fields: symbol, expiration, strike, right, bid, ask, delta, gamma, theta, vega,
     *   implied_vol, underlying_price, volume, open, high, low, close, timestamp, …
     *
     * Endpoint: GET /v3/option/history/greeks/eod?symbol=…&expiration=…&strike=*&right=both
     *           &start_date=…&end_date=…&format=json
     */
    @SuppressWarnings("unchecked")
    public List<Map<String, Object>> fetchGreeksEod(String symbol, String expiration, LocalDate date) {
        String dateStr = date.format(TD_DATE);
        String url = url("/v3/option/history/greeks/eod")
                .queryParam("symbol", symbol)
                .queryParam("expiration", toTdDate(expiration))
                .queryParam("strike", "*")
                .queryParam("right", "both")
                .queryParam("start_date", dateStr)
                .queryParam("end_date", dateStr)
                .queryParam("format", "json")
                .toUriString();

        // Response structure: [{"contract": {symbol,expiration,strike,right}, "data": [{greeks…}]}]
        // Flatten: merge contract fields into each data row so callers get a single flat map.
        return getList(url).stream()
                .flatMap(envelope -> {
                    Map<String, Object> contract = (Map<String, Object>) envelope.get("contract");
                    List<Map<String, Object>> dataRows = (List<Map<String, Object>>) envelope.get("data");
                    if (contract == null || dataRows == null || dataRows.isEmpty()) return Stream.empty();
                    return dataRows.stream().map(row -> {
                        Map<String, Object> flat = new HashMap<>(row);
                        flat.putAll(contract); // adds symbol, expiration, strike, right
                        return flat;
                    });
                })
                .toList();
    }

    // ------------------------------------------------------------------
    // Helpers
    // ------------------------------------------------------------------

    private UriComponentsBuilder url(String path) {
        return UriComponentsBuilder.fromHttpUrl(props.getBaseUrl() + path);
    }

    /** "YYYY-MM-DD" → "YYYYMMDD" */
    private String toTdDate(String isoDate) {
        return LocalDate.parse(isoDate).format(TD_DATE);
    }

    public static Double dbl(Map<String, Object> row, String field) {
        Object val = row.get(field);
        if (val == null) return null;
        if (val instanceof Number) return ((Number) val).doubleValue();
        try { return Double.parseDouble(val.toString()); } catch (NumberFormatException e) { return null; }
    }

    public static Integer integer(Map<String, Object> row, String field) {
        Object val = row.get(field);
        if (val == null) return null;
        if (val instanceof Number) return ((Number) val).intValue();
        try { return Integer.parseInt(val.toString()); } catch (NumberFormatException e) { return null; }
    }

    public static String str(Map<String, Object> row, String field) {
        Object val = row.get(field);
        return val == null ? null : val.toString();
    }

    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> getList(String url) {
        try {
            log.debug("ThetaData GET {}", url);
            // v3 terminal wraps results in {"response": [...]}
            ResponseEntity<Map<String, Object>> resp = restTemplate.exchange(
                    url, HttpMethod.GET, null,
                    new ParameterizedTypeReference<>() {});
            Map<String, Object> body = resp.getBody();
            if (body == null) return Collections.emptyList();
            Object inner = body.get("response");
            if (!(inner instanceof List)) return Collections.emptyList();
            return (List<Map<String, Object>>) inner;
        } catch (Exception e) {
            log.warn("ThetaData request failed [{}]: {}", url, e.getMessage());
            return Collections.emptyList();
        }
    }
}
