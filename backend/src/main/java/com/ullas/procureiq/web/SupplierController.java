package com.ullas.procureiq.web;

import com.ullas.procureiq.domain.Category;
import com.ullas.procureiq.repo.SupplierRepository;
import com.ullas.procureiq.service.QuoteService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.data.domain.Sort;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/suppliers")
@Tag(name = "Suppliers")
public class SupplierController {

    private final SupplierRepository suppliers;
    private final QuoteService quotes;

    public SupplierController(SupplierRepository suppliers, QuoteService quotes) {
        this.suppliers = suppliers;
        this.quotes = quotes;
    }

    @GetMapping
    @Transactional(readOnly = true)
    public List<ApiModels.SupplierView> list() {
        return suppliers.findAll(Sort.by("category", "name")).stream().map(ApiModels.SupplierView::from).toList();
    }

    @GetMapping("/quotes")
    @Operation(summary = "Live quotes from every supplier in a category, fetched in parallel with a deadline")
    public QuoteService.QuoteResponse quotes(@RequestParam Category category, @RequestParam int qty) {
        return quotes.quotes(category, qty);
    }
}
