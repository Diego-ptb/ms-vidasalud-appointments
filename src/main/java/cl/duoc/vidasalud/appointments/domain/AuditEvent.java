package cl.duoc.vidasalud.appointments.domain;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/**
 * Evento del timeline de auditoria.
 *
 * No lo escribe ninguna peticion de usuario: llega del topico Kafka
 * audit.timeline, que consume ms-vidasalud-kafka y entrega aqui por HTTP.
 *
 * El eventId es el del mensaje original y tiene restriccion de unicidad, que
 * es lo que hace la ingesta idempotente: Kafka garantiza "al menos una
 * entrega", asi que el mismo evento puede llegar dos veces y la auditoria no
 * puede mostrar la misma accion duplicada.
 */
@Entity
@Table(name = "VS_AUDIT_EVENT")
public class AuditEvent {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "ID")
    private Long id;

    @Column(name = "EVENT_ID", nullable = false, unique = true, length = 64)
    private String eventId;

    @Column(name = "APPOINTMENT_ID", nullable = false)
    private Long appointmentId;

    @Column(name = "EVENT_TYPE", nullable = false, length = 60)
    private String eventType;

    @Column(name = "ACTOR", length = 160)
    private String actor;

    @Column(name = "DETALLE", length = 300)
    private String detalle;

    /** Correlaciona todos los eventos de una misma atencion. */
    @Column(name = "CORRELATION_ID", length = 64)
    private String correlationId;

    @Column(name = "OCCURRED_AT", nullable = false)
    private Instant occurredAt = Instant.now();

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public String getEventId() {
        return eventId;
    }

    public void setEventId(String eventId) {
        this.eventId = eventId;
    }

    public Long getAppointmentId() {
        return appointmentId;
    }

    public void setAppointmentId(Long appointmentId) {
        this.appointmentId = appointmentId;
    }

    public String getEventType() {
        return eventType;
    }

    public void setEventType(String eventType) {
        this.eventType = eventType;
    }

    public String getActor() {
        return actor;
    }

    public void setActor(String actor) {
        this.actor = actor;
    }

    public String getDetalle() {
        return detalle;
    }

    public void setDetalle(String detalle) {
        this.detalle = detalle;
    }

    public String getCorrelationId() {
        return correlationId;
    }

    public void setCorrelationId(String correlationId) {
        this.correlationId = correlationId;
    }

    public Instant getOccurredAt() {
        return occurredAt;
    }

    public void setOccurredAt(Instant occurredAt) {
        this.occurredAt = occurredAt;
    }
}
