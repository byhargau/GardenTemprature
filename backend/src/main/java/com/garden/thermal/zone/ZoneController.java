package com.garden.thermal.zone;

import java.util.List;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.garden.thermal.common.ApiException;
import com.garden.thermal.common.SecurityUtil;
import com.garden.thermal.zone.dto.ZoneRequest;

import jakarta.validation.Valid;

@RestController
@RequestMapping("/api/zones")
public class ZoneController {

    private final ZoneRepository zones;

    public ZoneController(ZoneRepository zones) {
        this.zones = zones;
    }

    /**
     * The caller's own zones. Works for both humans (JWT) and devices (X-Api-Key),
     * so sensors discover exactly the zones they're allowed to write to.
     */
    @GetMapping
    public List<Zone> list() {
        return zones.findByOwnerId(SecurityUtil.currentUserId());
    }

    @GetMapping("/{id}")
    public Zone get(@PathVariable Long id) {
        return zones.findByIdAndOwnerId(id, SecurityUtil.currentUserId())
            .orElseThrow(() -> new ApiException(404, "Zone not found"));
    }

    @PostMapping
    public ResponseEntity<Zone> create(@Valid @RequestBody ZoneRequest req) {
        Zone zone = new Zone();
        zone.setName(req.name());
        zone.setDescription(req.description());
        zone.setSurfaceType(req.surfaceType());
        // Ownership is taken from the authenticated user, never from the payload.
        zone.setOwnerId(SecurityUtil.currentUserId());
        return ResponseEntity.status(HttpStatus.CREATED).body(zones.save(zone));
    }

    @PutMapping("/{id}")
    public Zone update(@PathVariable Long id, @Valid @RequestBody ZoneRequest req) {
        Zone zone = zones.findByIdAndOwnerId(id, SecurityUtil.currentUserId())
            .orElseThrow(() -> new ApiException(404, "Zone not found"));
        zone.setName(req.name());
        zone.setDescription(req.description());
        zone.setSurfaceType(req.surfaceType());
        return zones.save(zone);
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> delete(@PathVariable Long id) {
        Zone zone = zones.findByIdAndOwnerId(id, SecurityUtil.currentUserId())
            .orElseThrow(() -> new ApiException(404, "Zone not found"));
        zones.delete(zone);
        return ResponseEntity.noContent().build();
    }
}
