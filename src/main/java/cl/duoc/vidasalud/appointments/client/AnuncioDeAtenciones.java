package cl.duoc.vidasalud.appointments.client;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import cl.duoc.vidasalud.appointments.domain.Appointment;
import cl.duoc.vidasalud.appointments.domain.AtencionEventos;

/**
 * Anuncia los hechos del dominio a las dos plataformas, en el momento correcto.
 *
 * Es la unica implementacion de {@link AtencionEventos} que ve el dominio.
 * {@code AppointmentService} llama a {@code confirmada(...)} y no sabe que
 * detras hay dos servicios ni dos tecnologias distintas.
 *
 * Que sean dos destinos no es duplicacion: transportan cosas distintas.
 *
 *   mensajeria  lleva TRABAJO: emitir el ticket, avisar al paciente, descontar
 *               el cupo. Tareas con un responsable y un resultado esperado.
 *
 *   streaming   lleva HECHOS: "la atencion 7 paso a CONFIRMADA". Nadie tiene
 *               que hacer nada con ellos; la reporteria y la auditoria los leen
 *               por su cuenta, cada una a su ritmo.
 *
 * El envio ocurre DESPUES del commit de la transaccion. Dentro de ella, el
 * cambio todavia no es visible para nadie mas: un consumidor rapido podria
 * leer la base y encontrar el estado anterior. Es el problema de la escritura
 * dual, y falla de forma intermitente segun quien gane la carrera. Ya nos paso
 * una vez con una atencion que acabo en la DLQ por eso.
 *
 * Si la transaccion termina en rollback no se anuncia nada, que es lo correcto:
 * no se avisa de un hecho que no llego a ocurrir.
 */
@Component
public class AnuncioDeAtenciones implements AtencionEventos {

    private static final Logger log = LoggerFactory.getLogger(AnuncioDeAtenciones.class);

    private final MensajeriaClient mensajeria;
    private final StreamingClient streaming;

    public AnuncioDeAtenciones(MensajeriaClient mensajeria, StreamingClient streaming) {
        this.mensajeria = mensajeria;
        this.streaming = streaming;
    }

    @Override
    public void confirmada(Appointment atencion) {
        alConfirmarLaTransaccion(atencion, () -> {
            mensajeria.confirmada(atencion);
            streaming.publicar(atencion);
        });
    }

    @Override
    public void cancelada(Appointment atencion) {
        alConfirmarLaTransaccion(atencion, () -> {
            mensajeria.cancelada(atencion);
            streaming.publicar(atencion);
        });
    }

    /**
     * Ejecuta el anuncio cuando la transaccion en curso haga commit.
     *
     * Sin transaccion activa anuncia de inmediato, para que el componente siga
     * siendo usable desde una prueba o un flujo sin transaccion sin que el
     * llamante tenga que saber en cual de los dos casos esta.
     */
    private void alConfirmarLaTransaccion(Appointment atencion, Runnable anuncio) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            anuncio.run();
            return;
        }

        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                anuncio.run();
            }

            @Override
            public void afterCompletion(int estado) {
                if (estado == STATUS_ROLLED_BACK) {
                    log.info("Transaccion revertida: no se anuncia la atencion {}.",
                            atencion.getId());
                }
            }
        });
    }
}
