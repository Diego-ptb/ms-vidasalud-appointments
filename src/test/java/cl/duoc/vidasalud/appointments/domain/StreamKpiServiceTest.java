package cl.duoc.vidasalud.appointments.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class StreamKpiServiceTest {

    private StreamKpiService service;

    @BeforeEach
    void setUp() {
        service = new StreamKpiService();
    }

    @Test
    @DisplayName("Cuenta las transiciones por estado")
    void cuentaLasTransiciones() {
        service.registrar(1L, "CONFIRMADA", 10L, Instant.now());
        service.registrar(2L, "CONFIRMADA", 10L, Instant.now());
        service.registrar(1L, "CERRADA", 10L, Instant.now());

        @SuppressWarnings("unchecked")
        Map<String, Object> estados =
                (Map<String, Object>) service.kpis().get("transicionesPorEstado");

        assertThat(estados).containsEntry("CONFIRMADA", 2L).containsEntry("CERRADA", 1L);
    }

    @Test
    @DisplayName("Conserva el historial que la tabla ya no sabe")
    void recuerdaTransicionesPasadas() {
        // Esta es la diferencia con consultar la tabla: la atencion 1 acabo
        // CERRADA, pero el stream recuerda que paso por CONFIRMADA.
        service.registrar(1L, "CONFIRMADA", 10L, Instant.now());
        service.registrar(1L, "CERRADA", 10L, Instant.now());

        @SuppressWarnings("unchecked")
        Map<String, Object> estados =
                (Map<String, Object>) service.kpis().get("transicionesPorEstado");

        assertThat(estados).containsKey("CONFIRMADA");
        assertThat(service.kpis().get("eventosProcesados")).isEqualTo(2L);
    }

    @Test
    @DisplayName("Ordena las prestaciones por demanda")
    void ordenaLasPrestaciones() {
        service.registrar(1L, "CONFIRMADA", 10L, Instant.now());
        service.registrar(2L, "CONFIRMADA", 10L, Instant.now());
        service.registrar(3L, "CONFIRMADA", 20L, Instant.now());

        @SuppressWarnings("unchecked")
        Map<String, Object> top = (Map<String, Object>) service.kpis().get("topPrestaciones");

        assertThat(top.keySet().iterator().next()).isEqualTo("10");
    }

    @Test
    @DisplayName("Un evento sin estado es un error definitivo")
    void rechazaEventoSinEstado() {
        assertThatThrownBy(() -> service.registrar(1L, null, 10L, Instant.now()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("no trae estado");

        assertThat(service.kpis().get("eventosProcesados")).isEqualTo(0L);
    }

    @Test
    @DisplayName("Un evento sin prestacion se cuenta igual en los estados")
    void toleraEventoSinPrestacion() {
        service.registrar(1L, "SOLICITADA", null, Instant.now());

        assertThat(service.kpis().get("eventosProcesados")).isEqualTo(1L);
    }

    @Test
    @DisplayName("Sin eventos, los KPIs salen vacios y no fallan")
    void sinEventosNoFalla() {
        assertThat(service.kpis().get("eventosProcesados")).isEqualTo(0L);
        assertThat(service.kpis().get("ultimoEvento")).isNull();
    }
}
