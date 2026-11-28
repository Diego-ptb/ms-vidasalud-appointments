package cl.duoc.vidasalud.appointments.client;

import java.time.Instant;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import cl.duoc.vidasalud.appointments.domain.Appointment;

/**
 * Entrega los hechos del dominio al microservicio de streaming.
 *
 * Este servicio no habla Kafka: no conoce topicos, particiones ni serializers,
 * y su pom no incluye el cliente. Igual que con RabbitMQ, anuncia el hecho por
 * HTTP y es ms-vidasalud-kafka quien lo convierte en eventos.
 *
 * Que sean dos destinos distintos no es duplicacion: transportan cosas
 * distintas.
 *
 *   RabbitMQ  lleva TRABAJO: emitir el ticket, avisar al paciente, descontar
 *             el cupo. Son tareas con un responsable y un resultado esperado.
 *
 *   Kafka     lleva HECHOS: "la atencion 7 paso a CONFIRMADA". Nadie tiene que
 *             hacer nada con ellos; la reporteria y la auditoria los leen por
 *             su cuenta, cada una a su ritmo y sin afectar a la otra.
 *
 * Un fallo al publicar no voltea la operacion de negocio: la atencion ya quedo
 * guardada. Se registra el error y se sigue.
 */
@Component
public class StreamingClient {

    private static final Logger log = LoggerFactory.getLogger(StreamingClient.class);

    private final RestClient restClient;
    private final String streamingUrl;
    private final String internalKey;

    public StreamingClient(RestClient.Builder builder,
                           @Value("${vidasalud.streaming-url}") String streamingUrl,
                           @Value("${vidasalud.internal-key}") String internalKey) {
        this.restClient = builder.build();
        this.streamingUrl = streamingUrl;
        this.internalKey = internalKey;
    }

    /** Lo que viaja al servicio de streaming. */
    public record EventoRequest(
            Long atencionId,
            String status,
            String patientName,
            String patientEmail,
            Long serviceId,
            Instant scheduledAt,
            String boxCode,
            String actor,
            String correlationId) {
    }

    /** Anuncia que una atencion cambio de estado. */
    public void publicar(Appointment atencion) {
        EventoRequest cuerpo = new EventoRequest(
                atencion.getId(),
                atencion.getStatus() == null ? null : atencion.getStatus().name(),
                atencion.getPatientName(),
                atencion.getPatientEmail(),
                atencion.getServiceId(),
                atencion.getScheduledAt(),
                atencion.getBoxCode(),
                atencion.getCreatedBy(),
                String.valueOf(atencion.getId()));

        try {
            restClient.post()
                    .uri(streamingUrl + "/api/kafka/events/atencion")
                    .header("X-Internal-Key", internalKey)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(cuerpo)
                    .retrieve()
                    .toBodilessEntity();

            log.info("Hecho anunciado al streaming: atencion {} en estado {}",
                    cuerpo.atencionId(), cuerpo.status());

        } catch (Exception e) {
            log.error("No se pudo anunciar la atencion {} al streaming. "
                    + "La operacion de negocio ya quedo guardada.",
                    cuerpo.atencionId(), e);
        }
    }
}
