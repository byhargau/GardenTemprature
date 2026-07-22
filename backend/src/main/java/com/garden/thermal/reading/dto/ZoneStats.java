package com.garden.thermal.reading.dto;

import java.time.Instant;

public record ZoneStats(
        Instant bucket,
        long zoneId,
        double avgTemp,
        double minTemp,
        double maxTemp,
        Double movingAvg) {
}
