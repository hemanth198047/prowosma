package com.prowosma.backend.repository;

import com.prowosma.backend.model.SpotlightPrefs;
import org.springframework.data.mongodb.repository.MongoRepository;

import java.util.Optional;

public interface SpotlightPrefsRepository extends MongoRepository<SpotlightPrefs, String> {
    Optional<SpotlightPrefs> findByOrganizationId(String organizationId);
}
