# ms-vidasalud-appointments

Microservicio de **atenciones** del caso VidaSalud · DSY1107 Desarrollo Cloud Native I.

Gestiona el ciclo de vida de una atención y es dueño exclusivo de su base de datos. No se
expone a internet: solo recibe llamadas de `ms-vidasalud-bff`, que ya validó el JWT.

## Máquina de estados

```
SOLICITADA ──► CONFIRMADA ──► EN_ESPERA ──► EN_ATENCION ──► CERRADA
     │              │              │
     └──────────────┴──────────────┴──────► CANCELADA
```

La regla del caso —*no se puede pasar a EN_ATENCIÓN sin CONFIRMAR*— se hace cumplir en
`AppointmentStatus.canMoveTo`. Un salto inválido responde **409 Conflict** indicando qué
transiciones sí están permitidas. Al confirmar se asigna el box.

## Reglas de negocio

- Una atención solo puede agendarse en una **fecha futura** (`@Future` en el DTO y
  verificación en el servicio).
- Un **paciente solo ve y agenda lo suyo**: la lista se filtra por su correo, pedir la
  atención de otro devuelve 404, y al crear se fuerza el email del token ignorando lo que
  venga en el cuerpo.
- Cambiar estados y eliminar son operaciones **solo del personal** (ADMIN, RECEPCIONISTA).

La identidad llega en las cabeceras `X-User`, `X-User-Email` y `X-Roles` que el BFF extrae
del token ya validado; nunca de un parámetro del cliente.

## Endpoints

| Método | Ruta | Descripción |
|---|---|---|
| `GET` | `/api/appointments` | Lista, con filtros `status`, `from`, `to` |
| `GET` | `/api/appointments/{id}` | Detalle |
| `POST` | `/api/appointments` | Crear |
| `PUT` | `/api/appointments/{id}/status` | Cambiar estado |
| `DELETE` | `/api/appointments/{id}` | Eliminar |
| `GET` | `/api/report/kpis?range=last24h` | KPIs de operación |
| `GET` | `/api/report/top-services?range=last7d` | Prestaciones más demandadas |
| `GET` | `/api/audit/timeline` | Trazabilidad, solo lectura |

> **Alcance EP1:** `report` y `audit` viven aquí. En la siguiente etapa se separan en
> `ms-vidasalud-report` y `ms-vidasalud-audit`, consumiendo el tópico Kafka
> `appointments.events`.

## Mensajería y streaming

Este servicio **no habla AMQP ni Kafka**. Su `pom.xml` no incluye ninguno de los dos
clientes y no contiene una sola clase de mensajería.

Al confirmar o cancelar una atención anuncia el hecho por HTTP a los dos servicios que
sí los hablan:

```
AnuncioDeAtenciones
   ├─ MensajeriaClient → ms-vidasalud-rabbit-admin  → RabbitMQ
   └─ StreamingClient  → ms-vidasalud-kafka         → appointments.events, audit.timeline
```

Que sean dos destinos no es duplicación: transportan cosas distintas.

| | Va por RabbitMQ | Va por Kafka |
|---|---|---|
| Qué | **Trabajo**: emitir el ticket, avisar al paciente, descontar el cupo | **Hechos**: "la atención 7 pasó a CONFIRMADA" |
| Quién lo usa | Un responsable por tarea | La reportería y la auditoría, cada una a su ritmo |

El dominio solo ve la interfaz `AtencionEventos`; no sabe que hay dos tecnologías
detrás.

### El anuncio ocurre después del commit

`AnuncioDeAtenciones` registra el envío como una sincronización `afterCommit`. Dentro de
la transacción el cambio todavía no es visible para nadie más, así que un consumidor
rápido podría leer el estado anterior. Es el problema de la escritura dual, y falla de
forma intermitente según quién gane la carrera: ya nos pasó con una atención que acabó
en la DLQ por eso.

Si la transacción termina en rollback no se anuncia nada, que es lo correcto.

Un fallo al anunciar **no** voltea la operación: la atención ya quedó guardada.

### Endpoints internos

Los llaman los consumidores, no los usuarios:

| Método | Ruta | Lo dispara |
|---|---|---|
| `PUT` | `/api/appointments/{id}/ticket` | Cola `q.admision.ticket` |
| `POST` | `/api/report/events` | Tópico `appointments.events` |
| `POST` | `/api/audit/events` | Tópico `audit.timeline` |

Los tres responden **4xx** ante un mensaje inválido y **5xx** ante un fallo transitorio.
Esa distinción es lo que permite al consumidor decidir entre mandar el mensaje a la DLQ
o reintentarlo.

La ingesta de auditoría es **idempotente** por `eventId`: Kafka garantiza "al menos una
entrega", y el timeline no puede mostrar la misma acción duplicada.

### Dos formas de calcular los KPIs

| Ruta | Fuente | Qué sabe |
|---|---|---|
| `/api/report/kpis` | La tabla | El estado final de cada atención |
| `/api/report/stream` | El tópico `appointments.events` | Cada transición que ocurrió |

La segunda responde cosas que la primera ya no puede: cuántas atenciones se confirmaron
hoy, aunque después se hayan cerrado. Es la diferencia entre consultar el estado y
observar el flujo.

Los contadores viven en memoria a propósito. La fuente de verdad es el tópico, con 7
días de retención: si el servicio se reinicia, un consumidor nuevo puede releerlo desde
el principio y reconstruirlos.

## Persistencia

Entidad `Appointment` → tabla `vs_appointment`, vía Spring Data JPA. Hibernate crea el
esquema al arrancar (`ddl-auto: update`).

Dos perfiles:

| Perfil | Base |
|---|---|
| `dev` (por defecto) | H2 en memoria, para desarrollar sin dependencias |
| `supabase` | PostgreSQL gestionado en Supabase |

Los filtros opcionales usan **Specifications** y no JPQL con `:param is null`, porque
PostgreSQL no puede inferir el tipo de un parámetro nulo.

## Ejecutar en local

Requiere **JDK 17+**.

```powershell
$env:JAVA_HOME = "C:\Program Files\Java\jdk-17"
$env:PATH = "$env:JAVA_HOME\bin;$env:PATH"

mvn spring-boot:run                 # perfil dev, H2 en memoria
```

Contra PostgreSQL:

```powershell
$env:SPRING_PROFILES_ACTIVE = "supabase"
$env:DB_APPOINTMENTS_URL = "jdbc:postgresql://<host>.pooler.supabase.com:5432/postgres"
$env:DB_APPOINTMENTS_USER = "postgres.<project-ref>"
$env:DB_APPOINTMENTS_PASSWORD = "<password>"
$env:INTERNAL_KEY = "<clave compartida con el BFF>"

mvn spring-boot:run
```

Queda en `http://localhost:8081`.

> Usa el **Session pooler** de Supabase (puerto 5432). El Transaction pooler (6543) rompe
> los prepared statements de Hibernate salvo que agregues `?prepareThreshold=0`.

## Variables de entorno

| Variable | Descripción |
|---|---|
| `SPRING_PROFILES_ACTIVE` | `dev` o `supabase` |
| `DB_APPOINTMENTS_URL` · `_USER` · `_PASSWORD` | Conexión a PostgreSQL |
| `INTERNAL_KEY` | Clave compartida; sin ella toda llamada responde 401 |
| `INTERNAL_KEY_ENABLED` | `false` para desactivar la comprobación en desarrollo |

## Stack

Java 17 · Spring Boot 3.3.5 · Spring Data JPA · PostgreSQL / H2 · Maven · Docker
