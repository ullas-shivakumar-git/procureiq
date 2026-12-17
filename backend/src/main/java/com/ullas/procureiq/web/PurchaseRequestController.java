package com.ullas.procureiq.web;

import com.ullas.procureiq.security.CurrentActor;
import com.ullas.procureiq.service.AuditEventView;
import com.ullas.procureiq.service.PurchaseRequestService;
import com.ullas.procureiq.service.PurchaseRequestService.ActionCommand;
import com.ullas.procureiq.service.PurchaseRequestService.CreateCommand;
import com.ullas.procureiq.service.PurchaseRequestService.CreateResult;
import com.ullas.procureiq.service.PurchaseRequestView;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;

import java.util.List;

@RestController
@RequestMapping("/api/requests")
@Tag(name = "Purchase requests")
public class PurchaseRequestController {

    private final PurchaseRequestService service;

    public PurchaseRequestController(PurchaseRequestService service) {
        this.service = service;
    }

    @PostMapping
    @Operation(summary = "Create a purchase request from free text",
            description = "Send an Idempotency-Key header to make retries safe: a repeat returns the original request "
                    + "with status 200 and header Idempotent-Replayed: true.")
    public ResponseEntity<PurchaseRequestView> create(
            @Parameter(description = "Client-generated unique key, e.g. a UUID")
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @Valid @RequestBody ApiModels.CreateRequestBody body) {
        CreateResult result = service.create(new CreateCommand(body.text(), CurrentActor.get(), body.requester(),
                body.supplierId(), idempotencyKey, Boolean.TRUE.equals(body.forceRules())));
        if (result.replayed()) {
            return ResponseEntity.ok().header("Idempotent-Replayed", "true").body(result.request());
        }
        var location = ServletUriComponentsBuilder.fromCurrentRequest().path("/{id}")
                .buildAndExpand(result.request().id()).toUri();
        return ResponseEntity.created(location).body(result.request());
    }

    @GetMapping
    @Operation(summary = "All requests, newest first (one query with JOIN FETCH)")
    public List<PurchaseRequestView> list() {
        return service.list();
    }

    @GetMapping("/{id}")
    public PurchaseRequestView get(@PathVariable Long id) {
        return service.get(id);
    }

    @PostMapping("/{id}/approve")
    @Operation(summary = "Approve. 403 for the wrong role or your own request; 409 if expectedVersion is stale "
            + "or the status doesn't allow it.")
    public PurchaseRequestView approve(@PathVariable Long id, @Valid @RequestBody ApiModels.ActionBody body) {
        return service.approve(id, toCommand(body));
    }

    @PostMapping("/{id}/reject")
    public PurchaseRequestView reject(@PathVariable Long id, @Valid @RequestBody ApiModels.ActionBody body) {
        return service.reject(id, toCommand(body));
    }

    @PostMapping("/{id}/issue-po")
    public PurchaseRequestView issuePo(@PathVariable Long id, @Valid @RequestBody ApiModels.ActionBody body) {
        return service.issuePo(id, toCommand(body));
    }

    @GetMapping("/{id}/audit")
    @Operation(summary = "Audit timeline, oldest first")
    public List<AuditEventView> audit(@PathVariable Long id) {
        return service.audit(id);
    }

    private static ActionCommand toCommand(ApiModels.ActionBody body) {
        return new ActionCommand(CurrentActor.get(), body.note(), body.expectedVersion());
    }
}
