package com.prowosma.backend.repository;

import com.prowosma.backend.model.OverdueExplanation;
import org.springframework.data.mongodb.repository.MongoRepository;

import java.util.Collection;
import java.util.List;

public interface OverdueExplanationRepository extends MongoRepository<OverdueExplanation, String> {
    List<OverdueExplanation> findByOrganizationIdAndTaskIdIn(String organizationId, Collection<String> taskIds);
}
