package cl.duoc.vidasalud.appointments.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Instant;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import cl.duoc.vidasalud.appointments.repo.AuditEventRepository;

/**
 * La auditoria se alimenta de un topico Kafka, y Kafka garantiza "al menos una
 * entrega". Que la ingesta sea idempotente no es un adorno: sin eso el timeline
 * mostraria la misma accion repetida y dejaria de servir como evidencia.
 */
@ExtendWith(MockitoExtension.class)
class AuditServiceTest {

    @Mock
    private AuditEventRepository repository;

    private AuditService service;

    @BeforeEach
    void setUp() {
        service = new AuditService(repository);
    }

    @Test
    @DisplayName("Un evento nuevo se registra con sus datos")
    void registraElEvento() {
        when(repository.existsByEventId("evt-1")).thenReturn(false);

        boolean nuevo = service.registrar("evt-1", 7L, "APPOINTMENT_CONFIRMADA",
                "recepcion@vidasalud.cl", "detalle", "7", Instant.now());

        assertThat(nuevo).isTrue();

        ArgumentCaptor<AuditEvent> captor = ArgumentCaptor.forClass(AuditEvent.class);
        verify(repository).save(captor.capture());

        AuditEvent guardado = captor.getValue();
        assertThat(guardado.getEventId()).isEqualTo("evt-1");
        assertThat(guardado.getAppointmentId()).isEqualTo(7L);
        assertThat(guardado.getEventType()).isEqualTo("APPOINTMENT_CONFIRMADA");
        assertThat(guardado.getActor()).isEqualTo("recepcion@vidasalud.cl");
    }

    @Test
    @DisplayName("El mismo evento dos veces se registra una sola vez")
    void esIdempotente() {
        when(repository.existsByEventId("evt-1")).thenReturn(true);

        boolean nuevo = service.registrar("evt-1", 7L, "APPOINTMENT_CONFIRMADA",
                "recepcion@vidasalud.cl", "detalle", "7", Instant.now());

        assertThat(nuevo).isFalse();
        verify(repository, never()).save(any());
    }

    @Test
    @DisplayName("Sin eventId se deriva uno estable del contenido")
    void derivaElIdSiNoViene() {
        // Asi un evento sin identificador propio sigue sin duplicarse.
        when(repository.existsByEventId("7-APPOINTMENT_CERRADA")).thenReturn(false);

        service.registrar(null, 7L, "APPOINTMENT_CERRADA", "admin", null, null, null);

        ArgumentCaptor<AuditEvent> captor = ArgumentCaptor.forClass(AuditEvent.class);
        verify(repository).save(captor.capture());

        assertThat(captor.getValue().getEventId()).isEqualTo("7-APPOINTMENT_CERRADA");
    }

    @Test
    @DisplayName("Sin actor se registra como sistema, no vacio")
    void actorPorOmision() {
        when(repository.existsByEventId(any())).thenReturn(false);

        service.registrar("evt-2", 7L, "APPOINTMENT_CONFIRMADA", "  ", null, null, null);

        ArgumentCaptor<AuditEvent> captor = ArgumentCaptor.forClass(AuditEvent.class);
        verify(repository).save(captor.capture());

        assertThat(captor.getValue().getActor()).isEqualTo("sistema");
    }

    @Test
    @DisplayName("Un evento sin id de atencion es un error definitivo")
    void rechazaEventoSinAtencion() {
        assertThatThrownBy(() -> service.registrar("evt-3", null, "X", "a", null, null, null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("no trae id de atencion");

        verify(repository, never()).save(any());
    }

    @Test
    @DisplayName("Un evento sin tipo tampoco se registra")
    void rechazaEventoSinTipo() {
        assertThatThrownBy(() -> service.registrar("evt-4", 7L, "  ", "a", null, null, null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("no trae tipo");

        verify(repository, never()).save(any());
    }
}
