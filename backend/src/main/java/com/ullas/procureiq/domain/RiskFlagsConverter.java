package com.ullas.procureiq.domain;

import jakarta.persistence.AttributeConverter;
import jakarta.persistence.Converter;

import java.util.Arrays;
import java.util.EnumSet;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Stores risk flags as one comma-separated column. An @ElementCollection would need a join table
 * and one extra query per request on the list view (another N+1).
 */
@Converter
public class RiskFlagsConverter implements AttributeConverter<Set<RiskFlag>, String> {

    @Override
    public String convertToDatabaseColumn(Set<RiskFlag> flags) {
        if (flags == null || flags.isEmpty()) {
            return "";
        }
        return flags.stream().map(Enum::name).sorted().collect(Collectors.joining(","));
    }

    @Override
    public Set<RiskFlag> convertToEntityAttribute(String column) {
        EnumSet<RiskFlag> flags = EnumSet.noneOf(RiskFlag.class);
        if (column == null || column.isBlank()) {
            return flags;
        }
        Arrays.stream(column.split(","))
                .map(String::trim)
                .filter(s -> !s.isEmpty())
                .map(RiskFlag::valueOf)
                .forEach(flags::add);
        return flags;
    }
}
