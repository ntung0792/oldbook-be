package com.oldbook.chat;

import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.oldbook.common.Text;

/** Finds amounts of money that the AI wrote although nobody told them to it. */
final class Amounts {

	private static final Pattern NUMBER = Pattern.compile("(?<![\\p{L}\\p{N}.,])(\\d{1,3}(?:[.,]\\d{3})+|\\d{1,9}(?:[.,]\\d{1,2})?)"
			+ "\\s*(?:(k|nghin|ngan)|(trieu|tr))?\\s*(d|dong|vnd|₫)?(?![\\p{L}\\p{N}])");

	private Amounts() {
	}

	/** @param known everything that the AI has read */
	static Set<Long> unknown(String answer, String known) {
		Set<Long> amounts = in(answer, true);
		amounts.removeAll(in(known, false));
		return amounts;
	}

	/** @param onlyMoney leaves out numbers without a unit, such as a year */
	private static Set<Long> in(String text, boolean onlyMoney) {
		Set<Long> amounts = new TreeSet<>();
		Matcher number = NUMBER.matcher(Text.forSearch(text));
		while (number.find()) {
			boolean thousand = number.group(2) != null;
			boolean million = number.group(3) != null;
			if (onlyMoney && !thousand && !million && number.group(4) == null) {
				continue;
			}
			String digits = number.group(1);
			double amount = Double.parseDouble(digits.matches("\\d{1,3}([.,]\\d{3})+") ? digits.replaceAll("[.,]", "")
					: digits.replace(',', '.'));
			amounts.add(Math.round(amount * (thousand ? 1_000 : million ? 1_000_000 : 1)));
		}
		return amounts;
	}
}
