package com.jep.condors.data.ordertxs;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.List;

import com.jep.tw.shared.data.tasty.transactions.TastyTransactionItem;

import lombok.Data;

@Data
public class OrderTxsGroup {
	private String symbol;
	private String expDateCsv;						// Expiration date(s) - comma-separated
	private List<TastyTransactionItem> txItems;
	private OrderType orderType;
	private Strategy strategy;
	private String legsSummary;
	private float orderPrice;

	public OrderTxsGroup(List<TastyTransactionItem> txItems) {
		this.txItems = txItems;
		this.symbol = txItems.get(0).getUnderlyingSymbol();
		this.expDateCsv = getExpDateList( txItems );
		this.orderPrice = getOrderPrice();
		processItems();
	}
	
	public enum OrderType { open, close, roll_strikes, roll_dates };
	public enum Strategy { verticalSpread, ironCondor, callOption, putOption };
	
	public void processItems() {
	    // Normalize to legs
	    List<Leg> legs = this.txItems.stream()
	        .map(OrderTxsGroup::toLeg)
	        .toList();

	    boolean anyOpen  = legs.stream().anyMatch(L -> L.isOpen);
	    boolean anyClose = legs.stream().anyMatch(L -> !L.isOpen);

	    // ---- OrderType: open / close / roll_strikes / roll_dates
	    OrderType ot;
	    if (anyOpen && anyClose) {
	        // Roll: decide dates vs strikes
	        var openExpiries  = legs.stream().filter(L -> L.isOpen).map(L -> L.expiry).distinct().toList();
	        var closeExpiries = legs.stream().filter(L -> !L.isOpen).map(L -> L.expiry).distinct().toList();
	        boolean dateChanged = openExpiries.stream().anyMatch(e -> !closeExpiries.contains(e))
	                              || closeExpiries.stream().anyMatch(e -> !openExpiries.contains(e));
	        ot = dateChanged ? OrderType.roll_dates : OrderType.roll_strikes;
	    } else if (anyOpen) {
	        ot = OrderType.open;
	    } else {
	        ot = OrderType.close;
	    }
	    setOrderType(ot);

	    // ---- Strategy: ironCondor vs verticalSpread
	    // Use the “active” side (OPEN legs unless this is a pure CLOSE)
	    List<Leg> basis = (ot == OrderType.close)
	            ? legs.stream().filter(L -> !L.isOpen).toList()
	            : legs.stream().filter(L -> L.isOpen).toList();

	    long hasCalls = basis.stream().filter(L -> L.isCall).count();
	    long hasPuts  = basis.stream().filter(L -> !L.isCall).count();

	    Strategy strat;
	    if (hasCalls > 0 && hasPuts > 0) {
	        strat = Strategy.ironCondor;
	    } else if (hasCalls > 0) {
	        // If only calls
	        strat = (hasCalls == 1) ? Strategy.callOption : Strategy.verticalSpread;
	    } else if (hasPuts > 0) {
	        // If only puts
	        strat = (hasPuts == 1) ? Strategy.putOption : Strategy.verticalSpread;
	    } else {
	        // Fallback (shouldn't normally happen)
	        strat = Strategy.verticalSpread;
	    }

	    setStrategy(strat);

	    // ---- Build summary string for your table textarea
	    setLegsSummary(buildLegsSummaryForTable());
	}
	
	public float getOrderPrice() {
	    if (txItems == null || txItems.isEmpty()) return 0f;

	    java.math.BigDecimal sum = java.math.BigDecimal.ZERO;

	    for (TastyTransactionItem t : txItems) {
	        if (t == null) continue;

	        // --- price ---
	        Object pRaw = t.getPrice();
	        if (pRaw == null) continue;
	        String pStr = String.valueOf(pRaw).trim();
	        if (pStr.isEmpty() || "null".equalsIgnoreCase(pStr)) continue;

	        java.math.BigDecimal price;
	        try {
	            price = new java.math.BigDecimal(pStr);
	        } catch (NumberFormatException ex) {
	            continue; // skip malformed price
	        }

	        // --- sign from valueEffect (Credit=+1, Debit=-1), fallback to action if missing ---
	        int sign = 0;
	        String ve = t.getValueEffect();
	        if (ve != null) {
	            if ("Credit".equalsIgnoreCase(ve)) sign = +1;
	            else if ("Debit".equalsIgnoreCase(ve)) sign = -1;
	        }
	        if (sign == 0) {
	            String action = t.getAction();
	            if (action != null) {
	                if (action.startsWith("Sell")) sign = +1;
	                else if (action.startsWith("Buy")) sign = -1;
	            }
	        }
	        if (sign == 0) continue; // still unknown, skip

	        // --- quantity (defaults to 1 if missing/malformed) ---
	        java.math.BigDecimal qty = java.math.BigDecimal.ONE;
	        Object qRaw = t.getQuantity();
	        if (qRaw != null) {
	            try {
	                qty = new java.math.BigDecimal(String.valueOf(qRaw).trim());
	            } catch (NumberFormatException ignore) { /* keep qty=1 */ }
	        }

	        // apply sign and add: use negate() to avoid BigDecimal.valueOf(sign) issues
	        java.math.BigDecimal signedPrice = (sign > 0) ? price : price.negate();
	        sum = sum.add(signedPrice.multiply(qty));
	    }

	    return sum.floatValue();
	}
	
	public boolean isVerticalSpread() {
	    List<Leg> legs = this.txItems.stream().map(OrderTxsGroup::toLeg).toList();
	    if (legs.isEmpty()) return false;

	    boolean onlyCalls = legs.stream().allMatch(L -> L.isCall);
	    boolean onlyPuts  = legs.stream().allMatch(L -> !L.isCall);
	    if (!(onlyCalls || onlyPuts)) return false;

	    long distinctStrikes = legs.stream().map(L -> L.strike).distinct().count();
	    if (distinctStrikes != 2) return false;

	    // Check one buy + one sell on the active side
	    List<Leg> opens  = legs.stream().filter(L -> L.isOpen).toList();
	    List<Leg> closes = legs.stream().filter(L -> !L.isOpen).toList();
	    List<Leg> basis  = !opens.isEmpty() ? opens : closes;

	    long buys  = basis.stream().filter(L -> L.isBuy).count();
	    long sells = basis.stream().filter(L -> !L.isBuy).count();

	    return buys == 1 && sells == 1;
	}
	
	private String getExpDateList(List<TastyTransactionItem> txList) {
	    if (txList == null || txList.isEmpty()) return "";

	    java.util.Set<LocalDate> dates = new java.util.HashSet<>();

	    for (TastyTransactionItem t : txList) {
	        boolean added = false;

	        // Prefer parsing from symbol: "META  250919P00695000" -> 2025-09-19
	        String sym = t.getSymbol();
	        if (sym != null && !sym.isBlank()) {
	            try {
	                ParsedOpt po = parseTastySymbol(sym);
	                dates.add(LocalDate.parse(po.expiryIso)); // yyyy-MM-dd
	                added = true;
	            } catch (Exception ignore) { }
	        }

	        // Fallback: parse from description e.g. "Sold 1 META 09/19/25 Put ..."
	        if (!added) {
	            String desc = t.getDescription();
	            if (desc != null) {
	                java.util.regex.Matcher m = java.util.regex.Pattern
	                        .compile("(\\d{1,2}/\\d{1,2}/\\d{2})")
	                        .matcher(desc);
	                if (m.find()) {
	                    try {
	                        DateTimeFormatter inFmt = DateTimeFormatter.ofPattern("M/d/yy", java.util.Locale.US);
	                        dates.add(LocalDate.parse(m.group(1), inFmt));
	                    } catch (Exception ignore) { }
	                }
	            }
	        }
	    }

	    if (dates.isEmpty()) return "";

	    java.util.List<LocalDate> sorted = new java.util.ArrayList<>(dates);
	    java.util.Collections.sort(sorted);

	    DateTimeFormatter outFmt = DateTimeFormatter.ofPattern("M/d/yy", java.util.Locale.US);

	    return sorted.stream().map(outFmt::format)
	            .collect(java.util.stream.Collectors.joining(","));
	}
	
	// In OrderTxsGroup.java
	private static final DateTimeFormatter MONTH_DAY = DateTimeFormatter.ofPattern("MMM d", java.util.Locale.US);

	public String buildLegsSummaryForTable() {
	    if (this.txItems == null || this.txItems.isEmpty()) return "";

	    // Pair each Tasty leg with its parsed Leg + LocalDate for sorting
	    class Row {
	        TastyTransactionItem t;
	        Leg L;
	        LocalDate date;
	    }

	    java.util.List<Row> rows = new java.util.ArrayList<>();
	    for (TastyTransactionItem t : this.txItems) {
	        Leg L = toLeg(t);
	        Row r = new Row();
	        r.t = t;
	        r.L = L;

	        // Prefer expiry parsed from symbol
	        ParsedOpt po = parseTastySymbol(t.getSymbol());
	        r.date = LocalDate.parse(po.expiryIso);
	        rows.add(r);
	    }

	    // Sort for stable output: expiry, call/put, strike, open/close, buy/sell
	    rows.sort((a, b) -> {
	        int cmp = a.date.compareTo(b.date);
	        if (cmp != 0) return cmp;
	        if (a.L.isCall != b.L.isCall) return a.L.isCall ? -1 : 1; // calls first
	        cmp = java.lang.Double.compare(a.L.strike, b.L.strike);
	        if (cmp != 0) return cmp;
	        if (a.L.isOpen != b.L.isOpen) return a.L.isOpen ? -1 : 1; // open before close
	        if (a.L.isBuy != b.L.isBuy)   return a.L.isBuy   ? -1 : 1; // buy before sell
	        return 0;
	    });

	    StringBuilder sb = new StringBuilder();
	    for (Row r : rows) {
	        // Quantity (defaults to 1 if missing/malformed)
	        int qty;
	        try {
	            qty = new java.math.BigDecimal(String.valueOf(r.t.getQuantity())).abs().intValue();
	        } catch (Exception e) {
	            qty = 1;
	        }

	        // Sign: buy = +, sell = -
	        String signedQty = (r.L.isBuy ? " " : "-") + qty;

	        // Expiry "2025-11-21" -> "Nov 21"
	        String expiryStr = MONTH_DAY.format(r.date);

	        String strikeStr = fmtStrike(r.L.strike);
	        String cp = r.L.isCall ? "C" : "P";
	        String abbr = (r.L.isBuy ? (r.L.isOpen ? "BTO" : "BTC")
	                                 : (r.L.isOpen ? "STO" : "STC"));

	        sb.append(signedQty).append(" ")
	          .append(expiryStr).append(" ")
	          .append(strikeStr).append(" ")
	          .append(cp).append(" ")
	          .append(abbr)
	          .append("\n");
	    }

	    if (sb.length() > 0) sb.setLength(sb.length() - 1); // trim trailing newline
	    return sb.toString();
	}
	
	// --- helpers inside OrderTxsGroup -----------------------------------------
	private static final class Leg {
	    String action;          // "Buy to Open", "Sell to Close", etc. (from Tasty)
	    boolean isOpen;         // open vs close
	    boolean isBuy;          // buy vs sell
	    boolean isCall;         // call vs put
	    String expiry;          // "2025-09-19"
	    double strike;          // e.g., 715.0
	    String rawSymbol;       // original "META  250919P00715000"

	    String sideCP() { return isCall ? "CALL" : "PUT"; }
	}

	private static Leg toLeg(TastyTransactionItem t) {
	    Leg L = new Leg();
	    L.action = t.getAction();
	    L.isOpen = L.action.contains("to Open");
	    L.isBuy  = L.action.startsWith("Buy");
	    ParsedOpt po = parseTastySymbol(t.getSymbol());
	    L.isCall = po.isCall;
	    L.expiry = po.expiryIso;   // "YYYY-MM-DD"
	    L.strike = po.strike;
	    L.rawSymbol = t.getSymbol();
	    return L;
	}

	private static final class ParsedOpt {
	    boolean isCall;
	    String expiryIso; // "YYYY-MM-DD"
	    double strike;
	}

	/**
	 * Tasty symbol looks like: "META  250919P00695000"
	 *   [underlying][spaces][YYMMDD][C|P][########]
	 * Strike = last 8 digits divided by 1000 (e.g., 00695000 -> 695.000 -> 695.0)
	 */
	private static ParsedOpt parseTastySymbol(String sym) {
	    // Safe: split once on double space and parse the tail
	    String tail = sym.replaceAll("^\\S+\\s+", ""); // drop underlying and spaces
	    String date = tail.substring(0, 6);
	    char cp = tail.charAt(6);
	    String strikeDigits = tail.substring(7, 15);

	    int yy = Integer.parseInt(date.substring(0, 2)) + 2000;
	    int mm = Integer.parseInt(date.substring(2, 4));
	    int dd = Integer.parseInt(date.substring(4, 6));
	    String expiryIso = String.format("%04d-%02d-%02d", yy, mm, dd);

	    int strikeInt = Integer.parseInt(strikeDigits); // e.g., 00695000 -> 695000
	    double strike = strikeInt / 1000.0;             // -> 695.0

	    ParsedOpt po = new ParsedOpt();
	    po.isCall = (cp == 'C');
	    po.expiryIso = expiryIso;
	    po.strike = strike;
	    return po;
	}

	private static String fmtExpiry(String iso) {
	    // to "MM/dd/yy"
	    String[] p = iso.split("-");
	    return String.format("%s/%s/%s",
	        p[1], p[2], p[0].substring(2));
	}

	private static String fmtStrike(double k) {
	    // whole numbers without .0, else keep .xx if present
	    return (Math.floor(k) == k) ? String.valueOf((long)k) : String.valueOf(k);
	}
	
}
