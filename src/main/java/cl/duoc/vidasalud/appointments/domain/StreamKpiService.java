package cl.duoc.vidasalud.appointments.domain;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * KPIs calculados a partir del stream de eventos.
 *
 * Es la diferencia practica entre consultar y observar. Los KPIs de
 * {@code ReportController} se calculan recorriendo la tabla cada vez que
 * alguien abre el panel: son correctos, pero cuestan una consulta completa y
 * solo reflejan el estado final.
 *
 * Estos se construyen a medida que los eventos ocurren, contando cada
 * transicion. Permiten responder "cuantas atenciones se confirmaron hoy"
 * aunque despues se hayan cerrado, que es justo lo que la tabla ya no sabe.
 *
 * El estado vive en memoria a proposito: la fuente de verdad es el topico
 * appointments.events, con 7 dias de retencion. Si el servicio se reinicia, un
 * consumidor nuevo puede releer el topico desde el principio y reconstruirlo.
 * Eso es lo que significa que el stream sea la fuente de verdad.
 */
@Service
public class StreamKpiService {

    private static final Logger log = LoggerFactory.getLogger(StreamKpiService.class);

    private final Map<String, AtomicLong> porEstado = new ConcurrentHashMap<>();
    private final Map<Long, AtomicLong> porPrestacion = new ConcurrentHashMap<>();
    private final AtomicLong totalEventos = new AtomicLong();

    private volatile Instant ultimoEvento;

    /**
     * Incorpora un evento al calculo.
     *
     * @throws IllegalArgumentException si el evento viene sin estado; el
     *         consumidor lo trata como definitivo y lo manda al topico DLT
     */
    public void registrar(Long atencionId, String status, Long serviceId, Instant ocurridoEn) {
        if (status == null || status.isBlank()) {
            throw new IllegalArgumentException(
                    "El evento de la atencion " + atencionId + " no trae estado.");
        }

        porEstado.computeIfAbsent(status, k -> new AtomicLong()).incrementAndGet();

        if (serviceId != null) {
            porPrestacion.computeIfAbsent(serviceId, k -> new AtomicLong()).incrementAndGet();
        }

        totalEventos.incrementAndGet();
        ultimoEvento = ocurridoEn == null ? Instant.now() : ocurridoEn;

        log.debug("KPI de stream actualizado: atencion {} en estado {}", atencionId, status);
    }

    /** Estado actual de los contadores. */
    public Map<String, Object> kpis() {
        Map<String, Object> transiciones = new LinkedHashMap<>();
        porEstado.forEach((estado, contador) -> transiciones.put(estado, contador.get()));

        Map<String, Object> prestaciones = new LinkedHashMap<>();
        porPrestacion.entrySet().stream()
                .sorted((a, b) -> Long.compare(b.getValue().get(), a.getValue().get()))
                .limit(5)
                .forEach(e -> prestaciones.put(String.valueOf(e.getKey()), e.getValue().get()));

        Map<String, Object> resultado = new LinkedHashMap<>();
        // Etiqueta generica: este servicio no conoce el nombre del topico.
        resultado.put("fuente", "stream de eventos");
        resultado.put("eventosProcesados", totalEventos.get());
        resultado.put("transicionesPorEstado", transiciones);
        resultado.put("topPrestaciones", prestaciones);
        resultado.put("ultimoEvento", ultimoEvento == null ? null : ultimoEvento.toString());
        return resultado;
    }
}
