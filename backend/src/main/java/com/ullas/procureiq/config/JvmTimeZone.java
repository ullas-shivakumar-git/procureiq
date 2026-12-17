package com.ullas.procureiq.config;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.env.EnvironmentPostProcessor;
import org.springframework.core.env.ConfigurableEnvironment;

import java.util.Map;
import java.util.TimeZone;

/**
 * The Postgres JDBC driver sends the JVM's time zone id when it connects. Windows maps India to the
 * legacy id "Asia/Calcutta", which newer Postgres builds (such as the pgvector image) reject with
 * "invalid value for parameter TimeZone". Swapping in the canonical id changes nothing else: both ids
 * name the same zone.
 *
 * <p>Registered in META-INF/spring.factories so it runs before any bean (and any connection) exists,
 * both from main() and in @SpringBootTest.
 */
public class JvmTimeZone implements EnvironmentPostProcessor {

    private static final Map<String, String> LEGACY_TO_CANONICAL = Map.of(
            "Asia/Calcutta", "Asia/Kolkata",
            "Asia/Katmandu", "Asia/Kathmandu",
            "Asia/Saigon", "Asia/Ho_Chi_Minh");

    @Override
    public void postProcessEnvironment(ConfigurableEnvironment environment, SpringApplication application) {
        useCanonicalId();
    }

    public static void useCanonicalId() {
        String canonical = LEGACY_TO_CANONICAL.get(TimeZone.getDefault().getID());
        if (canonical != null) {
            TimeZone.setDefault(TimeZone.getTimeZone(canonical));
        }
    }
}
