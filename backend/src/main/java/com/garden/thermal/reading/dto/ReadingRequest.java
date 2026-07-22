package com.garden.thermal.reading.dto;

import java.time.Instant;

import jakarta.validation.constraints.NotNull;

public record ReadingRequest(
        @NotNull Long zoneId,
        String sensorId,
        @NotNull Double temperature,
        Instant time) {
}
