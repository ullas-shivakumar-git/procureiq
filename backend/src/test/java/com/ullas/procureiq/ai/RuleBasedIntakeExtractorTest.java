package com.ullas.procureiq.ai;

import com.ullas.procureiq.domain.Category;
import com.ullas.procureiq.domain.ExtractionSource;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;

import static org.assertj.core.api.Assertions.assertThat;

class RuleBasedIntakeExtractorTest {

    /** Pinned "today" so relative dates are deterministic. */
    static final LocalDate TODAY = LocalDate.of(2026, 9, 27);
    static final Clock CLOCK = Clock.fixed(TODAY.atStartOfDay(ZoneId.of("Asia/Kolkata")).toInstant(), ZoneId.of("Asia/Kolkata"));

    private final RuleBasedIntakeExtractor extractor = new RuleBasedIntakeExtractor(CLOCK);

    @Test
    void laptopsWithLakhBudgetAndAbsoluteDate() {
        ExtractedIntake r = extractor.extract("Need 25 laptops for new joiners in Bangalore by 15 Oct, budget around 20 lakh.");
        assertThat(r.quantity()).isEqualTo(25);
        assertThat(r.itemDescription()).isEqualTo("laptops");
        assertThat(r.category()).isEqualTo(Category.IT_HARDWARE);
        assertThat(r.totalBudget()).isEqualByComparingTo("2000000");
        assertThat(r.unitPrice()).isNull();
        assertThat(r.neededBy()).isEqualTo(LocalDate.of(2026, 10, 15));
        assertThat(r.location()).isEqualTo("Bangalore");
        assertThat(r.source()).isEqualTo(ExtractionSource.RULES);
        assertThat(r.missingFields()).isEmpty();
    }

    @Test
    void chairsWithPerUnitRupeePriceAndRelativeWeeks() {
        ExtractedIntake r = extractor.extract("Order 40 ergonomic office chairs for the Pune office within 3 weeks, around ₹12,000 each");
        assertThat(r.quantity()).isEqualTo(40);
        assertThat(r.itemDescription()).isEqualTo("ergonomic office chairs");
        assertThat(r.category()).isEqualTo(Category.FURNITURE);
        assertThat(r.unitPrice()).isEqualByComparingTo("12000");
        assertThat(r.totalBudget()).isNull();
        assertThat(r.neededBy()).isEqualTo(TODAY.plusWeeks(3));
        assertThat(r.location()).isEqualTo("Pune");
    }

    @Test
    void softwareLicencesWithCompactLakhAndOrdinalDate() {
        ExtractedIntake r = extractor.extract("We need 100 Microsoft 365 licences for the Mumbai team from 1st November, budget 15L");
        assertThat(r.quantity()).isEqualTo(100);
        assertThat(r.itemDescription()).isEqualTo("Microsoft 365 licences");
        assertThat(r.category()).isEqualTo(Category.SOFTWARE);
        assertThat(r.totalBudget()).isEqualByComparingTo("1500000");
        assertThat(r.neededBy()).isEqualTo(LocalDate.of(2026, 11, 1));
        assertThat(r.location()).isEqualTo("Mumbai");
    }

    @Test
    void paperWithNoBudgetAndNextWeek() {
        ExtractedIntake r = extractor.extract("Require 5000 A4 paper reams for Chennai office next week");
        assertThat(r.quantity()).isEqualTo(5000);
        assertThat(r.itemDescription()).isEqualTo("A4 paper reams");
        assertThat(r.category()).isEqualTo(Category.OFFICE_SUPPLIES);
        assertThat(r.hasBudget()).isFalse();
        assertThat(r.missingFields()).containsExactly("budget");
        assertThat(r.neededBy()).isEqualTo(TODAY.plusWeeks(1));
        assertThat(r.location()).isEqualTo("Chennai");
    }

    @Test
    void serviceWithoutQuantityFallsBackToKeywordAsItem() {
        ExtractedIntake r = extractor.extract("Deep cleaning service for Bengaluru office in 10 days, Rs 50000");
        assertThat(r.quantity()).isNull();
        assertThat(r.itemDescription()).isEqualTo("cleaning");
        assertThat(r.category()).isEqualTo(Category.FACILITIES_SERVICES);
        assertThat(r.totalBudget()).isEqualByComparingTo("50000");
        assertThat(r.neededBy()).isEqualTo(TODAY.plusDays(10));
        assertThat(r.location()).isEqualTo("Bangalore");
        assertThat(r.isActionable()).isFalse();
        assertThat(r.missingFields()).containsExactly("quantity");
    }

    @Test
    void wordQuantityDozen() {
        ExtractedIntake r = extractor.extract("Please get a dozen whiteboard markers");
        assertThat(r.quantity()).isEqualTo(12);
        assertThat(r.category()).isEqualTo(Category.OFFICE_SUPPLIES);
    }

    @Test
    void dayMonthAlreadyPassedRollsToNextYear() {
        ExtractedIntake r = extractor.extract("10 monitors by 10 Jan");
        assertThat(r.neededBy()).isEqualTo(LocalDate.of(2027, 1, 10));
    }

    @Test
    void crorePriceAndIsoDate() {
        ExtractedIntake r = extractor.extract("200 desktops for Hyderabad by 2026-12-01, total 1.2 cr");
        assertThat(r.quantity()).isEqualTo(200);
        assertThat(r.totalBudget()).isEqualByComparingTo("12000000");
        assertThat(r.neededBy()).isEqualTo(LocalDate.of(2026, 12, 1));
    }

    @Test
    void thousandsSuffixPerUnit() {
        ExtractedIntake r = extractor.extract("3 printers at 25k per unit");
        assertThat(r.quantity()).isEqualTo(3);
        assertThat(r.unitPrice()).isEqualByComparingTo("25000");
        assertThat(r.totalBudget()).isNull();
    }

    @Test
    void barePriceWithEachIsAUnitPrice() {
        ExtractedIntake r = extractor.extract("20 whiteboard markers for the Chennai office next week at 60 each");
        assertThat(r.quantity()).isEqualTo(20);
        assertThat(r.itemDescription()).isEqualTo("whiteboard markers");
        assertThat(r.unitPrice()).isEqualByComparingTo("60");
        assertThat(r.totalBudget()).isNull();

        ExtractedIntake noSymbol = extractor.extract("40 office chairs in Pune within 3 weeks, around 12,000 per unit");
        assertThat(noSymbol.quantity()).isEqualTo(40);
        assertThat(noSymbol.unitPrice()).isEqualByComparingTo("12000");
    }

    @Test
    void quantityIsStillFoundWhenALaterNumberSaysEach() {
        ExtractedIntake r = extractor.extract("need 5 monitors, 2 each for the Pune desks");
        assertThat(r.quantity()).isEqualTo(5);
    }

    @Test
    void gibberishYieldsAllMissing() {
        ExtractedIntake r = extractor.extract("hello there");
        assertThat(r.missingFields())
                .containsExactly("itemDescription", "category", "quantity", "budget", "neededBy", "location");
    }
}
