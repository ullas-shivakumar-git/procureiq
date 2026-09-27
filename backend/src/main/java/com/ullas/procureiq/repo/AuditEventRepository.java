package com.ullas.procureiq.repo;

import com.ullas.procureiq.domain.AuditEvent;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface AuditEventRepository extends JpaRepository<AuditEvent, Long> {

    List<AuditEvent> findByRequestIdOrderByAtAscIdAsc(Long requestId);
}
