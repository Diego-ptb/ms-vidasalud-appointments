package cl.duoc.vidasalud.appointments.domain;

import java.time.Instant;
import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import cl.duoc.vidasalud.appointments.repo.AuditEventRepository;

/**
 * Timeline de auditoria, alimentado por el stream.
 *
 * Los eventos llegan del topico Kafka audit.timeline. Este servicio solo sabe
 * de negocio: no conoce Kafka, ni particiones, ni offsets.
 */
@Service
public class AuditService {

    private static final Logger log = LoggerFactory.getLogger(AuditService.class);

    private final AuditEventRepository repository;

    public AuditService(AuditEventRepository repository) {
        this.repository = repository;
    }

    /**
     * Registra un evento del timeline.
     *
     * Es idempotente por el eventId: Kafka garantiza "al menos una entrega",
     * asi que el mismo evento puede llegar dos veces, y la auditoria no puede
     * mostrar la misma accion duplicada.
     *
     * @return true si se registro, false si ya estaba
     * @throws IllegalArgumentException si el evento viene incompleto; el
     *         consumidor lo interpreta como definitivo y lo manda al DLT
     */
    @Transactional
    public boolean registrar(String eventId, Long appointmentId, String eventType,
                             String actor, String detalle, String correlationId,
                             Instant occurredAt) {

        if (appointmentId == null) {
            throw new IllegalArgumentException("El evento de auditoria no trae id de atencion.");
        }
        if (eventType == null || eventType.isBlank()) {
            throw new IllegalArgumentException(
                    "El evento de la atencion " + appointmentId + " no trae tipo.");
        }

        String id = (eventId == null || eventId.isBlank())
                ? appointmentId + "-" + eventType
                : eventId;

        if (repository.existsByEventId(id)) {
            log.debug("Evento de auditoria {} ya registrado; se ignora el duplicado.", id);
            return false;
        }

        AuditEvent evento = new AuditEvent();
        evento.setEventId(id);
        evento.setAppointmentId(appointmentId);
        evento.setEventType(eventType);
        evento.setActor(actor == null || actor.isBlank() ? "sistema" : actor);
        evento.setDetalle(detalle);
        evento.setCorrelationId(correlationId);
        evento.setOccurredAt(occurredAt == null ? Instant.now() : occurredAt);

        repository.save(evento);

        log.info("Auditoria registrada: {} sobre la atencion {} por {}",
                eventType, appointmentId, evento.getActor());
        return true;
    }

    /** Timeline completo, del evento mas reciente al mas antiguo. */
    public List<AuditEvent> timeline() {
        return repository.findAllByOrderByOccurredAtDesc();
    }

    /** Cuantos eventos hay registrados. */
    public long total() {
        return repository.count();
    }
}
