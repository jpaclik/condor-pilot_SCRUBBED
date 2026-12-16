package com.jep.condors.gex.backtest;

import java.io.FileWriter;
import java.io.InputStream;
import java.io.PrintWriter;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;

import com.jep.condors.data.ScoredSpread;
import com.jep.condors.gex.open.DebitVerticalBuilder;
import com.jep.condors.gex.open.SpreadTypeDecider;
import com.jep.tw.shared.data.tradier.Greeks;
import com.jep.tw.shared.data.tradier.Option;

/**
 * Track 2 validation harness. GUARDED — runs only with -DrunDebitBacktest=true. Read-only JDBC,
 * no Spring context, no DB writes. Reconstructs historical debit verticals with the real builder,
 * scores them with the real scoreDebitVertical (GEX shift = 0), holds to expiry, writes a per-trade
 * CSV, and prints a quintile / Spearman / POP-calibration / slippage summary.
 */
class DebitBacktestRunner {

    private static final int TARGET_DTE = 45;
    private static final int DTE_LO = 40, DTE_HI = 50;
    private static final double HYG_ARTIFACT_DEBIT_FRAC = 0.15;

    private final DebitVerticalBuilder builder = new DebitVerticalBuilder();
    private final SpreadTypeDecider decider = new SpreadTypeDecider();

    private record Trade(String symbol, String expiration, int dte, boolean isCall,
                         double kLong, double kShort, double width,
                         double debitMid, double debitCons, double rr, double score, double pop,
                         double undEntry, double undExpiry,
                         double rorMid, double rorCons, boolean winMid, boolean winCons) {}

    @Test
    void runDebitBacktest() throws Exception {
        Assumptions.assumeTrue(Boolean.getBoolean("runDebitBacktest"),
                "set -DrunDebitBacktest=true to run the Track 2 debit backtest");

        Properties p = new Properties();
        try (InputStream in = getClass().getResourceAsStream("/application.properties")) {
            p.load(in);
        }
        String url = p.getProperty("spring.datasource.url");
        String user = p.getProperty("spring.datasource.username");
        String pass = p.getProperty("spring.datasource.password");

        List<Trade> trades = new ArrayList<>();

        try (Connection c = DriverManager.getConnection(url, user, pass)) {
            c.setReadOnly(true);

            // One entry per (symbol, expiration): the snapshot whose DTE is closest to TARGET_DTE.
            String entrySql =
                "SELECT symbol, expiration, snapshot_date, dte FROM (" +
                "  SELECT symbol, expiration, snapshot_date, dte, " +
                "         ROW_NUMBER() OVER (PARTITION BY symbol, expiration ORDER BY ABS(dte-?)) rn " +
                "  FROM option_chain_snapshot WHERE dte BETWEEN ? AND ?" +
                ") t WHERE rn = 1";

            List<String[]> entries = new ArrayList<>(); // {symbol, expiration, snapshot_date}
            try (PreparedStatement ps = c.prepareStatement(entrySql)) {
                ps.setInt(1, TARGET_DTE); ps.setInt(2, DTE_LO); ps.setInt(3, DTE_HI);
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        entries.add(new String[]{rs.getString("symbol"), rs.getString("expiration"),
                                rs.getString("snapshot_date")});
                    }
                }
            }
            System.out.println("[backtest] entries=" + entries.size());

            String chainSql = "SELECT strike, option_type, bid, ask, delta, underlying_price " +
                    "FROM option_chain_snapshot WHERE symbol=? AND snapshot_date=? AND expiration=?";
            String expSql = "SELECT close FROM historical_ohlc_snapshot " +
                    "WHERE symbol=? AND trade_date <= ? ORDER BY trade_date DESC LIMIT 1";

            try (PreparedStatement chainPs = c.prepareStatement(chainSql);
                 PreparedStatement expPs = c.prepareStatement(expSql)) {

                for (String[] e : entries) {
                    String symbol = e[0], expiration = e[1], snapDate = e[2];
                    List<Option> chain = new ArrayList<>();
                    double spot = Double.NaN;
                    chainPs.setString(1, symbol); chainPs.setString(2, snapDate); chainPs.setString(3, expiration);
                    try (ResultSet rs = chainPs.executeQuery()) {
                        while (rs.next()) {
                            Option o = new Option();
                            o.strike = (float) rs.getDouble("strike");
                            o.optionType = rs.getString("option_type");
                            o.bid = (float) rs.getDouble("bid");
                            o.ask = (float) rs.getDouble("ask");
                            Greeks g = new Greeks();
                            g.setDelta((float) rs.getDouble("delta"));
                            o.greeks = g;
                            chain.add(o);
                            spot = rs.getDouble("underlying_price");
                        }
                    }
                    if (chain.isEmpty() || Double.isNaN(spot)) continue;

                    // Underlying close at expiry (nearest trading day at/just before expiration).
                    double undExpiry = Double.NaN;
                    expPs.setString(1, symbol); expPs.setString(2, expiration);
                    try (ResultSet rs = expPs.executeQuery()) {
                        if (rs.next()) undExpiry = rs.getDouble("close");
                    }
                    if (Double.isNaN(undExpiry)) continue;

                    for (boolean isCall : new boolean[]{false, true}) {
                        ScoredSpread s = builder.build(chain, isCall, spot);
                        if (s == null) continue;
                        double kLong = s.getLongLeg().getStrike();
                        double kShort = s.getShortLeg().getStrike();
                        double width = Math.abs(kLong - kShort);
                        if (width <= 0) continue;

                        double score = decider.scoreDebitVertical(s, 0.0, 0.0, width);
                        double rr = s.getRewardRiskRatio();
                        double pop = DebitBacktestMath.impliedPop(score, rr);

                        double debitMid = -s.getSpreadFee(); // builder stored spreadFee = -debit(mid)
                        double debitCons = s.getLongLeg().getAsk() - s.getShortLeg().getBid();
                        if (!(debitMid > 0) || !(debitCons > 0)) continue;

                        double pnlMid = DebitBacktestMath.pnl(isCall, kLong, kShort, debitMid, undExpiry);
                        double pnlCons = DebitBacktestMath.pnl(isCall, kLong, kShort, debitCons, undExpiry);
                        double rorMid = DebitBacktestMath.returnOnRisk(pnlMid, debitMid);
                        double rorCons = DebitBacktestMath.returnOnRisk(pnlCons, debitCons);

                        trades.add(new Trade(symbol, expiration, TARGET_DTE, isCall, kLong, kShort, width,
                                debitMid, debitCons, rr, score, pop, spot, undExpiry,
                                rorMid, rorCons, pnlMid > 0, pnlCons > 0));
                    }
                }
            }
        }

        writeCsv(trades);
        printSummary(trades);
        System.out.println("[backtest] trades=" + trades.size());
    }

    private void writeCsv(List<Trade> trades) throws Exception {
        String out = System.getProperty("debitBacktestOut", "target/debit-backtest-results.csv");
        try (PrintWriter w = new PrintWriter(new FileWriter(out))) {
            w.println("symbol,expiration,dte,side,kLong,kShort,width,debitMid,debitCons,rr,score,pop," +
                    "undEntry,undExpiry,rorMid,rorCons,winMid,winCons");
            for (Trade t : trades) {
                w.printf("%s,%s,%d,%s,%.2f,%.2f,%.2f,%.4f,%.4f,%.4f,%.4f,%.4f,%.2f,%.2f,%.4f,%.4f,%d,%d%n",
                        t.symbol(), t.expiration(), t.dte(), t.isCall() ? "CALL" : "PUT",
                        t.kLong(), t.kShort(), t.width(), t.debitMid(), t.debitCons(), t.rr(), t.score(), t.pop(),
                        t.undEntry(), t.undExpiry(), t.rorMid(), t.rorCons(), t.winMid() ? 1 : 0, t.winCons() ? 1 : 0);
            }
        }
        System.out.println("[backtest] wrote " + out);
    }

    private void printSummary(List<Trade> trades) {
        if (trades.isEmpty()) { System.out.println("[backtest] no trades"); return; }
        List<Trade> byScore = new ArrayList<>(trades);
        byScore.sort((a, b) -> Double.compare(a.score(), b.score()));
        int n = byScore.size();

        System.out.println("\n=== Score quintiles (low->high) ===");
        System.out.printf("%-6s %5s %8s %10s %10s%n", "Q", "n", "win%Mid", "avgRoRMid", "avgRoRCons");
        for (int q = 0; q < 5; q++) {
            int lo = q * n / 5, hi = (q + 1) * n / 5;
            List<Trade> bucket = byScore.subList(lo, hi);
            double win = bucket.stream().mapToDouble(t -> t.winMid() ? 1 : 0).average().orElse(0) * 100;
            double rMid = bucket.stream().mapToDouble(Trade::rorMid).average().orElse(0);
            double rCons = bucket.stream().mapToDouble(Trade::rorCons).average().orElse(0);
            System.out.printf("Q%-5d %5d %7.1f%% %+9.3f %+9.3f%n", q + 1, bucket.size(), win, rMid, rCons);
        }

        double[] sc = trades.stream().mapToDouble(Trade::score).toArray();
        double[] rMid = trades.stream().mapToDouble(Trade::rorMid).toArray();
        double[] rCons = trades.stream().mapToDouble(Trade::rorCons).toArray();
        System.out.printf("%nSpearman(score, RoR mid)  = %.3f%n", DebitBacktestMath.spearman(sc, rMid));
        System.out.printf("Spearman(score, RoR cons) = %.3f%n", DebitBacktestMath.spearman(sc, rCons));

        System.out.println("\n=== POP calibration (predicted vs realized win% mid) ===");
        System.out.printf("%-12s %5s %10s %10s%n", "popBucket", "n", "predPOP", "realWin%");
        for (int b = 0; b < 5; b++) {
            final int bIdx = b;
            double blo = b / 5.0, bhi = (b + 1) / 5.0;
            List<Trade> bucket = trades.stream()
                    .filter(t -> t.pop() >= blo && (t.pop() < bhi || (bIdx == 4 && t.pop() <= 1.0)))
                    .toList();
            if (bucket.isEmpty()) continue;
            double pred = bucket.stream().mapToDouble(Trade::pop).average().orElse(0) * 100;
            double real = bucket.stream().mapToDouble(t -> t.winMid() ? 1 : 0).average().orElse(0) * 100;
            System.out.printf("%.2f-%.2f    %5d %9.1f%% %9.1f%%%n", blo, bhi, bucket.size(), pred, real);
        }

        List<Trade> tight = trades.stream().filter(t -> t.debitMid() <= HYG_ARTIFACT_DEBIT_FRAC * t.width()).toList();
        if (!tight.isEmpty()) {
            double wMid = tight.stream().mapToDouble(t -> t.winMid() ? 1 : 0).average().orElse(0) * 100;
            double wCons = tight.stream().mapToDouble(t -> t.winCons() ? 1 : 0).average().orElse(0) * 100;
            double rMidT = tight.stream().mapToDouble(Trade::rorMid).average().orElse(0);
            double rConsT = tight.stream().mapToDouble(Trade::rorCons).average().orElse(0);
            System.out.printf("%n=== Tight/cheap rows (debit <= %.0f%% width), n=%d ===%n",
                    HYG_ARTIFACT_DEBIT_FRAC * 100, tight.size());
            System.out.printf("win%% mid=%.1f cons=%.1f | avgRoR mid=%+.3f cons=%+.3f%n", wMid, wCons, rMidT, rConsT);
        }
    }
}
