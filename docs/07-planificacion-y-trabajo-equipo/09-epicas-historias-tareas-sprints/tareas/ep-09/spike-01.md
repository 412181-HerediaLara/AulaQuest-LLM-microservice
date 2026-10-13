# Tareas SMART — LLM-EP09-SPIKE-01 · Spike: definir la arquitectura de la doble implementación de RAG (SIN IA vs. CON IA vs. capa de decisiones con JEV)

> **Historia padre:** [`../../historias/ep-09/spike-01-rag-comparado.md`](../../historias/ep-09/spike-01-rag-comparado.md) · 16 h.
> Formato del [template de Tarea de Taiga](../../../10-plantillas/tarea-taiga.md); método **SMART** ([`../README.md`](../README.md)). La ficha cuelga en Taiga de su Historia de Usuario bajo EP-09.
>
> **Estado:** 🟢 Documentación completa (T1–T7; T1 con la muestra del PRD y el set de H08 designado
> —el corpus real de cátedra es #4000—; T7 con ADR-025 *Propuesto*, pendiente de aceptación formal).
> Las celdas `(a medir)` esperan el corpus real de la cátedra. Cada tarea lleva su etiqueta de tipo de
> trabajo.

---

## G03 · T1 — Acordar criterios, muestra y set de recuperación

**Historia padre:** G03 — Spike: definir la arquitectura de la doble implementación de RAG (SIN IA vs. CON IA vs. capa de decisiones con JEV) *(ref a asignar)*.

**Objetivo (SMART)**
- **Específica:** fijar los criterios comunes (funcional con cita verificable, costo, estabilidad, escalabilidad, integración, soberanía, latencia, determinismo) y preparar la muestra real de material docente más el set de recuperación etiquetado.
- **Medible:** hay un documento de criterios, una muestra de material autorizado y un set de recuperación con consultas etiquetadas (pregunta + documento/página esperada), sin datos sensibles.
- **Alcanzable:** 3 h, una persona o pareja.
- **Relevante:** sirve a CA1 y CA2; Escenario 0.
- **Acotada en el tiempo:** 3 h.

**Pasos / alcance**
- Acordar los ocho criterios y cómo se evidencia cada uno.
- Elegir la muestra real de material docente autorizado (una cohorte).
- Armar el set de recuperación etiquetado.
- **Queda fuera:** probar los modos, que es T2–T4.

**Criterio de terminado (Done)**
Los criterios, la muestra y el set de recuperación quedan en la documentación.

**Estado:** 🟢 Hecha (documentación) — el acuerdo de T1 está en el spike `04` §1.1: los criterios
(§1), la **muestra real autorizada** adoptada (`PRD-Plataforma-Gamificada-TP.pdf`, con la salvedad de
que es el PRD de la plataforma y no material de una cohorte) y el **set de recuperación designado**
(suite de benchmark de `LLM-EP09-H08`, `V77` + `rag-benchmark-corpus.json`). El spike **no** construye
el corpus real: su promoción a corpus de cátedra es la tarea **#4000**. Las mediciones de T2–T4
siguen `(a medir)`.

**Estimación y dependencias**
Horas: 3 · Paso del orden de construcción: contrato y amenaza
Depende de: — · Traza: CA1, CA2; Escenario 0.

---

## G03 · T2 — Evaluar y documentar el modo SIN IA

**Historia padre:** G03 — Spike: definir la arquitectura de la doble implementación de RAG (SIN IA vs. CON IA vs. capa de decisiones con JEV) *(ref a asignar)*.

**Objetivo (SMART)**
- **Específica:** comparar el FTS nativo de Postgres contra BM25 de extensión y Lucene embebido, con compuerta de abstención y síntesis extractiva por plantilla; medir recall@K, latencia P50/P95, costo e independencia de red.
- **Medible:** hay una tabla de resultados por motor y una decisión recomendada, con toda celda no medida marcada `(a medir)`.
- **Alcanzable:** 3 h, una persona o pareja.
- **Relevante:** sirve a CA1 y CA2; Escenarios A1–A4.
- **Acotada en el tiempo:** 3 h.

**Pasos / alcance**
- Correr el set de recuperación sobre el FTS nativo (`tsvector` + GIN).
- Contrastar BM25 de extensión y Lucene cualitativamente (sin adoptar dependencias).
- Verificar abstención, aislamiento por `scope_id` y operación con la red caída.
- **Queda fuera:** implementar el índice en producción y adoptar la extensión BM25.

**Criterio de terminado (Done)**
La tabla comparativa y la recomendación del modo SIN IA están en la documentación.

**Estado:** 🟢 Hecha — documentado en el spike `04` §3 y §9.1 (FTS nativo recomendado; BM25/Lucene
como alternativa). recall@K, latencia y costo quedan `(a medir)` hasta correr el set con corpus real.

**Estimación y dependencias**
Horas: 3 · Paso del orden de construcción: dominio y caso de uso
Depende de: T1 · Traza: CA1, CA2; Escenarios A1–A4.

---

## G03 · T3 — Evaluar y documentar el modo CON IA

**Historia padre:** G03 — Spike: definir la arquitectura de la doble implementación de RAG (SIN IA vs. CON IA vs. capa de decisiones con JEV) *(ref a asignar)*.

**Objetivo (SMART)**
- **Específica:** comparar embeddings local (open-weights) contra cloud, pgvector HNSW, híbrido RRF y reranker opcional; medir recall@K, latencia, costo y soberanía; verificar el fallback a SIN IA.
- **Medible:** hay una tabla de resultados por eje y una decisión recomendada, con la estrategia de fallback documentada.
- **Alcanzable:** 3 h, una persona o pareja.
- **Relevante:** sirve a CA1 y CA2; Escenarios B1–B4.
- **Acotada en el tiempo:** 3 h.

**Pasos / alcance**
- Medir embeddings local vs. cloud sobre la muestra y el set de recuperación.
- Evaluar pgvector HNSW y la fusión híbrida RRF (y reranker si el ruido lo justifica).
- Verificar abstención, separación por `embedding_model` y fallback a SIN IA.
- **Queda fuera:** implementar el pipeline en producción.

**Criterio de terminado (Done)**
La tabla comparativa y la recomendación del modo CON IA están en la documentación.

**Estado:** 🟢 Hecha — documentado en el spike `04` §4, §7 y §9.2 (embeddings + pgvector HNSW +
híbrido RRF + reranker opcional + LLM por el AI Gateway). Las mediciones quedan `(a medir)`.

**Estimación y dependencias**
Horas: 3 · Paso del orden de construcción: adaptadores
Depende de: T1 · Traza: CA1, CA2; Escenarios B1–B4.

---

## G03 · T4 — Evaluar la capa de decisiones (JEV vs. alternativas on-prem)

**Historia padre:** G03 — Spike: definir la arquitectura de la doble implementación de RAG (SIN IA vs. CON IA vs. capa de decisiones con JEV) *(ref a asignar)*.

**Objetivo (SMART)**
- **Específica:** comparar JEV contra alternativas locales (`embedding-kNN`, Llama Prompt Guard 2) y structured outputs en los tres momentos (routing, filtro de evidencia, grounding); medir F1, latencia y costo por 1.000 decisiones.
- **Medible:** hay una tabla comparativa y un criterio de adopción explícito (adoptar JEV solo si la ventaja medida lo justifica).
- **Alcanzable:** 3 h, una persona o pareja.
- **Relevante:** sirve a CA1 y CA2; Escenarios C1–C4.
- **Acotada en el tiempo:** 3 h.

**Pasos / alcance**
- Definir las preguntas tipadas (`choice`, `score`, `noul`) de los tres momentos.
- Contrastar JEV contra la alternativa local en precisión, latencia y soberanía.
- Verificar el fallback cuando el proveedor no responde dentro del timeout.
- **Queda fuera:** adoptar JEV o el modelo local y escribir el adaptador de producción.

**Criterio de terminado (Done)**
La tabla comparativa y el criterio de adopción de la capa de decisiones están en la documentación.

**Estado:** 🟢 Hecha — documentado en el spike `04` §5 y §9.3 (adoptar JEV solo si la ventaja medida
lo justifica; alternativa on-prem detrás de `DecisionPort`). F1, latencia y costo quedan `(a medir)`.

**Estimación y dependencias**
Horas: 3 · Paso del orden de construcción: adaptadores
Depende de: T1 · Traza: CA1, CA2; Escenarios C1–C4.

---

## G03 · T5 — Definir el contrato común y la conmutación/fallback

**Historia padre:** G03 — Spike: definir la arquitectura de la doble implementación de RAG (SIN IA vs. CON IA vs. capa de decisiones con JEV) *(ref a asignar)*.

**Objetivo (SMART)**
- **Específica:** definir el contrato único de salida (respuesta + citas + estado) para ambos modos, la selección de modo por configuración externa y el fallback automático CON IA → SIN IA ante cuota/red/breaker, con paridad de pruebas en CI.
- **Medible:** hay un diagrama y las reglas de convivencia escritas, con el fallback trazable por `traceparent`/`X-Request-Id`.
- **Alcanzable:** 2 h, una persona o pareja.
- **Relevante:** sirve a CA3; Escenarios B4 y D1.
- **Acotada en el tiempo:** 2 h.

**Pasos / alcance**
- Definir el modelo de respuesta común a los dos modos.
- Especificar la selección de modo (configuración externa, no hardcodeada).
- Especificar el fallback automático y cómo se registra.
- **Queda fuera:** implementar la conmutación, que será una historia nueva.

**Criterio de terminado (Done)**
El contrato común y las reglas de convivencia/fallback están en la documentación.

**Estado:** 🟢 Hecha — documentado en el spike `04` §7 (mismo contrato de salida, **sin cambios**; la
modalidad es **interna**; selección de modo por configuración externa y fallback CON IA → SIN IA ante
cuota/red/breaker **trazable por `traceparent`/`X-Request-Id`**, con paridad de pruebas en CI). Su
implementación queda propuesta como HU-A `LLM-EP09-H10` · T12 (ver también el acoplamiento estricto al
contrato en el ADR-025).

**Estimación y dependencias**
Horas: 2 · Paso del orden de construcción: seguridad y resiliencia
Depende de: T2, T3 · Traza: CA3; Escenarios B4, D1.

---

## G03 · T6 — Redactar el informe comparado

**Historia padre:** G03 — Spike: definir la arquitectura de la doble implementación de RAG (SIN IA vs. CON IA vs. capa de decisiones con JEV) *(ref a asignar)*.

**Objetivo (SMART)**
- **Específica:** consolidar el informe comparado de los tres modos con el dictamen por caso (qué implementar y por qué).
- **Medible:** el informe [`04 — RAG comparado`](../../../../03-capacidades-de-ia/rag-e-ingesta/04-spike-automatizacion-rag-deterministico.md) existe en el repo con la comparación por ejes y el dictamen por modo.
- **Alcanzable:** 1 h, una persona o pareja.
- **Relevante:** sirve a CA1, CA2 y CA5; Escenarios D2–D3.
- **Acotada en el tiempo:** 1 h.

**Pasos / alcance**
- Consolidar el informe comparado con el dictamen por modo.
- Dejar **propuestas** las historias derivadas, sin cargarlas en Taiga.
- **Queda fuera:** redactar el ADR (T7) y cargar las historias nuevas.

**Criterio de terminado (Done)**
El informe está publicado y las historias derivadas quedan propuestas.

**Estado:** 🟢 Hecha — informe consolidado en el spike `04`, con las **historias derivadas
propuestas** en §11 (HU-A `LLM-EP09-H10` —modo SIN IA, consolida ex-HU-A y HU-B— y HU-C `LLM-EP09-H12` —calidad—, sin cargar en Taiga). Las mediciones
pendientes viven en T2–T4.

**Estimación y dependencias**
Horas: 1 · Paso del orden de construcción: demo y evidencia
Depende de: T2, T3, T4, T5 · Traza: CA1, CA2, CA5; Escenarios D2–D3.

---

## G03 · T7 — Redactar el ADR-025 (arquitectura de la doble implementación de RAG)

**Historia padre:** G03 — Spike: definir la arquitectura de la doble implementación de RAG (SIN IA vs. CON IA vs. capa de decisiones con JEV) *(ref a asignar)*.

**Objetivo (SMART)**
- **Específica:** registrar en un ADR formal la arquitectura por modo, el contrato común, la conmutación/fallback y los criterios de revisión que recomienda el spike, para que la decisión quede aceptada por el equipo.
- **Medible:** existe `docs/00-gobierno-y-evolucion/adr/ADR-025-...md` con el formato de ADR-023/024 (Contexto, Opciones, Comparación, Decisión, Consecuencias, Referencias), enlazado desde el spike y desde la historia.
- **Alcanzable:** 1 h, una persona o pareja.
- **Relevante:** sirve a CA3; Escenario D1.
- **Acotada en el tiempo:** 1 h.

**Pasos / alcance**
- Redactar el ADR-025 con la decisión por modo y el fallback, tomando como insumo el spike `04`.
- Registrarlo como decisión del equipo (aprobación de quien gobierne los ADR).
- Enlazarlo desde el spike y desde la historia del spike.
- **Queda fuera:** aprobar dependencias nuevas (BM25, JEV, runtime de embeddings) y cargar las historias derivadas.

**Criterio de terminado (Done)**
El ADR-025 está publicado, aprobado y enlazado; el número no colisiona (el próximo libre en `adr/` es **025**).

**Estado:** 🟢 Hecha (redacción) — creado
[`ADR-025 — Arquitectura de la doble implementación de RAG`](../../../../00-gobierno-y-evolucion/adr/ADR-025-arquitectura-doble-implementacion-rag.md)
y enlazado desde el spike `04` §9.5. Queda pendiente la **aceptación formal** por quien gobierna
los ADR (por eso el ADR figura como *Propuesto*).

**Nota:** la premisa del PO de **doble implementación obligatoria** y la recomendación del spike se congelan en este ADR. Crear el ADR requiere aprobación explícita (no se redacta por iniciativa propia).

**Estimación y dependencias**
Horas: 1 · Paso del orden de construcción: cierre y decisión
Depende de: T6 · Traza: CA3; Escenario D1.
