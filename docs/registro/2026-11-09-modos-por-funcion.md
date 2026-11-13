# Modos por función y caída a la organización (plan `plan-modos-funciones-ia`)

Fecha: 2026-11-09.
Rama de documentación: `feature/modos-por-funcion-adr-032` (tpi-llm, desde `develop`).

**Estado a esta fecha: solo documentación.** No hay código entregado. Lo que existe es el ADR-032, este registro, la adenda de contrato (borrador) y el texto v1 de los términos. Ninguna migración, endpoint ni pantalla está implementada.

## Qué pasaba

1. La función de IA no se podía apagar por organización: `function_model_config.enabled` existía sin API.
2. La key personal del docente era un override que siempre caía a la key de la organización.
3. ADR-029 S3 decía "sin interruptores por función".
4. En `ModelInvocationService.invokeInternal` la key personal se probaba antes que `enabled`, y en el tutor pasaba al revés.
5. Huecos: si el docente dejaba el curso su key seguía pagando; cualquier editor desactivaba la key de otro; las keys USER podían quedar sin organización; no había avisos.

## Qué se decidió

Las 16 decisiones del usuario (2026-11-09) están en el ADR-032, sección "Decisión". Resumen:

1. El ADMIN de cada organización configura las funciones.
2. Tres modos por función: ORGANIZATION, TEACHER_KEY_ONLY y OFF. SOCIAL_MODERATION queda fuera.
3. Fallback a la key de la organización por función, con tope opcional por curso y período.
4. Sin moderador disponible, tutor y agente quedan bloqueados (fail closed).
5. EMBEDDING con key docente: el índice queda atado al modelo; si la key se cae, RAG léxico.
6. Una key activa por (curso, función); solo el dueño, el GESTOR o el ADMIN la desactiva.
7. Cambios a TEACHER_KEY_ONLY u OFF con fecha efectiva (por defecto +7 días) y aviso.
8. Correcciones asíncronas sin key ni fallback quedan "pendiente de IA" hasta 72 h, luego pasan a manual.
9. Tope por alumno fijado por el docente al activar, por período.
10. Términos de uso de datos aceptados al activar, en versión registrada.
11. EVALUATOR en TEACHER_KEY_ONLY: la calibración la paga la key del docente.
12. Volver a ORGANIZATION: las keys de docente siguen con prioridad y se avisa a sus dueños.
13. Créditos comprados en Mercado: fuera de alcance.
14. Avisos solo in-app.
15. Aislamiento entre organizaciones obligatorio, también para keys USER.
16. Baja lógica siempre: ningún DELETE borra filas.

## Decisiones tomadas por delegación

- Default sin fila de política: ORGANIZATION con fallback activado, salvo GENERATOR.
- Key USER con activaciones en dos organizaciones: queda en la de la activación más reciente.
- Tope por alumno sin definir en la activación: sigue la regla actual.
- Destinatarios de los avisos: dueños de las activaciones y el ADMIN que pidió el cambio.

## Registro de correcciones bloqueantes

Correcciones que el plan introdujo al verificarlo contra `develop` (tpi-llm `fdb773ba2`). Cada una dice qué bloqueaba y dónde se comprobó.

| # | Corrección | Qué bloqueaba | Dónde se comprobó |
|---|---|---|---|
| C1 | Migraciones numeradas por orden de merge (M1 a M5) | La fase 1a entregaba V223 antes que V221 y V222; Flyway sin `out-of-order` no arranca | `application.yml` de tpi-llm, sin `out-of-order` |
| C2 | La versión de OpenAPI se fija al mergear cada PR | El plan decía 4.59 → 4.60; `develop` pasó por 4.60 y ya está en 4.64.0 | `llm-service.openapi.yaml` en `fdb773ba2` |
| C3 | Endpoint propio para que el ADMIN desactive | La decisión 6 pide que el ADMIN desactive, pero no tiene `llm.personal-key.write` ni escritura en el curso | Matriz v222 de tpi-users, `PersonalKeyController` |
| C4 | Tabla "Usos de key contra funciones" | La política es por función y la key por uso; sin la tabla, GENERATOR, AGENT, abiertas y EMBEDDING quedaban sin regla | `PersonalKeyUse`, `AgentModelResolution`, `GatewayOpenAnswerJudge` |
| C5 | `enabled` de curso y de la cadena del tutor se respetan | El backfill y la regla ArchUnit solo cubrían una de las 21 clases y el SQL que lo leen | `grep` de `enabled()` en tpi-llm |
| C6 | Regla de convivencia de los topes por alumno | Hoy el tope sale de `student_ai_allocation`; sin regla, las activaciones existentes quedaban sin tope o con dos | `PersonalKeyRouting.capReached` |
| C7 | El ledger de fallback libera y ajusta la reserva | Con solo reservar, cada llamada fallida consumía tope para siempre | Diseño original de V221 |
| C8 | EMBEDDING: `activate` admite el tipo, se resuelve por función y el índice mira la activación | `activate` rechaza embeddings y `PersonalKeyUse.of` exige un dominio | `PersonalKeyActivationService`, `PersonalKeyUse.of` |
| C9 | Regla de organización para keys USER y CHECK por estado | Una key activada en dos organizaciones hacía fallar el `NOT NULL` | V218, `personal_key_course_activation` |
| C10 | Baja lógica en todas las bajas (decisión 16) | El repositorio borra filas en cinco lugares y los índices únicos no admiten filas desactivadas | `PersonalKeyActivationRepository`, V175, V187 |
| C11 | `AcceptInference` acepta en WAITING | Hoy rechaza; no hay "pendiente de IA" para prácticos | `AcceptInference` |
| C12 | 4d obligatoria y antes que 4a, con la espera por política fuera de la ventana de 30 minutos | tpi-practical-challenge manda a revisión a los 30 minutos y reintenta los fallos | `GradingPlanExternalRecoveryWorker`, `GradingPlanExternalRecovery` |
| C13 | Calibración: la key se admite para la corrida y la activación nace al aprobar | Sin activación la key se rechaza, y la activación exige modelo calibrado: círculo | `GatewayTargetRevision`, `PersonalKeyActivationService` |
| C14 | Front: mapeo de errores desplegado antes que la fase 2 | El chat del agente reintenta cualquier 409 y lee cualquier 429 como cuota | `course-agent-chat.state.ts:18-26` |
| C15 | 1b después de 1a, y base mergeada antes de abrir cada fase | 1a y 1b tocan los mismos archivos; las tareas de una fase dependen de su migración | `PersonalKeyRouting`, `GatewayTargetRevision` |
| C16 | `OrganizationScopeContext` en lugar de `OrganizationJobContext` | La clase citada no existe | `configuration/OrganizationScopeContext.java` |
| C17 | Texto de los términos como recurso versionado | La decisión 10 pide una versión registrada y el plan no decía de dónde sale el texto | — |
| C18 | Destinatarios de los avisos: dueños de activaciones y el ADMIN que pidió el cambio; `course_name` opcional | tpi-llm no guarda la lista de docentes ni el nombre del curso, y tpi-notifications entrega un evento por destinatario | `RecipientPolicy`, `course_organizations` |

## Propuestas descartadas

Se habían aplicado en una versión anterior del plan y se revirtieron, porque no eran bloqueantes:

- Exigir a la key de embeddings el mismo modelo que la organización, para evitar el reindexado. Contradecía la decisión 5.
- Reemplazar el ledger de fallback por una suma sobre `ai_call_log`.
- Limitar la calibración del docente a modelos que la organización ya tenga como candidatos. Recortaba la decisión 11.
- Crear `TeacherNoticePort` en la fase 2 en vez de la fase 5.

## Entrega por fases

| Fase | Repo | Contenido |
|---|---|---|
| 1a | tpi-llm | Aislamiento entre organizaciones; keys USER con organización; M1 con backfill; tests de fuga entre organizaciones |
| 1b | tpi-llm | Resolver sin cambio funcional, regla ArchUnit y test de SQL que leen `enabled` |
| 2 | tpi-llm | M2, API admin, modos con vigencia, fallback con tope, dependencia del moderador, worker de activación, errores |
| 1c | tpi-llm | M3, después de la fase 2 y de verificar M1 en el entorno |
| 2-FE | front | Tarjeta admin y diálogo de impacto |
| 3 | tpi-llm | M4: baja lógica, términos, tope por alumno con período, reemplazo y desactivación por rol, endpoint de desactivación del ADMIN, `GET /ai-functions`, listener de membresía y reconciliador |
| 3-FE | front | Panel del curso y `personal-key-use` |
| 4d | tpi-practical-challenge | Espera por política sin la ventana de 30 minutos; `AI_UNAVAILABLE_MANUAL` a revisión sin reintento. Se despliega antes que 4a |
| 4a | tpi-llm | M5, `AcceptInference` acepta en WAITING, recibo con `waiting_reason` y `ai_hold_until`, despertador y vencimiento; `unavailable_reason` en abiertas |
| 4b | tpi-llm + front | Uso EMBEDDING, índice ligado al modelo, RAG léxico degradado, validación de 768 dimensiones |
| 4c | tpi-llm + front | Calibración pagada por el docente |
| 5 | tpi-notifications, luego tpi-llm + front | Plantillas y lista de tipos; adaptador y disparadores; informe de uso del fallback |

Orden de despliegue obligatorio:

1. Front con el mapeo de errores nuevos, antes que la fase 2 de tpi-llm.
2. M1 verificada en el entorno, antes que M3.
3. tpi-practical-challenge 4d, antes que tpi-llm 4a.
4. tpi-notifications V137, antes que el adaptador del outbox de la fase 5.

## Documentos de esta etapa

- `docs/00-gobierno-y-evolucion/adr/ADR-032-modo-por-funcion-y-caida-a-la-organizacion.md`: decisión, enmiendas a ADR-029.
- `docs/contracts/adendas/modos-por-funcion.md`: borrador de contrato (API, errores, recibo de inferencia, eventos).
- `app/src/main/resources/terms/personal-key/v1.md`: texto v1 de los términos de uso de datos.

## Entregado (2026-11-10)

El plan se ejecutó completo en PR abiertos (borrador, salvo #460, que ya está listo para revisión). Nada está mergeado ni desplegado: eso lo hace una persona.

### PR por fase y repo, en orden de merge recomendado

Los PR van apilados: cada uno parte del anterior de su cadena. Al mergear uno, el siguiente se rebasa (o cambia su base a `develop`) antes de mergearlo. Las ramas ya publicadas no se reescriben con `push --force`, por eso las que integraron `develop` lo hicieron con merge.

**tpi-llm**

| Orden | PR | Tarea | Qué hace |
|---|---|---|---|
| 1 | #460 | D1 | ADR-032, este registro, adenda de contrato y términos v1 (solo documentación). Va antes que #477 |
| 2 | #463 | L1 | Aislamiento entre organizaciones, keys USER con organización y M1 con backfill |
| 3 | #464 | L2 | Resolver único de disponibilidad sin cambio funcional, regla ArchUnit y test de SQL sobre `enabled` |
| 4 | #465 | L3 | M2: política por función con vigencia, historial append-only, ledger de fallback y los 11 códigos de error |
| 5 | #466 | L5 | Worker de activación de políticas pendientes, atómico y con versión |
| 6 | #467 | L4 | API admin de políticas: impacto, historial, cancelación y `Retry-After` |
| 7 | #468 | L6 | Modos (OFF, AGENT, MODERATOR…), fallback a la organización con tope y dependencia del moderador |
| 8 | #469 | L17 | `GET` de uso del fallback, solo lectura, ADMIN, aislado por organización |
| 9 | #470 | L7 | M3: `RAISE` y CHECK de organización para keys USER activas. Solo desplegar con M1 verificada |
| 10 | #471 | L8 | M4: baja lógica de activaciones, términos, tope por alumno y eventos append-only |
| 11 | #472 | L10 | `GET /courses/{id}/ai-functions`, solo lectura |
| 12 | #473 | L11 | Listener de membresía docente y reconciliador nocturno |
| 13 | #477 | L9 | Términos fail closed, tope por período, reemplazo con confirmación y desactivación por rol y por ADMIN. Después de #460 |
| 14 | #479 | L12 | M5 (V240): prácticos retenidos (`AcceptInference` en WAITING, recibo, vencimiento). Después de #579 |
| 15 | #482 | L13 | M5 (V243): evaluador retenido, despertador, vencimiento y `unavailable_reason`. Después de #579 |
| 16 | #480 | L15 | Calibración pagada por el docente (V241) |
| 17 | #481 | L14 | Embedding por función y curso, índice ligado al modelo, RAG léxico degradado, validación de 768 dimensiones |
| 18 | #484 | L16 | Adaptador y disparadores de los 10 avisos. Después de tpi-notifications #427 |

**tpi-notifications y tpi-practical-challenge**

| PR | Tarea | Qué hace |
|---|---|---|
| tpi-notifications #427 | N1 | V137: diez tipos de aviso con plantilla, catálogo y destinatario. Antes que tpi-llm #484 |
| tpi-practical-challenge #579 | P1 | V183: espera por política sin la ventana de 30 minutos; `AI_UNAVAILABLE_MANUAL` a revisión sin reintento. Antes que #479 y #482 |

**Front (2026-PIV-TPI-FE)**

| Orden | PR | Tarea | Qué hace |
|---|---|---|---|
| 1 | #2549 | F1 | Modelos, servicio de políticas y todas las claves i18n |
| 2 | #2551 | F2 | Mapeo de errores nuevos. Se despliega antes que la fase 2 de tpi-llm |
| 3 | #2573 | F4 | Diálogo de impacto y dependencias |
| 4 | #2574 | F3 | Sección de política en la tarjeta admin |
| 5 | #2576 | L17 (front) | Pantalla de uso del fallback |
| 6 | #2577 | F5 | Panel del curso: estado por función, cambio programado, saldo del fallback |
| 7 | #2579 | F6 | Términos, tope, reemplazo y desactivación de la key docente |
| 8 | #2592 | F7 | Uso embedding con estimación de reindexado y "Calibrar con mi key" |

### Migraciones finales

- tpi-llm (inventario vigente): M1 = V245, M2 = V246, M3 = migración posterior (diferida a follow-up), M4 = V247, M5 = V248 (prácticos) + V250 (evaluador); calibración = V249.
- tpi-notifications: V137.
- tpi-practical-challenge: V183.

### Orden de despliegue obligatorio

1. Front con el mapeo de errores (#2551) antes de la fase 2 de tpi-llm.
2. M1 (V236) verificada en el entorno antes de M3 (#470).
3. tpi-practical-challenge #579 antes de tpi-llm #479 y #482.
4. tpi-notifications #427 antes de tpi-llm #484.
5. tpi-llm #460 antes de #477 (términos v1).

### Correcciones bloqueantes agregadas durante la ejecución

- **C20:** P1 guarda `waiting_reason` y `ai_hold_until` en el ledger (V183), porque la recuperación solo ve esa fila.
- **C21:** M1 pasa de V221 a V236 y L1 integra `develop` con merge, porque #454 y los PR #455 y #457 ocupaban esos números.
- **C22:** con M3, el alta de una key USER exige la organización del pedido, para no devolver un 500 por el CHECK nuevo.
- **C23:** la calibración con `TEACHER_KEY` exige `accept_terms_version`, y la promoción asigna el evaluador del curso antes de crear la activación.
- **C24:** las 5 claves i18n del reindexado y de la dimensión de embeddings entran en el PR de F7 y no en F1, para no reescribir ramas publicadas.

### Pendientes del usuario

- Mergear los PR en el orden indicado, rebasando cada uno al anterior.
- Desplegar respetando el orden obligatorio.
- Verificar M1 en el entorno antes de desplegar M3.
- Correr los E2E 1 a 7 del plan y el E2E completo con dos organizaciones.
