package com.jep.condors.data.ordertxs;

import java.util.Objects;
import java.util.regex.Pattern;

import com.jep.tw.shared.data.tasty.transactions.TastyTransactionItem;

public final class LegSignatureUtil {

    private LegSignatureUtil() {}

    /* =========================
     * Signature object
     * ========================= */

    public static final class LegSig {
        public final boolean isCall;
        public final String exp;     // e.g. "7/18/25"
        public final String strike;  // normalized

        public LegSig(boolean isCall, String exp, String strike) {
            this.isCall = isCall;
            this.exp = exp;
            this.strike = normalizeStrike(strike);
        }

        private static String normalizeStrike(String s) {
            if (s == null) return "";
            s = s.trim();
            s = s.replaceAll("([0-9]*\\.[0-9]*?)0+$", "$1");
            s = s.replaceAll("\\.$", "");
            if (!s.contains(".")) {
                s = s.replaceFirst("^0+(?!$)", "");
            }
            return s;
        }

        @Override
        public boolean equals(Object o) {
            if (this == o) return true;
            if (!(o instanceof LegSig)) return false;
            LegSig other = (LegSig) o;
            return isCall == other.isCall
                    && Objects.equals(exp, other.exp)
                    && Objects.equals(strike, other.strike);
        }

        @Override
        public int hashCode() {
            return Objects.hash(isCall, exp, strike);
        }
    }

    /* =========================
     * Parsing logic (verbatim)
     * ========================= */

    private static final Pattern DESC_RE = Pattern.compile(
            "(\\d{1,2})/(\\d{1,2})/(\\d{2,4}).*?\\b(Call|Put)\\b\\s+([0-9]+(?:\\.[0-9]+)?)",
            Pattern.CASE_INSENSITIVE);

    public static LegSig sigFrom(TastyTransactionItem t) {

        if (t == null) {
            return null;
        }

        // 1) Try description
        String desc = t.getDescription();
        if (desc != null) {
            var m = DESC_RE.matcher(desc);
            if (m.find()) {
                int mm = Integer.parseInt(m.group(1));
                int dd = Integer.parseInt(m.group(2));
                String yyRaw = m.group(3);
                int yy = (yyRaw.length() == 2)
                        ? 2000 + Integer.parseInt(yyRaw)
                        : Integer.parseInt(yyRaw);

                boolean isCall = m.group(4).equalsIgnoreCase("call");
                String strike = m.group(5);

                String exp = mm + "/" + dd + "/" + String.valueOf(yy).substring(2);
                return new LegSig(isCall, exp, strike);
            }
        }

        // 2) Fallback: OCC symbol
        String occ = t.getSymbol();
        if (occ != null && occ.length() >= 15) {
            String tail = occ.trim().substring(occ.trim().length() - 15);
            char cp = tail.charAt(6);
            boolean isCall = (cp == 'C' || cp == 'c');

            int strikeInt;
            try {
                strikeInt = Integer.parseInt(tail.substring(7));
            } catch (NumberFormatException e) {
                return null;
            }

            double k = strikeInt / 1000.0;
            String strikeStr = (Math.floor(k) == k)
                    ? String.valueOf((long) k)
                    : String.valueOf(k);

            String exp = Integer.parseInt(tail.substring(2, 4))
                    + "/" + Integer.parseInt(tail.substring(4, 6))
                    + "/" + tail.substring(0, 2);

            return new LegSig(isCall, exp, strikeStr);
        }

        return null;
    }
}
