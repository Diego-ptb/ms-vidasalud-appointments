package cl.duoc.vidasalud.appointments.client;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import cl.duoc.vidasalud.appointments.domain.Appointment;

/**
 * Anuncia los hechos del dominio al microservicio de mensajeria.
 *
 * Este servicio NO habla AMQP: no conoce exchanges, colas ni routing keys, y
 * su pom no incluye el starter de RabbitMQ. Solo sabe que ocurrio un hecho y
 * a quien avisarle. Toda la mensajeria vive en ms-vidasalud-rabbit-admin.
 *
 * Un fallo al avisar NO puede voltear la operacion de negocio: si el servicio
 * de mensajeria esta caido, la atencion ya quedo confirmada en la base y eso
 * vale. Se registra el fallo y se sigue.
 *
 * Quien decide CUANDO se envia es {@link AnuncioDeAtenciones}, que espera al
 * commit de la transaccion.
 */
@Component
public class MensajeriaClient {

    private static final Logger log = LoggerFactory.getLogger(MensajeriaClient.class);

    private final RestClient restClient;
    private final String mensajeriaUrl;
    private final String internalKey;

    public MensajeriaClient(RestClient.Builder builder,
                            @Value("${vidasalud.mensajeria-url}") String mensajeriaUrl,
                            @Value("${vidasalud.internal-key}") String internalKey) {
        this.restClient = builder.build();
        this.mensajeriaUrl = mensajeriaUrl;
        this.internalKey = internalKey;
    }

    /** Lo que viaja al servicio de mensajeria. Es el contrato entre ambos. */
    public record EventoRequest(
            Long atencionId,
            String patientName,
            String patientEmail,
            Long serviceId,
            java.time.Instant scheduledAt,
            String status,
            String boxCode) {
    }

    public void confirmada(Appointment atencion) {
        avisar("atencion-confirmada", atencion);
    }

    public void cancelada(Appointment atencion) {
        avisar("atencion-cancelada", atencion);
    }

    private void avisar(String evento, Appointment atencion) {
        EventoRequest cuerpo = new EventoRequest(
                atencion.getId(),
                atencion.getPatientName(),
                atencion.getPatientEmail(),
                atencion.getServiceId(),
                atencion.getScheduledAt(),
                atencion.getStatus() == null ? null : atencion.getStatus().name(),
                atencion.getBoxCode());

        enviar(evento, cuerpo);
    }

    private void enviar(String evento, EventoRequest cuerpo) {
        try {
            restClient.post()
                    .uri(mensajeriaUrl + "/api/mq/events/" + evento)
                    .header("X-Internal-Key", internalKey)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(cuerpo)
                    .retrieve()
                    .toBodilessEntity();

            log.info("Hecho anunciado a la mensajeria: {} atencionId={}",
                    evento, cuerpo.atencionId());

        } catch (Exception e) {
            log.error("No se pudo anunciar {} de la atencion {} a la mensajeria. "
                    + "La operacion de negocio ya quedo guardada.",
                    evento, cuerpo.atencionId(), e);
        }
    }
}
