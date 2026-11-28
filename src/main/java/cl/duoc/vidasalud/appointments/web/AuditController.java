package cl.duoc.vidasalud.appointments.web;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import cl.duoc.vidasalud.appointments.domain.AuditEvent;
import cl.duoc.vidasalud.appointments.domain.AuditService;
import cl.duoc.vidasalud.appointments.repo.AppointmentRepository;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;

/**
 * Timeline de auditoria.
 *
 * Los eventos llegan del topico Kafka audit.timeline: los consume
 * ms-vidasalud-kafka y los entrega aqui por HTTP. Este servicio no conoce
 * Kafka; solo persiste y expone el historial.
 *
 * Si el timeline esta vacio porque el streaming todavia no ha procesado nada,
 * se deriva del estado actual de las atenciones. Es un respaldo deliberado:
 * una pantalla de auditoria en blanco parece un error del sistema aunque sea
 * solo que el stream aun no corrio.
 */
@RestController
@RequestMapping("/api/audit")
public class AuditController {

    private final AuditService auditoria;
    private final AppointmentRepository repository;

    public AuditController(AuditService auditoria, AppointmentRepository repository) {
        this.auditoria = auditoria;
        this.repository = repository;
    }

    /** Evento que entrega el consumidor del topico. */
    public record AuditEventRequest(
            String eventId,

            @NotNull(message = "El id de la atencion es obligatorio.")
            Long atencionId,

            String eventType,
            String actor,
            String detalle,
            String correlationId,
            Instant timestamp) {
    }

    /**
     * Ingesta de un evento del stream. No la llama un usuario.
     *
     * Responde 400 si el evento viene incompleto: el consumidor interpreta ese
     * 4xx como error definitivo y lo manda al topico DLT en vez de reintentar.
     */
    @PostMapping("/events")
    public ResponseEntity<Map<String, Object>> ingerir(@Valid @RequestBody AuditEventRequest request) {
        try {
            boolean nuevo = auditoria.registrar(
                    request.eventId(), request.atencionId(), request.eventType(),
                    request.actor(), request.detalle(), request.correlationId(),
                    request.timestamp());

            return ResponseEntity.status(nuevo ? HttpStatus.CREATED : HttpStatus.OK)
                    .body(Map.of(
                            "atencionId", request.atencionId(),
                            "registrado", nuevo,
                            "mensaje", nuevo ? "Evento registrado." : "Evento duplicado, ignorado."));

        } catch (IllegalArgumentException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, e.getMessage());
        }
    }

    @GetMapping("/timeline")
    public List<Map<String, Object>> timeline() {
        List<AuditEvent> eventos = auditoria.timeline();

        if (!eventos.isEmpty()) {
            return eventos.stream()
                    .map(e -> Map.<String, Object>of(
                            "id", e.getId(),
                            "appointmentId", e.getAppointmentId(),
                            "eventType", e.getEventType(),
                            "actor", e.getActor(),
                            "detalle", e.getDetalle() == null ? "" : e.getDetalle(),
                            "occurredAt", e.getOccurredAt(),
                            "fuente", "stream de eventos"))
                    .toList();
        }

        // Respaldo mientras el stream no haya procesado eventos.
        AtomicLong seq = new AtomicLong(1);
        return repository.findAll().stream()
                .map(a -> Map.<String, Object>of(
                        "id", seq.getAndIncrement(),
                        "appointmentId", a.getId(),
                        "eventType", "APPOINTMENT_" + a.getStatus(),
                        "actor", a.getCreatedBy() == null ? "sistema" : a.getCreatedBy(),
                        "detalle", "",
                        "occurredAt", a.getUpdatedAt() != null ? a.getUpdatedAt() : a.getCreatedAt(),
                        "fuente", "estado actual"))
                .toList();
    }
}
