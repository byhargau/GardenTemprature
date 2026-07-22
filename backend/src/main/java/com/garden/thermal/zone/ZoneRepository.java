package com.garden.thermal.zone;

import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

public interface ZoneRepository extends JpaRepository<Zone, Long> {
    List<Zone> findByOwnerId(Long ownerId);
    Optional<Zone> findByIdAndOwnerId(Long id, Long ownerId);
    List<Zone> findByOwnerIdIsNull();
}
