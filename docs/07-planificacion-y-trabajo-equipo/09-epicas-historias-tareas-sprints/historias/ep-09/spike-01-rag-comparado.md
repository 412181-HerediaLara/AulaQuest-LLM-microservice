# G03 — Spike: definir la arquitectura de la doble implementación de RAG (SIN IA vs. CON IA vs. capa de decisiones con JEV)

- **ID interno:** LLM-EP09-SPIKE-01 *(provisorio, a confirmar)*
- **Épica:** EP-09 · RAG y consulta de material (F3)
- **Taiga:** *(a asignar)*
- **Tipo:** Spike (enabler; no acredita la **V** de INVEST como funcionalidad de usuario)
- **Sprint:** S14 (previo al primer recorrido RAG completo) · **Estimación (plan):** ~16 h · **Puntos sugeridos (Fibonacci):** 5
- **Dependencias:** ninguna historia depende de él; se relaciona con LLM-EP09-H01/H02 (ingesta/consulta) y H09 (operación)
- **Insumo:** spike [`04 — RAG comparado (SIN IA vs. CON IA vs. capa de decisiones con JEV)`](../../../../03-capacidades-de-ia/rag-e-ingesta/04-spike-automatizacion-rag-deterministico.md)
- **Referente de producto:** *(a completar en Planning)*

---

## Descripción (Como / Quiero / Para)

- **Como:** equipo de ingeniería y arquitectura de `llm-service`
- **Quiero:** evaluar y comparar técnica y económicamente tres formas de implementar RAG (modo SIN IA léxico/determinístico, modo CON IA generativo/vectorial y capa de decisiones tipadas con JEV)
- **Para:** definir la arquitectura de doble implementación obligatoria requerida por el PO, garantizando disponibilidad del 100 %, costo predecible, baja latencia y conmutación automática resiliente

---

## Notas / Observaciones

- **Reglas de negocio:** es un spike con **timebox**: entrega un informe comparado de los tres modos bajo los mismos criterios, un **dictamen por caso** y una **decisión escrita (ADR)**. La premisa del PO es una **doble implementación obligatoria** (SIN IA y CON IA) con la capa de decisiones como capa optativa encima; el spike define **cómo** se implementa cada una y **cómo conviven**, no si se hacen. **No implementa** el RAG en producción, **no crea tablas, migraciones ni dependencias** nuevas. Si la decisión implica trabajo, nace una historia nueva (no se carga acá).
- **Pregunta guía:** ¿cuál es la mejor forma de recuperar y responder sobre material docente —léxico determinístico vs. denso semántico—, y una capa de decisiones tipadas (JEV u on-prem) abarata/acelera el pipeline sin perder calidad ni soberanía, manteniendo disponibilidad y costo predecibles?
- **Validaciones:** cada modo se evalúa con **los mismos criterios**: funcional (cita verificable), costo, estabilidad, escalabilidad, integración, soberanía, latencia y determinismo. La lista de motores/proveedores se acota con el equipo; toda cifra lleva fuente y fecha o queda marcada `(a medir)`.
- **Datos obligatorios:** una **muestra real de material docente autorizado** de al menos una cohorte y un **set de evaluación de recuperación etiquetado** (preguntas + documento/página esperada).
- **Performance (tiempos, volumen, límites):** se mide por modo la **latencia P50/P95** de retrieval/embedding/decisión y el **tiempo de ingesta por documento**, además de **recall@K** sobre el set de recuperación `(a medir)`.
- **Seguridad (roles, permisos, datos sensibles):** la muestra no incluye claves, prompts del sistema ni datos personales. Toda llamada a embeddings, LLM o JEV cloud pasa por el **AI Gateway (M1)** y sale del entorno **solo con aprobación** (soberanía). Aislamiento estricto por `scope_id`.
- **Accesibilidad (WCAG / teclado / lectores):** no aplica.
- **Otros:** `pgvector` ya está habilitado (`V28__tutor_conversations_and_rag.sql`); el spike **no asume** más soporte que el que fija esa migración. El RAG es de otro equipo: **se consume como cliente, no se modifica**. MTEB **no decide** (solo acorta la lista). Adoptar JEV o una extensión léxica (BM25) requiere aprobación explícita antes de seguir. **Antecedentes:** ADR-023 (proveedor de embeddings) y ADR-024 (dependencias OCR/migraciones RAG); se relaciona con el [spike multifuente](../../../../03-capacidades-de-ia/rag-e-ingesta/02-spike-rag-multifuente.md) y el [spike EP-08 de moderación](../../../../06-operacion-calidad-y-pruebas/spike-ep08-01-moderation-corpus.md).

---

## Criterios de Aceptación (CA)

- [ ] **CA1:** el informe compara, para **cada uno de los tres modos**, sus alternativas internas bajo los **mismos criterios**, y deja una arquitectura recomendada por modo con su alternativa/fallback.
- [ ] **CA2:** se probó **cada modo** con la **misma muestra** de material y el mismo set de recuperación, y se registraron **recall@K, latencia y costo** por modo.
- [ ] **CA3:** el informe define el **contrato común y la conmutación/fallback** entre modos (T5) y la decisión queda **escrita en un ADR aceptado por el equipo** (**T7**, p. ej. ADR-025).
- [ ] **CA4 (negativo):** la prueba **no usó datos sensibles**, no creó tablas/migraciones/dependencias nuevas y **no envió material fuera del entorno** sin aprobación.
- [ ] **CA5:** si la decisión requiere trabajo, quedan **propuestas las historias** de implementación, **sin cargarlas**.

---

## BDD

**Característica:** el equipo decide con evidencia cómo implementar y hacer convivir los modos de RAG, probando los mismos escenarios en cada caso.

### Escenario 0 — Comparación con la misma vara

- **Dado:** los tres modos y los criterios acordados
- **Cuando:** se prueban con la misma muestra de material y el mismo set de recuperación
- **Entonces:** el informe muestra resultados comparables (recall@K, latencia, costo) por modo, con toda celda sin medir marcada `(a medir)`

### Escenarios RAG SIN IA

**Escenario A1 — Recupera y cita**
- **Dado:** una consulta documental con respuesta en el material y con la red caída
- **Cuando:** se ejecuta la búsqueda léxica y la síntesis extractiva por plantilla
- **Entonces:** la respuesta cita `documento · página · sección` verbatim y registra el score del mejor fragmento

**Escenario A2 — Abstención**
- **Dado:** una consulta cuyo mejor score no supera el umbral (o hay menos de `minChunks` sobre el umbral)
- **Cuando:** se evalúa la compuerta de soporte
- **Entonces:** se responde con abstención formal, sin inventar texto

**Escenario A3 — Aislamiento por scope**
- **Dado:** fragmentos de dos cohortes distintas
- **Cuando:** se consulta por una cohorte
- **Entonces:** nunca aparecen fragmentos de la otra cohorte y el filtro se aplica en el servidor, no en el prompt

**Escenario A4 — Sin red / sin cuota**
- **Dado:** el modo SIN IA como único habilitado
- **Cuando:** el servicio corre sin acceso a internet
- **Entonces:** la funcionalidad completa sigue operativa (determinística, costo $0)

### Escenarios RAG CON IA

**Escenario B1 — Recupera por similitud y cita**
- **Dado:** una consulta parafraseada o coloquial sobre el material
- **Cuando:** se embebe la consulta y se busca el top-K con pgvector (HNSW coseno), filtrando por `scope_id`
- **Entonces:** la respuesta llega con fuente/página correctas y se registran similitud, tokens y costo

**Escenario B2 — Abstención sin gastar tokens**
- **Dado:** una consulta cuya mejor similitud queda bajo el umbral
- **Cuando:** se evalúa la compuerta de soporte
- **Entonces:** se responde con abstención y no se invoca el LLM (0 tokens)

**Escenario B3 — No mezclar modelos de embedding**
- **Dado:** un índice con vectores de dos modelos distintos (`embedding_model`)
- **Cuando:** se busca
- **Entonces:** el filtro por modelo activo separa los vectores viejos y la búsqueda no se degrada en silencio

**Escenario B4 — Fallback a SIN IA**
- **Dado:** el proveedor de embeddings caído, cuota agotada o breaker abierto
- **Cuando:** llega una consulta al modo CON IA
- **Entonces:** el orquestador conmuta al modo SIN IA y devuelve la respuesta con el mismo contrato de salida (no un 500 crudo)

### Escenarios de la capa de decisiones (JEV y alternativas)

**Escenario C1 — Routing (choice)**
- **Dado:** una consulta y un enum de intenciones (documental / operativa / fuera de alcance / inyección)
- **Cuando:** la capa de decisión clasifica la intención
- **Entonces:** devuelve la intención con su confianza y lo fuera de alcance o inyección aborta temprano, sin retrieval ni LLM

**Escenario C2 — Filtro de evidencia (noul = false)**
- **Dado:** fragmentos recuperados que no sustentan la respuesta
- **Cuando:** se evalúa el `noul`
- **Entonces:** se abstiene sin llamar al LLM (0 tokens)

**Escenario C3 — Verificación de grounding (noul)**
- **Dado:** una respuesta candidata y sus fuentes
- **Cuando:** se verifica el grounding
- **Entonces:** una cita espuria o una fuga de datos restringidos se bloquea y alerta antes de entregar

**Escenario C4 — Timeout / proveedor caído**
- **Dado:** el proveedor de decisiones que no responde dentro del timeout estricto
- **Cuando:** el pipeline necesita una decisión
- **Entonces:** cae al fallback local (compuerta matemática en SIN IA / umbral de similitud en CON IA) y el RAG no deja de funcionar por depender de JEV

### Escenarios de cierre (decisión)

**Escenario D1 — Decisión registrada**
- **Dado:** el informe terminado con el dictamen por caso
- **Cuando:** el equipo lo revisa
- **Entonces:** queda un ADR con la arquitectura por modo, el contrato común, el fallback y los próximos pasos

**Escenario D2 — Trabajo derivado (sin cargar)**
- **Dado:** una decisión que implica implementar o medir más
- **Cuando:** se cierra el spike
- **Entonces:** quedan propuestas las historias nuevas, sin cargarlas en Taiga

**Escenario D3 (negativo) — Sin fuga ni dependencias**
- **Dado:** la muestra y las pruebas ejecutadas
- **Cuando:** se audita el spike
- **Entonces:** no se usaron claves, prompts del sistema ni datos personales; no se creó ninguna tabla, migración ni dependencia; ningún material salió del entorno sin aprobación

---

## Prototipo

- **Capturas:** no aplica.
- **Mock API / Swagger:** no aplica; el informe incluye diagramas de flujo (mermaid) por modo y esqueletos de código detrás de puertos, no contratos desplegados.

---

## Estimación / Prioridad

- **Puntos sugeridos (Fibonacci):** 5, a confirmar en Planning Poker
- **Prioridad (MoSCoW):** Should, porque el primer recorrido RAG de S14 necesita la decisión, aunque puede arrancar con un modo y conmutar después
- **INVEST:**
    - **Independiente:** no bloquea a otras historias; informa a H01/H02.
    - **Negociable:** la lista de motores/proveedores se ajusta con el equipo.
    - **Valiosa:** habilita la doble implementación con disponibilidad, costo y latencia predecibles, en lugar de construir a ciegas.
    - **Estimable:** 7 tareas de una jornada o menos, unas 16 h.
    - **Pequeña:** cabe en un sprint (timebox).
    - **Testeable:** cada CA y cada escenario se responde con sí o no.

---

## Dependencias / Impactos

- **Servicios involucrados:** M1 (AI Gateway) y M2 (RAG); el RAG de otro equipo se consume como cliente, no se modifica.
- **Módulos afectados:** `docs/03-capacidades-de-ia/rag-e-ingesta/` y, si se elige, una herramienta local de apoyo. Nada en producción.
- **Otros equipos / aprobaciones:** equipo del RAG (contrato de consumidor), quien gobierne los ADR y quien apruebe dependencias nuevas (extensión BM25, JEV, runtime de embeddings).
- **Impacto en datos / migraciones:** no; `pgvector` ya está habilitado por `V28`.
- **Riesgos y mitigación:** elegir por MTEB o por moda (set de recuperación propio); mezclar modelos de embedding (`embedding_model` + filtro); acoplarse a JEV (puerto `DecisionPort` con fallback local); asumir volumen/costo sin medir (`(a medir)` + remedir en piloto).

---

## Tareas hijas (Taiga)

| Tarea | Resumen | Tipo | h | Dep. | CA / Esc. | Estado |
|---|---|---|---:|---|---|---|
| **T1** *(ref a asignar)* | Acordar criterios, muestra y set de recuperación | Investigación / Análisis | 3 | — | CA1, CA2 · Esc. 0 | 🟢 Hecha |
| **T2** *(ref a asignar)* | Evaluar y documentar el modo SIN IA | Investigación / Documentación | 3 | T1 | CA1, CA2 · A1–A4 | 🟢 Hecha |
| **T3** *(ref a asignar)* | Evaluar y documentar el modo CON IA | Investigación / Documentación | 3 | T1 | CA1, CA2 · B1–B4 | 🟢 Hecha |
| **T4** *(ref a asignar)* | Evaluar la capa de decisiones (JEV vs. on-prem) | Investigación / Documentación | 3 | T1 | CA1, CA2 · C1–C4 | 🟢 Hecha |
| **T5** *(ref a asignar)* | Definir el contrato común y la conmutación/fallback | Diseño / Análisis | 2 | T2, T3 | CA3 · B4, D1 | 🟢 Hecha |
| **T6** *(ref a asignar)* | Redactar el informe comparado y proponer historias | Documentación | 1 | T2–T5 | CA1, CA2, CA5 · D2–D3 | 🟢 Hecha |
| **T7** *(ref a asignar)* | Redactar el ADR-025 (arquitectura de la doble implementación de RAG) | Documentación / Gestión | 1 | T6 | CA3 · D1 | 🟢 Redactado *(Propuesto)* |
| **Total** | | | **16** | | | |

Desglose SMART completo en [`tareas/ep-09/spike-01.md`](../../tareas/ep-09/spike-01.md).

> T1–T6 quedan documentadas en el spike `04` (T1 con la muestra del PRD y el set de `LLM-EP09-H08`
> designado; la promoción al corpus real de cátedra es **#4000**) y T7 con el ADR. Las **historias
> derivadas** quedan **propuestas** en el spike §11 — HU-A `LLM-EP09-H10` (modo SIN IA: indexado +
> consulta + conmutación; consolida las ex-HU-A y HU-B) y HU-C `LLM-EP09-H12` (calidad con juez LLM),
> sin cargar en Taiga. Las cifras
> cuantitativas marcadas `(a medir)` (recall@K, latencia, costo) se completan al correr el set con
> material real de la cátedra. La decisión se congela en el
> [`ADR-025`](../../../../00-gobierno-y-evolucion/adr/ADR-025-arquitectura-doble-implementacion-rag.md)
> (redactado; **pendiente de aceptación formal**).

> **Salvedad de alcance de la medición (2026-10-13).** El **modo SIN IA** se **documentó** (T2) pero
> **no se midió en vivo**: no existe índice léxico ni selector de modalidad en el código, así que las
> corridas comparadas del spike `04` §10.7 (e5-base/-small, mpnet, `nomic`, Jina, Gemini) cubren
> **solo el modo CON IA** (embeddings). Los `Pendientes` #4–#6 del ADR-025 (modo SIN IA, HU-A y HU-C)
> siguen sin implementar.

---

## Fuera del alcance

- No implementa el RAG en producción ni escribe el pipeline real.
- No crea tablas, migraciones ni dependencias (ni activa la extensión BM25 ni contrata JEV).
- No carga en Taiga las historias de implementación que salgan de la decisión.
