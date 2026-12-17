package com.prowosma.backend.repository;

import com.prowosma.backend.model.Kudos;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.mongodb.repository.MongoRepository;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

public interface KudosRepository extends MongoRepository<Kudos, String> {
    Page<Kudos> findByOrganizationId(String organizationId, Pageable pageable);
    Page<Kudos> findByOrganizationIdAndValue(String organizationId, String value, Pageable pageable);
    List<Kudos> findByOrganizationIdAndCreatedAtGreaterThanEqualAndCreatedAtLessThan(String organizationId, LocalDateTime from, LocalDateTime to);
    long countByOrganizationIdAndFromEmailAndCreatedAtGreaterThanEqual(String organizationId, String fromEmail, LocalDateTime since);
    Optional<Kudos> findByIdAndOrganizationId(String id, String organizationId);
}
