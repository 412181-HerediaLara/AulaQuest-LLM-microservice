# Decisiones de la Fase 1 — consumo y costo de IA (etapa 0)

> **Estado: PROPUESTO. Ninguna decisión está firmada.** Este documento deja por escrito las
> decisiones A1, J1 y G4 del [plan de la Fase 1](../plan-fase-1-para-companero.md) para que
> producto y el responsable de datos las confirmen o corrijan. No cambia código, migraciones,
> OpenAPI ni AsyncAPI. Contrato de las pantallas:
> [`tema-12-consumo-ia-pantallas.md`](../contracts/equipos/tema-12-consumo-ia-pantallas.md).

## A1 — Qué se guarda por llamada, retención y dominios (HU ref 7813)

### Campos guardados por llamada

| Campo | Obligatorio | Nota |
|---|---|---|
| Fecha y hora (UTC) | Sí | Fin de la llamada |
| Función (`ModelFunction`) | Sí | TUTOR, EVALUATOR, MODERATOR, GENERATOR, EMBEDDING |
| Proveedor y modelo | Sí | Nunca credenciales |
| Tokens de entrada y de salida | Sí | Los del proveedor; si no informa, estimados |
| Costo USD | Sí | Decimal exacto, hasta 4 decimales |
| Latencia (ms), resultado, intentos | Sí | Resultado: OK, TIMEOUT, PROVIDER_ERROR, etc. |
| Dominio | No | Lista cerrada (abajo); ausente → `unattributed` |
| Curso/cohorte | No | Ausente → se muestra como `PLATFORM` |
| Usuario | No | UUID; es dato personal, el nombre lo resuelve el front con Tema 01 |
| El curso usa IA | No | Dato de Courses (ref 7692); mientras no exista, propiedad global |

**Nunca se guarda:** prompts, respuestas, soluciones esperadas, historial ni credenciales. Tampoco
aparecen en logs.

### Dominios (lista cerrada)

`tutor`, `agent`, `personalized_challenge`, `evaluator`, `rag`, `moderation`, `generator`,
`open_answer_grader`, `platform`. Etiqueta adicional `unattributed` para llamadas sin dominio
(anteriores al registro persistente o de funciones que aún no lo informan). Un dominio fuera de la
lista se rechaza.

### Retención y acceso

- **Retención propuesta:** 13 meses de detalle por llamada, para cubrir el rango máximo de 12 meses
  de la evolución más el mes en curso. Pasado ese plazo se borra el detalle; los agregados mensuales
  pueden conservarse. **Es una propuesta: el plazo lo fija el responsable de datos.**
- **Quién ve el dato por usuario:** solo ADMIN, con auditoría de cada consulta (quién, cuándo, con
  qué filtros). El profesor ve solo el reparto de sus cohortes.
- **Cursos sin IA:** fuera de toda consulta salvo `include_non_ai=true` (por defecto `false`). Si
  Courses no responde, el curso se trata como con IA para no ocultar consumo.

| Punto | Estado | Quién confirma |
|---|---|---|
| Campos guardados | Propuesto | Producto y responsable de datos |
| Retención (13 meses) | Propuesto | Responsable de datos |
| Lista de dominios y `unattributed` | Propuesto | Producto |

## J1 — Bolsa, mínimo y decimales (HU ref 7814)

| Punto | Propuesta | Estado |
|---|---|---|
| Quién fija el total del curso | ADMIN, por curso y cohorte, versionado y auditado | Propuesto |
| Quién reparte | Docente activo del curso, validado con `CourseMembershipPort` | Propuesto |
| Moneda y decimales | USD, hasta 4 decimales (`NUMERIC(12,4)`), cadena decimal en el cable; la pantalla usa paso 0,01 | Propuesto |
| Monto asignado | Valor absoluto total por alumno (idempotente), no incremento | Propuesto |
| Mínimo por alumno | No menor a lo ya consumido por ese alumno (422 con `minimum_usd`) | Propuesto |
| Tope | La suma asignada no supera el total del curso (409 con `available_usd`) | Propuesto |
| `PUT .../funds` de proveedores | `amount_usd` = **total aportado vigente**, no incremento; cada llamada agrega una fila append-only | Propuesto (punto 4 del contrato) |
| Fase 1 | Informativa: un alumno que gasta todo se muestra, no se corta el uso | Cerrado por el plan |
| Orígenes de crédito | `ADMIN_POOL` y `PROFESSOR_ASSIGNMENT`; `MARKET_PRIZE` y `MARKET_AUCTION` previstos, sin implementar | Propuesto |
| Qué función descuenta del alumno y cuál del curso (tabla K1) | Abierto: es decisión de la Fase 2 | Abierto |

Confirma: producto (bolsa, mínimo, decimales) y Tema 02 (membresía).

## G4 — Enrutamiento del Gateway y rol ADMIN (HU ref 7806)

**Estado: no verificado contra un Gateway real.** Lo que sí consta en el repo:

- [`reporte-integracion-gateway.md`](../07-planificacion-y-trabajo-equipo/09-epicas-historias-tareas-sprints/reporte-integracion-gateway.md)
  registra como acción requerida agregar `llm-service` a `GATEWAY_ALLOWLIST` y recrear el
  contenedor `api-gateway`.
- El contrato (punto 1 de la sección 8) lo marca 🔴 sin verificar.

**Lo que falta, y por qué no se pudo cerrar acá:** requiere un API Gateway levantado con
`llm-service` en su allowlist y una sesión real con rol ADMIN. Esta etapa no tuvo acceso a ese
entorno. Comprobación a realizar por quien administra el Gateway:

1. Con `llm-service` en `GATEWAY_ALLOWLIST`, una llamada a `/api/llm/**` llega al servicio y no
   devuelve 404 del Gateway.
2. Con sesión ADMIN, el servicio recibe `X-User-Roles` con `ADMIN`; con otro rol, el endpoint
   `/admin/**` responde 403.
3. `traceparent` y `X-Request-Id` llegan al servicio.

Hasta tener ese resultado, G4 queda **abierta** y no se declara cerrada.
