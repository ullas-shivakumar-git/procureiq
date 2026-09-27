package com.ullas.procureiq.config;

import com.ullas.procureiq.domain.Category;
import com.ullas.procureiq.domain.Supplier;
import com.ullas.procureiq.repo.SupplierRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.CommandLineRunner;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.util.List;

/** Seeds 12 fictional suppliers across the 5 categories on an empty database. */
@Component
public class DataSeeder implements CommandLineRunner {

    private static final Logger log = LoggerFactory.getLogger(DataSeeder.class);

    private final SupplierRepository suppliers;

    public DataSeeder(SupplierRepository suppliers) {
        this.suppliers = suppliers;
    }

    @Override
    public void run(String... args) {
        if (suppliers.count() > 0) {
            return;
        }
        List<Supplier> seed = List.of(
                s("Techwave Systems", Category.IT_HARDWARE, 4.6, true, 12, 72_000, "Bangalore"),
                s("Northstar Computing", Category.IT_HARDWARE, 4.8, true, 21, 69_000, "Pune"),
                s("Silicon Bay Traders", Category.IT_HARDWARE, 4.1, false, 7, 78_000, "Bangalore"),
                s("CloudNine Licensing", Category.SOFTWARE, 4.5, true, 2, 12_000, "Bangalore"),
                s("ByteSoft Resellers", Category.SOFTWARE, 3.9, false, 3, 10_500, "Mumbai"),
                s("PaperTrail Stationers", Category.OFFICE_SUPPLIES, 4.2, true, 3, 150, "Bangalore"),
                s("Inkwell Office Mart", Category.OFFICE_SUPPLIES, 3.7, false, 5, 130, "Chennai"),
                s("QuickSupply Co", Category.OFFICE_SUPPLIES, 4.0, true, 4, 160, "Hyderabad"),
                s("ErgoNest Furniture", Category.FURNITURE, 4.7, true, 20, 14_000, "Bangalore"),
                s("UrbanDesk Interiors", Category.FURNITURE, 4.0, false, 12, 11_500, "Pune"),
                s("SparkleClean Facility Services", Category.FACILITIES_SERVICES, 4.3, true, 5, 25_000, "Bangalore"),
                s("SecureGuard Services", Category.FACILITIES_SERVICES, 3.8, false, 7, 22_000, "Delhi"));
        suppliers.saveAll(seed);
        log.info("Seeded {} suppliers", seed.size());
    }

    private static Supplier s(String name, Category category, double rating, boolean preferred,
                              int deliveryDays, long typicalPrice, String city) {
        return new Supplier(name, category, rating, preferred, deliveryDays, BigDecimal.valueOf(typicalPrice), city);
    }
}
