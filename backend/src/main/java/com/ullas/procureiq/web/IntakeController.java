package com.ullas.procureiq.web;

import com.ullas.procureiq.service.IntakePreview;
import com.ullas.procureiq.service.PurchaseRequestService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/intake")
@Tag(name = "Intake")
public class IntakeController {

    private final PurchaseRequestService service;

    public IntakeController(PurchaseRequestService service) {
        this.service = service;
    }

    @PostMapping("/preview")
    @Operation(summary = "Parse free text into a purchase request preview (extraction, suppliers, policy). Nothing is saved.")
    public IntakePreview preview(@Valid @RequestBody ApiModels.PreviewRequest body) {
        return service.preview(body.text(), Boolean.TRUE.equals(body.forceRules()));
    }
}
