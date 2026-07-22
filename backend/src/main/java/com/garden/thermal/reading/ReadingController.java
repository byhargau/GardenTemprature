package com.garden.thermal.reading;

import java.util.List;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.garden.thermal.common.ApiException;
import com.garden.thermal.common.SecurityUtil;
import com.garden.thermal.reading.dto.ReadingRequest;
import com.garden.thermal.reading.dto.ZoneStats;
import com.garden.thermal.zone.ZoneRepository;

import jakarta.validation.Valid;

@RestController
@RequestMapping("/api/readings")
public class ReadingController {

    private final ReadingService readings;
    private final ZoneRepository zones;

    public ReadingController(ReadingService readings, ZoneRepository zones) {
        this.readings = readings;
        this.zones = zones;
    }

    /** Ingest a single streaming sensor event (only into a zone the caller owns). */
    @PostMapping
    public ResponseEntity<Void> ingest(@Valid @RequestBody ReadingRequest req) {
        requireOwnedZone(req.zoneId());
        readings.ingest(req);
        return ResponseEntity.status(HttpStatus.ACCEPTED).build();
    }

    /** Ingest a batch of sensor events (every reading must target an owned zone). */
    @PostMapping("/batch")
    public ResponseEntity<Void> ingestBatch(@RequestBody List<ReadingRequest> batch) {
        batch.forEach(r -> requireOwnedZone(r.zoneId()));
        readings.ingestBatch(batch);
        return ResponseEntity.status(HttpStatus.ACCEPTED).build();
    }

    private void requireOwnedZone(Long zoneId) {
        if (zoneId == null || zones.findByIdAndOwnerId(zoneId, SecurityUtil.currentUserId()).isEmpty()) {
            throw new ApiException(404, "Zone not found");
        }
    }

    /**
     * Analytics convenience endpoint (Grafana queries TimescaleDB directly for
     * heavy dashboards; this mirrors the same math for programmatic clients).
     */
    @GetMapping("/zones/{zoneId}/daily-stats")
    public List<ZoneStats> dailyStats(
            @PathVariable long zoneId,
            @RequestParam(defaultValue = "30") int days) {
        // Analytics are readable only for zones the logged-in user owns.
        zones.findByIdAndOwnerId(zoneId, SecurityUtil.currentUserId())
            .orElseThrow(() -> new ApiException(404, "Zone not found"));
        return readings.dailyStats(zoneId, days);
    }
}
