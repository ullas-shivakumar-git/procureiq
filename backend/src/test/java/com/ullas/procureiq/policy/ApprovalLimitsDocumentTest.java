package com.ullas.procureiq.policy;

import com.ullas.procureiq.config.ProcureIqProperties;
import com.ullas.procureiq.domain.ApprovalLevel;
import com.ullas.procureiq.service.PolicyEngine;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.config.YamlPropertiesFactoryBean;
import org.springframework.core.io.ClassPathResource;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Properties;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The approval-limits policy is text that an agent quotes back to people; PolicyEngine is the code that
 * actually routes requests. This test fails if either changes without the other.
 */
class ApprovalLimitsDocumentTest {

    @Test
    void documentAgreesWithApplicationYml() throws IOException {
        YamlPropertiesFactoryBean yaml = new YamlPropertiesFactoryBean();
        yaml.setResources(new ClassPathResource("application.yml"));
        Properties props = yaml.getObject();
        BigDecimal autoLimit = new BigDecimal(props.getProperty("procureiq.policy.auto-limit"));
        BigDecimal managerLimit = new BigDecimal(props.getProperty("procureiq.policy.manager-limit"));

        String doc = new ClassPathResource("policies/policy-approval-limits.md").getContentAsString(StandardCharsets.UTF_8);
        String autoRow = row(doc, "Automatic approval");
        String managerRow = row(doc, "| Manager");
        String financeRow = row(doc, "| Finance");

        assertThat(autoRow).contains("Below");
        assertThat(amount(autoRow)).isEqualByComparingTo(autoLimit);

        assertThat(managerRow).contains("up to and including");
        String[] range = managerRow.split("up to and including");
        assertThat(amount(range[0])).isEqualByComparingTo(autoLimit);
        assertThat(amount(range[1])).isEqualByComparingTo(managerLimit);

        assertThat(financeRow).contains("Above");
        assertThat(amount(financeRow)).isEqualByComparingTo(managerLimit);

        // And the wording matches PolicyEngine's boundaries: below / up to and including / above.
        PolicyEngine engine = new PolicyEngine(new ProcureIqProperties(
                new ProcureIqProperties.Llm("none", null, null, null, Duration.ofSeconds(1), 400, true),
                new ProcureIqProperties.Policy(autoLimit, managerLimit, new BigDecimal("1.2")),
                new ProcureIqProperties.Cache(10),
                new ProcureIqProperties.Quotes(Duration.ofMillis(800), 1),
                null));
        assertThat(engine.approvalLevel(autoLimit.subtract(BigDecimal.ONE))).isEqualTo(ApprovalLevel.AUTO);
        assertThat(engine.approvalLevel(autoLimit)).isEqualTo(ApprovalLevel.MANAGER);
        assertThat(engine.approvalLevel(managerLimit)).isEqualTo(ApprovalLevel.MANAGER);
        assertThat(engine.approvalLevel(managerLimit.add(BigDecimal.ONE))).isEqualTo(ApprovalLevel.FINANCE);
    }

    private static String row(String doc, String marker) {
        return doc.lines().filter(l -> l.startsWith("|") && l.contains(marker)).findFirst()
                .orElseThrow(() -> new AssertionError("No table row with '" + marker + "' in policy-approval-limits.md"));
    }

    private static BigDecimal amount(String text) {
        return AmountText.firstAmount(text).orElseThrow(() -> new AssertionError("No amount in: " + text));
    }
}
