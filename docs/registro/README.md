# Registro de cambios V2

Cada cambio aprobado debe registrar: fecha, decisión anterior, motivo, regla vigente, fuentes,
documentos V2 corregidos, documentos históricos relacionados, responsable y evidencia de prueba.

El primer registro a migrar será la decisión de rúbricas editables y versionadas aprobada por el
Product Owner.

## Registros

| Fecha | Registro | Qué decidió |
|---|---|---|
| 2026-10-15 | [contrato-ingesta-material-multiformato](2026-10-15-contrato-ingesta-material-multiformato.md) | Contrato de material v1.3.0: Cursos puede publicar 12 tipos (PDF, Office, CSV, TXT e imágenes con OCR); `media_type` pasa a `VARCHAR(255)` (V141), descarga al recibir y ONNX limitado a 2 hilos en el server |
| 2026-10-15 | [contrato-backoffice-92](2026-10-15-contrato-backoffice-92.md) | Issue #92: corrida institucional inexistente → `404 not_found`; `Idempotency-Key`+`400`/`409` en el POST institucional; `CalibrationRun.state` documentado; AsyncAPI v9.6.0 con `CALIBRATION_RUN_FAILED`/`LLM_BUDGET_ALERT`/`MODEL_CHANGED` propuestos; `needs`/`offers` y SkillHub alineados |
| 2026-10-15 | [evento-resultado-calibracion-par14](2026-10-15-evento-resultado-calibracion-par14.md) | `llm-service` publica el resultado PAR-14 de cada corrida (`CALIBRATION_APPROVED`/`CALIBRATION_OUT_OF_TOLERANCE`) por el outbox, con `deviation_metric` y `dimension_deviations` absolutos; AsyncAPI v9.6.0, sin migración |
| 2026-10-14 | [api-keys-vault-y-modelos-por-curso](2026-10-14-api-keys-vault-y-modelos-por-curso.md) | ADR-027: todas las API keys de proveedores van al Vault de la plataforma; keys y modelos por función también por curso (docente o ADMIN); el front llama por el Gateway; OpenAPI aditivo y migraciones V138/V139 |
| 2026-10-13 | [token-courses-workbench](2026-10-13-token-courses-workbench.md) | Workbench deja vacío el token estático de Courses para activar `client_credentials`; ADR-003 deja de afirmar que existe un token de fallback fijo |
| 2026-10-13 | [onnx-default-embeddings](2026-10-13-onnx-default-embeddings.md) | El equipo adopta ONNX local como proveedor de embeddings por defecto (Opción A de ADR-023): ADR-006 recobra vigencia y ADR-026 pasa a revertir; la prueba de recursos en el pod (F. Soria) queda pendiente de formalizar |
| 2026-10-13 | [adr-025-revision-rag](2026-10-13-adr-025-revision-rag.md) | El `ADR-025` (carpeta `adr/`, doble RAG) se sincroniza con la medición de embeddings, ADR-026 y 3 de los 4 puntos del contrato con Tema 02; **no** cierra el modo SIN IA ni la decisión estructural |
| 2026-10-13 | [numeracion-adr-colision](2026-10-13-numeracion-adr-colision.md) | Hallazgo: los `ADR-024`/`ADR-025` del registro narrado y de la carpeta `adr/` colisionan; se adopta la regla "serie + número" y se difiere la renumeración |
| 2026-10-12 | [tutor-privacidad-de-la-solucion-de-referencia](2026-10-12-tutor-privacidad-de-la-solucion-de-referencia.md) | Pruebas P01 a P08 pedidas por Tema 05: la solución de referencia no llega al modelo ni queda en historial, auditoría, idempotencia ni logs; el log de fallas del modelo deja de incluir el mensaje del proveedor |
| 2026-10-12 | [generador-productor-demo](2026-10-12-generador-productor-demo.md) | Tercer productor `demo` del generador: material de prueba y modelo fake para que Tema 04 pruebe la conexión; sin migraciones ni contratos |
| 2026-10-12 | [tutor-smoke-desplegado](2026-10-12-tutor-smoke-desplegado.md) | Script para comprobar el tutor ya desplegado, con el modelo real, por el servicio o por el API Gateway; no es de solo lectura; ejecutado en local con el bot y con el modelo real, todavía no en el servidor |
| 2026-10-15 | [g03-evaluador-rubrica-desde-calibracion](2026-10-15-g03-evaluador-rubrica-desde-calibracion.md) | La rúbrica del evaluador sale de la calibración vigente (desafío, luego curso) detrás de un interruptor apagado; sin calibración se difiere con RUBRIC_UNAVAILABLE |
| 2026-10-12 | [tutor-acuerdos-con-tema-05](2026-10-12-tutor-acuerdos-con-tema-05.md) | Qué se le respondió a Tema 05 sobre el tutor (idempotencia, cuotas, privacidad, contexto, riesgo), qué quedó comprometido y qué no se hace en este sprint |
| 2026-10-12 | [compatibilidad-con-tema-05](2026-10-12-compatibilidad-con-tema-05.md) | Revisión por lectura de código de tutor y evaluador contra Tema 05: formato compatible, tres riesgos a acordar y la configuración que falta para probar en el servidor |
| 2026-10-12 | [tutor-origen-y-motivo-en-la-respuesta](2026-10-12-tutor-origen-y-motivo-en-la-respuesta.md) | La respuesta del tutor suma `origin` e `incident_reason` (OpenAPI 3.9.0, aditivo) y el motivo `codigo_reemplazado`; acordado con Tema 05 para su US #6405; sin migración |
| 2026-10-11 | [tutor-aviso-material-fuera-de-plazo](2026-10-11-tutor-aviso-material-fuera-de-plazo.md) | Capa 3 del tutor: aviso en el log cuando la búsqueda de material vence su plazo; se registra la medición con embeddings reales y no se cambia el plazo por defecto |
| 2026-10-11 | [evaluador-conteo-calibracion](2026-10-11-evaluador-conteo-calibracion.md) | Preparar #7804: sumar QUEUED/RUNNING, deduplicar intentos y mantener la compuerta apagada; tarea pendiente del worker completo |
| 2026-09-14 | [inicio-docsv2](2026-09-14-inicio-docsv2.md) | Arranque de la documentación V2 |
| 2026-09-15 | [consolidacion-repeticiones](2026-09-15-consolidacion-repeticiones.md) | Consolidación de documentos repetidos |
| 2026-09-20 | [estandar-kafka-del-pdf](2026-09-20-estandar-kafka-del-pdf.md) | Se adopta el envelope Kafka de la cátedra |
| 2026-09-21 | [integracion-main-a-dev](2026-09-21-integracion-main-a-dev.md) | Una sola rama: arquitectura de `main`, funcionalidades de `dev` |
| 2026-09-21 | [revision-ep01-h01](2026-09-21-revision-ep01-h01.md) | ADR-003 supersede a ADR-001; variables de entorno y `ArchitectureTest` al día |
| 2026-09-21 | [revision-ep01-h02](2026-09-21-revision-ep01-h02.md) | `up` real: precondiciones del entorno, smoke autocontenido, 204 s en frío |
| 2026-09-21 | [revision-ep01-h03](2026-09-21-revision-ep01-h03.md) | `404` real para «no existe» (T9) y gate de cobertura recuperado |
| 2026-09-21 | [revision-ep01-h04](2026-09-21-revision-ep01-h04.md) | Esquema: `FlywaySchemaTest` roto y reproducibilidad desde cero probada de verdad |
| 2026-09-21 | [revision-ep01-h05](2026-09-21-revision-ep01-h05.md) | Contrato OpenAPI inválido (3.0 en 3.1) corregido, URL del mock y contrato-vs-código automatizado |
| 2026-09-21 | [revision-ep01-h06](2026-09-21-revision-ep01-h06.md) | Script de reinicio y guía de demo rotos por la integración: corregidos y ejecutados |
| 2026-09-21 | [revision-ep01-h07](2026-09-21-revision-ep01-h07.md) | Kafka: 5 CA verificados; comportamientos de `main` sin disparador y AsyncAPI que declara de más |
| 2026-09-22 | [integracion-material-investigacion](2026-09-22-integracion-material-investigacion.md) | Se disuelve `importado/`: las seis carpetas pasan a ser contenido propio de `04-investigacion-y-material/` |
| 2026-09-22 | [importacion-gestion-y-rubricas-borrador](2026-09-22-importacion-gestion-y-rubricas-borrador.md) | Se importan los documentos de gestión/roadmap y rúbricas-prompts borrador faltantes en `04-investigacion-y-material/` |
| 2026-09-22 | [skills-y-calibracion-jerarquica](2026-09-22-skills-y-calibracion-jerarquica.md) | Se adopta rúbrica jerárquica con subcriterios ponderables y skills adjuntables (166 directivas D-01–D-166), evoluciona el modelo de cinco dimensiones fijas |
| 2026-09-22 | [coverage-matrix-agente-A-skills-calibracion](coverage-matrix-agente-A-skills-calibracion.md) | Trazabilidad de cobertura D-01–D-20, D-39–D-77, D-120–D-161 (skills y calibración jerárquica) |
| 2026-09-22 | [coverage-matrix-agente-B-cuotas-contratos](coverage-matrix-agente-B-cuotas-contratos.md) | Trazabilidad de cobertura D-21–D-38, D-78–D-119, D-162–D-166 (cuotas, contratos y notificaciones) |
| 2026-09-22 | [actualizacion-contratos-equipos-02-y-12](2026-09-22-actualizacion-contratos-equipos-02-y-12.md) | Se corrigen rutas y envelope Kafka retirados en `tema-02` y `tema-12`; se agrega RQ-CS-03 (catálogo de Courses) y los contratos "sin contrato directo" de Temas 06, 08, 09 y 10 |
| 2026-09-22 | [unificacion-demo-en-laboratorio](2026-09-22-unificacion-demo-en-laboratorio.md) | `demo/` se unifica en `lab/`; se corrige el bug de puerto del gateway-mock (502) y se agrega `scripts/up.sh`/`down.sh` |
| 2026-09-22 | [limpieza-historicos-contracts](2026-09-22-limpieza-historicos-contracts.md) | Se retiran `90-*`, `91-*` y `historicos-y-contratos-v1/` de `docs/contracts/`; se rescata la propuesta de streaming SSE del tutor (no era histórica) y se corrigen ~55 citas |
| 2026-09-22 | [reubicacion-plan-skills-calibracion](2026-09-22-reubicacion-plan-skills-calibracion.md) | `Plan_skills_calibracion.md` y su prompt de implementación se mueven de la raíz de `llm-service/` a `golden-set-y-calibracion/` |
| 2026-09-22 | [auditoria-4-agentes-remanentes-docsv2-v3](2026-09-22-auditoria-4-agentes-remanentes-docsv2-v3.md) | 4 agentes en paralelo auditan todo `llm-service/` por remanentes de `docsV2`/`docsV3`/`demo`/históricos; 19 hallazgos corregidos (código Java, scripts, `compose.yaml`, `AGENTS.md`, HTML histórico) |
| 2026-09-24 | [fallos-preexistentes-suite-workbench](2026-09-24-fallos-preexistentes-suite-workbench.md) | 3 tests pre-existentes de `llm-workbench` que fallan (summary-page ×2, evaluator-shell ×1), ajenos a la US #174: reportados y pendientes del equipo dueño |
| 2026-09-26 | [gate-local-antes-del-push](2026-09-26-gate-local-antes-del-push.md) | Se formaliza el gate local previo al push y la evidencia obligatoria de los agentes |
| 2026-09-28 | [demo-tutor](2026-09-28-demo-tutor.md) | Perfil `tutor-demo`: página local que explica el tutor, ejecuta en vivo sus escenarios de seguridad y lista lo que falta |
| 2026-09-30 | [demo-evaluador](2026-09-30-demo-evaluador.md) | Demo local del evaluador (`scripts/up.sh local evaluador-demo`): dispara `ATTEMPT_CLOSED` por un puente HTTP → Kafka y muestra el puntaje, el diferido y lo que falta |
| 2026-10-01 | [epica-11-generador-evaluaciones](2026-10-01-epica-11-generador-evaluaciones.md) | Nueva épica EP-11 del generador de evaluaciones del docente (teórico y práctico, con revisión humana): 8 historias y 47 tareas cargadas en Taiga; la verificación con sandbox queda como spike con Tema 06 |
| 2026-10-01 | [generador-teorico-demo-local](2026-10-01-generador-teorico-demo-local.md) | Primera entrega del generador teórico como demo local: material por PDF y páginas, cuatro tipos de pregunta, indicaciones libres, tope de 3 regeneraciones por pregunta y RAG y gateway consumidos sin modificar |
| 2026-10-03 | [generador-revision-y-aprobacion](2026-10-03-generador-revision-y-aprobacion.md) | H03: el docente edita, descarta, regenera (tope 3) y aprueba el conjunto; versión aprobada inmutable, registro de auditoría, `fake-generator` en la demo y productor real seleccionable |
| 2026-10-04 | [moderacion-decision-1-2-0](2026-10-04-moderacion-decision-1-2-0.md) | PR #53: orden de merge y numeración Flyway (V60/V61), `DROP` de la unique de `message_id`, sin `@Deprecated` sobre código ajeno y deuda declarada |
| 2026-10-04 | [generador-proteccion-inyeccion](2026-10-04-generador-proteccion-inyeccion.md) | H09: se documentan las reglas del texto del docente y del material no confiable en el generador |
| 2026-10-04 | [snake-case-wire-http](2026-10-04-snake-case-wire-http.md) | Todo el cable HTTP de `llm-service` pasa a `snake_case` con `@JsonProperty` explícito; eventos Kafka quedan pendientes |
| 2026-10-04 | [g03-evaluador-us-368-369-4423](2026-10-04-g03-evaluador-us-368-369-4423.md) | G03 Evaluador: cierre de US #368, #369 y #4423; estado de la épica #345, errores de diseño detectados y retención de transcripción como decisión abierta |
| 2026-10-07 | [g03-evaluador-us-367-ca3](2026-10-07-g03-evaluador-us-367-ca3.md) | US #367 CA3: purga del outbox, aviso de filas fuera del poll, compuerta de calibración apagada por defecto y `challengeId` fuera del contrato hasta la conformidad de Tema 05 |
| 2026-10-08 | [g03-evaluador-us-4998](2026-10-08-g03-evaluador-us-4998.md) | US #4998: lectura docente de evaluaciones (listado y detalle), OpenAPI 3.1.0 y un índice como `V78`; el endpoint del alumno no cambia |
| 2026-10-09 | [g03-evaluador-us-4424](2026-10-09-g03-evaluador-us-4424.md) | US #4424: apelación del alumno y corrección docente append-only, `V79`/`V80`, OpenAPI 3.2.0, AsyncAPI 8.1.0 con `SCORE_CORRECTED` propuesto y apagado, y 11 contradicciones de documentación |
| 2026-10-09 | [g03-evaluador-us-4463](2026-10-09-g03-evaluador-us-4463.md) | US #4463: acuerdo escrito con Tema 05 sobre `ATTEMPT_CLOSED` y los `SCORE_*` (qué está acordado, propuesto, implementado y retirado), Tema 11 sin respuesta y la especificación del cambio sin tocar el AsyncAPI |
| 2026-10-10 | [recorrido-demo-consumo-ia](2026-10-10-recorrido-demo-consumo-ia.md) | Recorrido de la demo de consumo de IA contra el servicio real: éxito, 403 y 5xx, con evidencia |
| 2026-10-11 | [g03-evaluador-us-5037](2026-10-11-g03-evaluador-us-5037.md) | Tarea #5037: cambiar las skills activas de un curso expira su calibración vigente (`SKILLS_CHANGED`), sin migración ni cambio de contrato; el catálogo y el prompt de producción quedan fuera |
| 2026-10-11 | [pr-131-correlacion](2026-10-11-pr-131-correlacion.md) | Se retira el alfabeto global, se preserva la correlación imprimible y se rechazan controles; AsyncAPI 8.2.0 conserva la longitud acordada |
| 2026-10-11 | [g03-evaluador-us-7638](2026-10-11-g03-evaluador-us-7638.md) | Las skills activas del curso entran en el prompt del evaluador de intentos, detrás de un interruptor apagado |
| 2026-10-11 | [g03-evaluador-us-7084](2026-10-11-g03-evaluador-us-7084.md) | La demo del evaluador pasa a Angular con componentes reutilizables en `labs/evaluador-interfaz`; la página anterior se mantiene durante la revisión |
