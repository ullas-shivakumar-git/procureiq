package com.ullas.procureiq.service;

import java.math.BigDecimal;
import java.math.RoundingMode;

/** Formats rupees with Indian digit grouping: 2000000 -> "₹20,00,000". */
public final class Inr {

    private Inr() {
    }

    public static String format(BigDecimal amount) {
        if (amount == null) {
            return "₹?";
        }
        String digits = amount.setScale(0, RoundingMode.HALF_UP).abs().toPlainString();
        StringBuilder out = new StringBuilder();
        int n = digits.length();
        if (n <= 3) {
            out.append(digits);
        } else {
            String head = digits.substring(0, n - 3);
            String tail = digits.substring(n - 3);
            int first = head.length() % 2;
            if (first == 1) {
                out.append(head, 0, 1).append(',');
            }
            for (int i = first; i < head.length(); i += 2) {
                out.append(head, i, i + 2).append(',');
            }
            out.append(tail);
        }
        return (amount.signum() < 0 ? "-₹" : "₹") + out;
    }
}
