package cl.duoc.vidasalud.appointments.repo;

import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;

import cl.duoc.vidasalud.appointments.domain.AuditEvent;

public interface AuditEventRepository extends JpaRepository<AuditEvent, Long> {

    /** Base de la idempotencia: evita registrar dos veces el mismo evento. */
    boolean existsByEventId(String eventId);

    List<AuditEvent> findAllByOrderByOccurredAtDesc();
}
