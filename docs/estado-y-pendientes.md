# Estado y pendientes: generador de preguntas teóricas (LLM)

> **Fecha de corte:** 2026-10-20.
> **Propósito:** que cualquier persona o agente que retome el trabajo sepa qué está hecho, qué
> está verificado, qué no, y qué comandos faltan correr. Si este documento contradice el código,
> manda el código; corregí este documento al mismo tiempo.

## 1. Qué está hecho

### 1.1 Unificación de tipos del generador (EP-11 / G04-HU92)

- **Rama:** `feature/unificar-tipos-generador` (ver el historial de git para los commits).
- **Cambio:** el generador usa `SHORT_ANSWER` y `OPEN_ANSWER` (los nombres del banco de teóricos)
  en lugar de `SINGLE_WORD` y `ESSAY`. Breaking en el wire: `type_percent` con los nombres viejos
  responde 400. Contrato OpenAPI en **4.0.0**.
- **Datos viejos (borradores y pedidos):** se leen igual. `QuestionType.fromStored` traduce
  `SINGLE_WORD` y `ESSAY` al leer, tanto en `JdbcGenerationDraftStore` como en
  `JdbcGenerationRequestStore`. La huella de un pedido viejo se calcula también con los nombres
  anteriores (`GenerationSpec.legacyFingerprint`), así que repetir la misma `Idempotency-Key`
  sigue funcionando. No hay migración ni borrado. Este mapeo se retira cuando no queden filas
  con los valores viejos.
- **Alias para `single_word` y `essay` en el wire:** no hay. Un pedido con esos nombres responde
  400. Es el corte directo que se decidió; el front se despliega en la misma ventana.
- **Alcance de tipos (decisión del 2026-10-20):** el generador produce **4 de los 15 tipos** del
  banco (`MULTIPLE_CHOICE`, `TRUE_FALSE`, `SHORT_ANSWER`, `OPEN_ANSWER`). La unificación no agregó
  tipos: solo alineó nombres. Los demás tipos del banco quedan fuera del generador por ahora.
- **Plan y decisiones:** `docs/contracts/adendas/unificacion-tipos-generador.md`.
- **Registro del cambio:** `docs/registro/2026-10-19-unificacion-tipos-generador.md`.

### 1.2 Generador de desafíos teóricos (EP-11, teórico)

Verificado por lectura de código. Los endpoints están en `GenerationRequestController`,
`GenerationDraftController` y `GenerationMaterialController`.

| Historia (ref Taiga) | Qué es | Estado en el código |
|---|---|---|
| H01 (#4607) | Pedir la generación y seguir su estado | Existe: POST, GET por id y listado, worker, store |
| H02 (#4615) | Preguntas con fragmento fuente | Existe: `SourceFragment`, `CoverageFragmentSelector`, `QuestionDraftProducer` |
| H03 (#4616) | Revisar y aprobar el conjunto | Existe: PATCH, review, regeneration, approval, versions. Lógica en `DraftReviewService` |
| H09 (#5354) | Protección contra inyección | Existe: `InjectionResistanceFlowTest` |
| H10 (#7085) | Demo en Angular | Existe como lab (`labs/angular/generador-interfaz`) |
| #8084 | Membresía del docente | Existe: `GatewayCoursesMembershipClient` |
| #10920 | Probar desde Tema 04 con productor demo | Existe: `GeneratorDemoProducerConfiguration`, `FakeGeneratorDemoSeed`. Estado en Taiga: sin confirmar |
| #5362 | Material real del curso (RAG) | Existe como flag: `llm.generator.material.source=rag`. Idioma: no hay manejo |

Parcial: #8078 (docente sin intermediario: la autorización usa la identidad del docente, sin
verificar front ni gateway), #8091 (existe `ClientCredentialsCourseServiceTokenProvider`; el
cliente de cursos sigue con token fijo de `LLM_COURSES_SERVICE_TOKEN`), #4621 (costo: hay tokens
y métricas Prometheus, no costo en dinero), #7902 (la bolsa `CourseBudgetService` no está
conectada al generador).

**Falta:**
- **#4620 H07, entrega al servicio dueño:** no hay evento ni outbox que publique el conjunto
  aprobado. El canal real hoy es la importación del front (HU87) al banco de teóricos.
  Decisión de producto pendiente.
- **#7891, Gateway con dominio, curso y docente:** `GatewayQuestionModel` no envía esos datos.
- **#5362, idioma:** la generación no contempla el idioma del material.

## 2. Qué está verificado y qué no

| Verificación | Resultado | Fuente |
|---|---|---|
| Checkstyle | 0 violaciones en todos los módulos | corrida local |
| Tests unitarios | 6.335 corridos, 14 salteados, **1 falla**: `TextNormalizationPipelineTest.performanceLessThan2Ms` (midió 4 ms, límite 2 ms). Es un test de tiempo, inestable con poca memoria | corrida local |
| `./mvnw verify` completo | **FALLA** (BUILD FAILURE). Failsafe (integración) **no corrió** porque surefire cortó antes | corrida local |
| Integración (corrida anterior) | 16 errores en `RequiredResourceRegistryIT`, `RequiredResourceEventDeadLetterIT`, `EventOutboxKafkaFlowIT`. Causas: memoria de la JVM y conexiones a contenedores. **Sin verificar** en `develop` | corrida local anterior |
| PMD (`CommentSize`) | Corregido en `QuestionType.java` y `JdbcGenerationDraftStore.java`. **No confirmado** por una corrida limpia | Corrección aplicada, sin nueva corrida |
| Cruce de tipos LLM → front → banco | Verificado por código y tests unitarios. **No E2E** | Ver §4 |

**Nota:** el `verify` no se pudo completar en la máquina de desarrollo (sin memoria suficiente).
Lo que sigue es lo que falta correr en una máquina que lo soporte.

## 3. Pendientes del LLM

1. **Correr `./mvnw verify` completo** en una máquina con memoria y Docker. Antes de dar el
   cambio por listo:
   - resolver o justificar `performanceLessThan2Ms` (no subir el límite para que pase; ver
     `AGENTS.md` §3);
   - confirmar la integración (16 errores de la corrida 1);
   - confirmar PMD sin violaciones.
2. **Push y PR:** los hace una persona, no el agente.
3. **Archivo basura sin trackear:** `bash.exe.stackdump` en la raíz. Borrarlo; no commitear.
4. **Documentos que quedan desactualizados** (no se tocaron en este corte):
   - `docs/07-planificacion-y-trabajo-equipo/09-epicas-historias-tareas-sprints/historias/ep-11/README.md`
     marca H01 a H03 como borrador y H09 como en curso, cuando el código y Taiga los muestran
     como hechos. Además, el índice dice 271 h en la tabla y 247 h en la nota, y la épica dice 217 h.
   - `docs/registro/2026-10-01-epica-11-generador-evaluaciones.md` habla de 8 historias; Taiga
     tiene 17 (incluye 7 que no están en el repo: #5362, #7891, #7902, #8078, #8084, #8091, #10920).
5. **Runbook de desarrollo:** en el repo del front, `docs/generador-e2e-local.md`.

## 4. Lo que no se probó de punta a punta

- **Flujo completo** front → LLM (perfil `dev`, productor `demo`) → banco de teóricos
  (importación con `origin`). Nadie lo corrió todavía. El runbook dice qué configurar.
- **Cruce de validadores del banco** con el formato real que manda el front: corrido en teóricos,
  55 tests en verde (`ShortAnswerPayloadValidatorTest`, `OpenAnswerPayloadValidatorTest` y un test
  temporal que se borró después). No es prueba de integración.
- **Servicio de cursos (Tema 02):** no está en este workspace. Sin él el front no lista cohortes.

## 5. Comandos que faltan

```bash
# LLM (máquina con Docker y memoria suficiente)
./mvnw verify

# Teóricos (validadores del corto y el abierto; sin Docker)
./mvnw test -Dtest=ShortAnswerPayloadValidatorTest,OpenAnswerPayloadValidatorTest
```

Front: ver `2026-PIV-TPI-FE/docs/estado-y-pendientes.md`.
