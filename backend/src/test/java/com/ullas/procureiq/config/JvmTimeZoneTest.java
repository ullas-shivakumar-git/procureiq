package com.ullas.procureiq.config;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.TimeZone;

import static org.assertj.core.api.Assertions.assertThat;

class JvmTimeZoneTest {

    private final TimeZone original = TimeZone.getDefault();

    @AfterEach
    void restore() {
        TimeZone.setDefault(original);
    }

    @Test
    void replacesLegacyIndiaId() {
        TimeZone.setDefault(TimeZone.getTimeZone("Asia/Calcutta"));
        JvmTimeZone.useCanonicalId();
        assertThat(TimeZone.getDefault().getID()).isEqualTo("Asia/Kolkata");
    }

    @Test
    void leavesOtherZonesAlone() {
        TimeZone.setDefault(TimeZone.getTimeZone("Europe/London"));
        JvmTimeZone.useCanonicalId();
        assertThat(TimeZone.getDefault().getID()).isEqualTo("Europe/London");
    }
}
