package com.jep.condors.indicators;

import java.util.ArrayList;
import java.util.List;

import com.jep.tw.shared.data.tradier.DayQuote;

public final class DmiAdxAdapters {
	private DmiAdxAdapters() {
	}

	/** Convert your DayQuote list to DmiAdx.Bar list. */
	public static List<DmiAdx.Bar> toBars(List<DayQuote> quotes) {
		List<DmiAdx.Bar> out = new ArrayList<>();
		if (quotes == null)
			return out;
		for (DayQuote q : quotes) {
			if (q == null)
				continue;
			// Promote float -> double; ignore date/volume for DMI/ADX
			out.add(new DmiAdx.Bar(q.getHigh(), q.getLow(), q.getClose()));
		}
		return out;
	}

	/** Convenience: compute with default period=14. */
	public static DmiAdx.Result compute(List<DayQuote> quotes) {
		return compute(quotes, 14);
	}

	/** Compute with explicit period. Requires at least period+1 quotes. */
	public static DmiAdx.Result compute(List<DayQuote> quotes, int period) {
		List<DmiAdx.Bar> bars = toBars(quotes);
		return DmiAdx.compute(bars, period);
	}
}
