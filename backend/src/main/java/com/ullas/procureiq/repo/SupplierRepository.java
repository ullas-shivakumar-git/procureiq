package com.ullas.procureiq.repo;

import com.ullas.procureiq.domain.Category;
import com.ullas.procureiq.domain.Supplier;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface SupplierRepository extends JpaRepository<Supplier, Long> {

    List<Supplier> findByCategory(Category category);
}
