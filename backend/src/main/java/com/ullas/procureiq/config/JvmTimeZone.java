package com.ullas.procureiq.config;

import java.util.Map;
import java.util.TimeZone;

/**
 * The Postgres JDBC driver sends the JVM's time zone id when it connects. Windows maps India to the
 * legacy id "Asia/Calcutta", which newer Postgres builds (such as the pgvector image) reject with
 * "invalid value for parameter TimeZone". Swapping in the canonical id changes nothing else: both ids
 * name the same zone.
 */
public final class JvmTimeZone {

    private static final Map<String, String> LEGACY_TO_CANONICAL = Map.of(
            "Asia/Calcutta", "Asia/Kolkata",
            "Asia/Katmandu", "Asia/Kathmandu",
            "Asia/Saigon", "Asia/Ho_Chi_Minh");

    private JvmTimeZone() {
    }

    public static void useCanonicalId() {
        String canonical = LEGACY_TO_CANONICAL.get(TimeZone.getDefault().getID());
        if (canonical != null) {
            TimeZone.setDefault(TimeZone.getTimeZone(canonical));
        }
    }
}
