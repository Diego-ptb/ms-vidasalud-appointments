package cl.duoc.vidasalud.appointments.web;

import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import cl.duoc.vidasalud.appointments.domain.Appointment;
import cl.duoc.vidasalud.appointments.domain.AppointmentStatus;
import cl.duoc.vidasalud.appointments.domain.StreamKpiService;
import cl.duoc.vidasalud.appointments.repo.AppointmentRepository;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;

/**
 * KPIs del panel de operaciones, por dos caminos distintos.
 *
 *   /kpis    se calcula consultando la tabla. Refleja el estado final de cada
 *            atencion y cuesta una consulta completa cada vez.
 *
 *   /stream  se construye a partir del topico Kafka appointments.events, que
 *            consume ms-vidasalud-kafka y entrega aqui por HTTP. Cuenta cada
 *            transicion a medida que ocurre, asi que sabe cuantas atenciones
 *            se confirmaron hoy aunque despues se hayan cerrado.
 *
 * Tener los dos permite mostrar en la presentacion la diferencia entre
 * consultar el estado y observar el flujo.
 *
 * Este servicio no conoce Kafka: solo recibe eventos ya deserializados.
 */
@RestController
@RequestMapping("/api/report")
public class ReportController {

    private final AppointmentRepository repository;
    private final StreamKpiService stream;

    public ReportController(AppointmentRepository repository, StreamKpiService stream) {
        this.repository = repository;
        this.stream = stream;
    }

    /** Evento que entrega el consumidor del topico appointments.events. */
    public record StreamEventRequest(
            @NotNull(message = "El id de la atencion es obligatorio.")
            Long atencionId,
            String status,
            Long serviceId,
            Instant timestamp) {
    }

    /**
     * Ingesta de un evento del stream. No la llama un usuario.
     *
     * Responde 400 si el evento no trae estado: el consumidor interpreta ese
     * 4xx como definitivo y lo manda al topico DLT en vez de reintentarlo.
     */
    @PostMapping("/events")
    public ResponseEntity<Map<String, Object>> ingerir(@Valid @RequestBody StreamEventRequest request) {
        try {
            stream.registrar(request.atencionId(), request.status(),
                    request.serviceId(), request.timestamp());

            return ResponseEntity.status(HttpStatus.ACCEPTED)
                    .body(Map.of("atencionId", request.atencionId(), "mensaje", "Evento incorporado."));

        } catch (IllegalArgumentException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, e.getMessage());
        }
    }

    /** KPIs construidos a partir del stream de eventos. */
    @GetMapping("/stream")
    public Map<String, Object> kpisDeStream() {
        return stream.kpis();
    }

    @GetMapping("/kpis")
    public Map<String, Object> kpis(@RequestParam(defaultValue = "last24h") String range) {
        Instant since = Instant.now().minus(Duration.ofHours(parseHours(range)));
        List<Appointment> all = repository.findAll().stream()
                .filter(a -> a.getCreatedAt() != null && a.getCreatedAt().isAfter(since))
                .toList();

        long active = all.stream()
                .filter(a -> a.getStatus() == AppointmentStatus.CONFIRMADA
                        || a.getStatus() == AppointmentStatus.EN_ESPERA
                        || a.getStatus() == AppointmentStatus.EN_ATENCION)
                .count();

        double avgWait = all.stream()
                .filter(a -> a.getUpdatedAt() != null)
                .mapToLong(a -> Duration.between(a.getCreatedAt(), a.getUpdatedAt()).toMinutes())
                .average().orElse(0);

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("range", range);
        result.put("total", all.size());
        result.put("active", active);
        result.put("closed", all.stream().filter(a -> a.getStatus() == AppointmentStatus.CERRADA).count());
        result.put("cancelled", all.stream().filter(a -> a.getStatus() == AppointmentStatus.CANCELADA).count());
        result.put("avgWaitMinutes", Math.round(avgWait));
        return result;
    }

    @GetMapping("/top-services")
    public List<Map<String, Object>> topServices(@RequestParam(defaultValue = "last7d") String range) {
        Instant since = Instant.now().minus(Duration.ofHours(parseHours(range)));
        return repository.findAll().stream()
                .filter(a -> a.getCreatedAt() != null && a.getCreatedAt().isAfter(since))
                .collect(Collectors.groupingBy(Appointment::getServiceId, Collectors.counting()))
                .entrySet().stream()
                .sorted(Map.Entry.<Long, Long>comparingByValue(Comparator.reverseOrder()))
                .limit(5)
                .map(e -> Map.<String, Object>of("serviceId", e.getKey(), "count", e.getValue()))
                .toList();
    }

    private long parseHours(String range) {
        if (range == null) {
            return 24;
        }
        if (range.endsWith("d")) {
            return Long.parseLong(range.replaceAll("[^0-9]", "")) * 24;
        }
        String digits = range.replaceAll("[^0-9]", "");
        return digits.isEmpty() ? 24 : Long.parseLong(digits);
    }
}
