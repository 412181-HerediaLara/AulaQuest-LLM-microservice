# Contrato: generador de evaluaciones teóricas de `llm-service` para Tema 04 (desafíos teóricos)

> **Estado:** vigente para el **modo de prueba (sin IA real)**. La entrega servicio→servicio del conjunto
> aprobado **no existe todavía** (ver §7). No inventar rutas: todo lo de §3 está en `develop` (90b8f66d).
> **Propietario:** Tema 07 · llm-service. **Consumidor:** Tema 04 y el frontend compartido Angular.
> **Fuente de verdad técnica:** [`llm-service.openapi.yaml`](../llm-service.openapi.yaml) (tag `Generation`)
> y [`04-esquema-preguntas-teoricas.md`](../../03-capacidades-de-ia/04-esquema-preguntas-teoricas.md).

## 1. Qué es y qué NO es

El docente pide una evaluación teórica sobre el material ya indexado del curso, revisa el borrador
(edita, descarta, regenera, aprueba) y obtiene un **conjunto aprobado** de preguntas con su fragmento fuente.
Tema 04 usa ese conjunto para armar sus desafíos teóricos y corrige con su propio código (opción múltiple,
V/F, palabra única). El desarrollo (`ESSAY`) lo corrige el docente (P-01).

No es un corrector de respuestas del alumno, y **no** entrega nada al alumno: la respuesta correcta
(`correct_option_index`, `correct_answer`, `expected_answer`) y el `source` son solo para el docente.

## 2. Modos

| Modo | Configuración de llm-service | Qué produce |
|---|---|---|
| Simulado (defecto) | `LLM_GENERATOR_JOBS_PRODUCER=simulated` | El pedido pasa a `READY` **sin preguntas**. Sirve solo para probar el ciclo de estados. |
| **Prueba (el que usamos)** | `LLM_GENERATOR_JOBS_ENABLED=true`, `LLM_GENERATOR_JOBS_PRODUCER=real`, proveedor fake, modelo `fake-generator` asignado a la función `generator`, material demo | Preguntas determinísticas, sin gastar tokens, con el flujo completo. Ver `compose.generador-demo.yaml` (`scripts/up.sh local generador-demo`). |
| Con IA real | Mismo `producer=real` con un despliegue de modelo real asignado | **Fuera de este contrato por ahora.** El contrato HTTP no cambia; cambia el contenido. |

Sin modelo asignado a `generator`, todo pedido termina `FAILED` ("la función generator no tiene modelo asignado").

## 3. Endpoints (todos por el API Gateway, snake_case, `application/problem+json` en errores)

Base: `/api/llm/v1/courses/{course_cohort_id}/generation-requests`. Identidad: la pone el Gateway
(servicio confiable + scope `llm.generator.manage` + docente delegado). El cliente **nunca** envía `X-*` de identidad.
Headers de cliente: `X-Request-Id`, `traceparent`; `Idempotency-Key` (UUID) en el POST.

| Paso | Método y ruta | Resultado |
|---|---|---|
| 1. Pedir | `POST …/generation-requests` | `202` + `Location` (o `200` si es repetido). Cuerpo: `kind=THEORY`, `total_questions`, `type_percent`, `difficulty_percent` (cada mapa suma 100), `documents[{document_id,page_from,page_to}]`, `focus_topic?`, `instructions?` |
| 2. Seguir | `GET …/generation-requests/{id}` | `status`: `PENDING → GENERATING → READY \| FAILED`; `attempts`, `failure_code`, `failure_detail` |
| 2b. Historial | `GET …/generation-requests` | `{items:[…]}` del docente, más nuevo primero |
| 3. Leer borrador | `GET …/{id}/draft[?version=n]` | `version`, `status` (`IN_REVIEW`\|`APPROVED`), `questions[]`, `counts{pending,approved,discarded}`, `approved_by`, `approved_at` |
| 4. Editar | `PATCH …/{id}/draft/questions/{questionId}` | `statement`, `options`, `correct_option_index`, `correct_answer`, `expected_answer` |
| 5. Revisar | `PUT …/{id}/draft/questions/{questionId}/review` | `{review_status: PENDING\|APPROVED\|DISCARDED}` |
| 6. Regenerar | `POST …/{id}/draft/questions/{questionId}/regeneration` | pregunta nueva; tope **3** por pregunta (`regenerations_left`) |
| 7. Aprobar | `POST …/{id}/draft/approval` | cuerpo opcional `{acknowledge_retired_sources}`; borrador `APPROVED` (inmutable) |
| 8. Versión nueva | `POST …/{id}/draft/versions` | `201` + `Location` a `?version=n+1` |

Un docente ajeno, un curso inexistente o un borrador ajeno responden `404`/`403` sin filtrar datos.

### Forma de cada pregunta del borrador

Comunes: `id`, `position`, `type` (`MULTIPLE_CHOICE`\|`TRUE_FALSE`\|`SINGLE_WORD`\|`ESSAY`), `difficulty`
(`EASY`\|`MEDIUM`\|`HARD`), `statement` (10–500), `review_status`, `edited`, `regenerations_used`,
`regenerations_left`, `generation_failed`, `failure_reasons[]`, `source{document_id,document_name,page_number,text,instruction_suspect}`.

| `type` | Campos propios |
|---|---|
| `MULTIPLE_CHOICE` | `options` (4 distintas, ≤200), `correct_option_index` (desde 0) |
| `TRUE_FALSE` | `correct_answer` (boolean) |
| `SINGLE_WORD` | `expected_answer` (una palabra, ≤40, aparece en `source.text`) |
| `ESSAY` | `expected_answer` (guía 20–1000; la corrige el docente) |

### Errores

`400 validation_error` (con `violations[]`; nada se crea), `403` (no es docente del curso-cohorte),
`404`, `409` (`draft_not_editable`, `pending_questions` al aprobar con preguntas sin revisar, `retired_sources`, `regeneration_limit_reached`, borrador no listo), `422 idempotency_key_reused`, `429 quota_exceeded`
(`Retry-After`, `retry_after`; cupo estándar 3 pedidos/día UTC por docente y curso-cohorte),
`503` (courses-service no respondió; reintentar). Decidir por status y `error`, nunca por `detail`.

## 4. Reglas que Tema 04 debe respetar

1. **Solo `APPROVED`.** Una pregunta `PENDING` o `DISCARDED` o un borrador `IN_REVIEW` no se usa en un desafío.
2. **La solución no llega al alumno.** Ni en logs, ni en respuestas, ni en el frontend del alumno.
3. **`instruction_suspect=true`**: el fragmento parece traer instrucciones embebidas; mostrarlo al docente como alerta, no usarlo como texto de contexto para un modelo.
4. **Tolerar lo desconocido:** ignorar campos nuevos y tratar un `type` no soportado como "no soportado" sin fallar toda la evaluación. Agregar tipos o campos es cambio menor.
5. **Fuentes retiradas:** al aprobar con fuentes retiradas el servicio responde `409 retired_sources` salvo `acknowledge_retired_sources=true`. Aprobar exige que no queden preguntas `PENDING` y al menos una `APPROVED`.
6. Los límites son configurables (`llm.generator.*`); no hardcodear los valores de este documento; ante un `400` leer `violations[]`.

## 5. Qué se reutiliza (no reimplementar)

**Frontend** — `labs/generador-interfaz/src/app/` (Angular, standalone, OnPush, signals, `@2026-p4-fe/ui`).
Ficha de uso: [`ficha-de-uso-componentes-generador.md`](../../07-planificacion-y-trabajo-equipo/09-epicas-historias-tareas-sprints/tareas/ep-11/ficha-de-uso-componentes-generador.md).

| Necesidad de Tema 04 | Componente / servicio |
|---|---|
| Formulario del pedido | `GenerationRequestFormComponent` (`app-generation-request-form`) |
| Estado del pedido y sondeo | `GenerationStatusCardComponent`, `GenerationRequestHistoryListComponent` |
| Revisar borrador | `DraftQuestionListComponent` → `DraftQuestionCardComponent`, `DraftVersionBarComponent` |
| Errores RFC 7807 | `ProblemDetailCalloutComponent` |
| Pantalla completa lista | `GeneratorDashboardComponent` |
| Llamadas HTTP, idempotencia, trazabilidad | `GeneratorService`, `tracingInterceptor` |

Los componentes son de presentación pura (`input()`/`output()`): Tema 04 los envuelve en su propia página y
aplica sus skills/UI. Quedan fuera de reutilización `GeneratorSetupCardComponent` y `GeneratorHealthBarComponent`
(son de la demo: aprovisionan el modelo fake).

**Backend** — nada que copiar: Tema 04 no reimplementa generación. Consume §3 vía Gateway.
Solo el código de pregunta (§3) es el modelo de datos a mapear en su dominio.

## 6. Cómo probarlo localmente

```bash
scripts/up.sh local generador-demo      # http://localhost:8092 (Gateway simulado + courses-mock + proveedor fake)
```

Recorrido mínimo: pedir (202) → sondear hasta `READY` → leer borrador → aprobar → verificar `status=APPROVED`.
Probar también el 400 (porcentajes que no suman 100) y el 429 (cupo).

## 7. Lo que NO existe todavía (puntos abiertos, decisión de Tema 07 + Tema 04 + PO)

1. **Entrega servicio→servicio del conjunto aprobado** (historia ref 4620). Hoy `GET …/draft` exige
   identidad de docente delegado detrás del Gateway con scope `llm.generator.manage` del servicio confiable
   configurado (`admin-service`). Un backend de Tema 04 **no** puede llamarlo como servicio propio. Opciones a
   decidir: (a) el frontend de Tema 04 lee el borrador aprobado como docente y lo persiste en Tema 04;
   (b) un endpoint/evento de entrega nuevo con scope propio. Cualquiera cambia contratos OpenAPI/AsyncAPI:
   requiere aprobación antes de implementar.
2. **Confirmación formal de Tema 04** del esquema de los cuatro tipos (`contract_version` del ejemplo es `1.0-EJEMPLO`).
3. **Modo con IA real**: no se garantiza calidad del contenido; solo el modo de prueba está verificado.
4. **Unidad/tema por pregunta**: no existe (`rag_chunks` no los guarda). Se elige por documento y páginas.
