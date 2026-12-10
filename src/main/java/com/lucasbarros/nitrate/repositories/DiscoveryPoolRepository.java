package com.lucasbarros.nitrate.repositories;

import com.lucasbarros.nitrate.entities.DiscoveryPoolEntry;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface DiscoveryPoolRepository extends JpaRepository<DiscoveryPoolEntry, Long> {
    List<DiscoveryPoolEntry> findAllByOrderByDiscoveryScoreDesc();
}
