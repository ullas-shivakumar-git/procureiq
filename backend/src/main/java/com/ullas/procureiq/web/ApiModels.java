package com.ullas.procureiq.web;

import com.ullas.procureiq.domain.Category;
import com.ullas.procureiq.domain.Supplier;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;

/** Request bodies and small response shapes for the REST API. */
public final class ApiModels {

    private ApiModels() {
    }

    public record PreviewRequest(
            @Schema(example = "Need 25 laptops for new joiners in Bangalore by 15 Oct, budget around 20 lakh")
            @NotBlank @Size(max = 2000) String text,
            @Schema(description = "Skip the LLM and use the rule-based extractor") Boolean forceRules) {
    }

    public record CreateRequestBody(
            @Schema(example = "Need 25 laptops for new joiners in Bangalore by 15 Oct, budget around 20 lakh")
            @NotBlank @Size(max = 2000) String text,
            @Schema(description = "Ignored unless the token is an AGENT's: then the employee the request is for. "
                    + "Everyone else raises requests as themselves.", example = "asha")
            @Size(max = 100) String requester,
            @Schema(description = "Override the top-ranked supplier") Long supplierId,
            Boolean forceRules) {
    }

    public record ActionBody(
            @Schema(description = "Ignored: the actor is the signed-in user", deprecated = true)
            @Size(max = 100) String actor,
            @Size(max = 500) String note,
            @Schema(description = "Version the client last saw; a mismatch returns 409") Long expectedVersion) {
    }

    public record SupplierView(Long id, String name, Category category, double rating, boolean preferred,
                               int avgDeliveryDays, BigDecimal typicalUnitPrice, String city) {

        static SupplierView from(Supplier s) {
            return new SupplierView(s.getId(), s.getName(), s.getCategory(), s.getRating(), s.isPreferred(),
                    s.getAvgDeliveryDays(), s.getTypicalUnitPrice(), s.getCity());
        }
    }
}
