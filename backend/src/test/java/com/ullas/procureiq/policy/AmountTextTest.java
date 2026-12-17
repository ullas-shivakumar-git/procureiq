package com.ullas.procureiq.policy;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.assertThat;

class AmountTextTest {

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "Who approves ₹10L?                  | Who approves 10 lakh?",
            "Who approves 10 lakhs?              | Who approves 10 lakh?",
            "Who approves Rs 10,00,000?          | Who approves 10 lakh?",
            "who approves 1,000,000              | who approves 10 lakh",
            "a 1.5 cr order                      | a 1.5 crore order",
            "chairs at 18k each                  | chairs at 18 thousand each",
            "₹1,50,000 for desks                 | 1.5 lakh for desks",
            "INR 500 delivery fee                | 500 rupees delivery fee",
            "1200 rupees                         | 1.2 thousand",
    })
    void spellsAmountsTheWayTheDocumentsDo(String question, String expected) {
        assertThat(AmountText.normalize(question)).isEqualTo(expected);
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "deliver within 20 days",
            "we need 30 laptops",
            "a 5% fee on 3 orders",
    })
    void leavesPlainNumbersAlone(String text) {
        assertThat(AmountText.normalize(text)).isEqualTo(text);
        assertThat(AmountText.firstAmount(text)).isEmpty();
    }

    @Test
    void firstAmountIsANumber() {
        assertThat(AmountText.firstAmount("Can I buy chairs worth ₹4.8L, then 2 lakh more?"))
                .contains(new BigDecimal("480000.0"));
    }
}
