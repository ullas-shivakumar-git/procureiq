package com.ullas.procureiq.service;

import com.ullas.procureiq.ai.ExtractedIntake;

import java.util.List;

/**
 * Everything the intake screen shows before submit. Nothing is saved.
 *
 * @param policy     evaluated against the top-ranked supplier; null when the intake isn't actionable
 * @param actionable false when category or quantity is missing, so the request can't be submitted yet
 */
public record IntakePreview(
        ExtractedIntake extraction,
        List<String> missingFields,
        boolean actionable,
        List<SupplierRecommendation> suppliers,
        PolicyResult policy) {
}
