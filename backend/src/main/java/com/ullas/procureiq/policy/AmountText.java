package com.ullas.procureiq.policy;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Gives rupee amounts one spelling before a policy search.
 *
 * <p>Postgres full-text search reads "₹10L" as the token "10l" and "₹10,00,000" as three separate
 * numbers, so neither matches "10 lakh" in a document. The documents always write amounts as words
 * ("1 lakh", "18 thousand rupees"), and questions are rewritten the same way: ₹10L, 10 lakhs,
 * Rs 10,00,000 and 1000000 rupees all become "10 lakh".
 *
 * <p>The first amount found is also returned as a number, so the answer service can ask PolicyEngine
 * for the approval level instead of trusting a 3B model's lakh and crore arithmetic.
 */
public final class AmountText {

    private static final BigDecimal THOUSAND = BigDecimal.valueOf(1_000);
    private static final BigDecimal LAKH = BigDecimal.valueOf(100_000);
    private static final BigDecimal CRORE = BigDecimal.valueOf(10_000_000);

    private static final String NUMBER = "(\\d[\\d,]*(?:\\.\\d+)?)";

    /**
     * Tried in this order at each position. An amount needs a unit, a currency marker, or digit
     * grouping, so "20 days" or "30 laptops" is never read as money.
     */
    private static final Pattern AMOUNT = Pattern.compile(
            // 10 lakh, ₹10L, 1.5 cr, 50k, Rs 18 thousand
            "(?:(?:₹|\\brs\\.?|\\binr)\\s*)?" + NUMBER + "\\s*(crores?|cr|lakhs?|lacs?|l|thousand|k)\\b"
                    // ₹50,000, Rs. 500, INR 1200
                    + "|(?:₹|\\brs\\.?|\\binr)\\s*" + NUMBER
                    // 1200 rupees
                    + "|" + NUMBER + "\\s*(?:rupees|inr)\\b"
                    // 10,00,000 or 1,000,000 with no marker: grouping alone says it's an amount
                    + "|\\b(\\d{1,3}(?:,\\d{2,3})+)\\b",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    private AmountText() {
    }

    /** The question with every amount spelled the way the documents spell it. */
    public static String normalize(String text) {
        Matcher m = AMOUNT.matcher(text);
        StringBuilder out = new StringBuilder();
        int last = 0;
        while (m.find()) {
            out.append(text, last, m.start()).append(words(amount(m)));
            last = m.end();
        }
        out.append(text, last, text.length());
        return out.toString();
    }

    /** The first rupee amount in the text, if any. */
    public static Optional<BigDecimal> firstAmount(String text) {
        Matcher m = AMOUNT.matcher(text);
        return m.find() ? Optional.of(amount(m)) : Optional.empty();
    }

    private static BigDecimal amount(Matcher m) {
        if (m.group(1) != null) {
            return number(m.group(1)).multiply(multiplier(m.group(2)));
        }
        for (int g = 3; g <= 5; g++) {
            if (m.group(g) != null) {
                return number(m.group(g));
            }
        }
        throw new IllegalStateException("matched without a number: " + m.group());
    }

    private static BigDecimal number(String digits) {
        return new BigDecimal(digits.replace(",", ""));
    }

    private static BigDecimal multiplier(String unit) {
        return switch (unit.toLowerCase(Locale.ROOT)) {
            case "crore", "crores", "cr" -> CRORE;
            case "lakh", "lakhs", "lac", "lacs", "l" -> LAKH;
            default -> THOUSAND; // thousand, k
        };
    }

    /** 1000000 -> "10 lakh", 150000 -> "1.5 lakh", 18000 -> "18 thousand", 500 -> "500 rupees". */
    static String words(BigDecimal amount) {
        if (amount.compareTo(CRORE) >= 0) {
            return plain(amount.divide(CRORE)) + " crore";
        }
        if (amount.compareTo(LAKH) >= 0) {
            return plain(amount.divide(LAKH)) + " lakh";
        }
        if (amount.compareTo(THOUSAND) >= 0) {
            return plain(amount.divide(THOUSAND)) + " thousand";
        }
        return plain(amount) + " rupees";
    }

    private static String plain(BigDecimal value) {
        return value.setScale(2, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString();
    }
}
