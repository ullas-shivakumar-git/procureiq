package com.ullas.procureiq;

import com.ullas.procureiq.config.JvmTimeZone;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

@SpringBootApplication
@ConfigurationPropertiesScan
public class ProcureIqApplication {

    static {
        // Runs before any connection is opened, in main() and in @SpringBootTest alike.
        JvmTimeZone.useCanonicalId();
    }

    public static void main(String[] args) {
        SpringApplication.run(ProcureIqApplication.class, args);
    }
}
