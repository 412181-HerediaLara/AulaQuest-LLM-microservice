# Tareas SMART — LLM-EP09-SPIKE-01 · Spike: definir la arquitectura de la doble implementación de RAG (SIN IA vs. CON IA vs. capa de decisiones con JEV)

> **Historia padre:** [`../../historias/ep-09/spike-01-rag-comparado.md`](../../historias/ep-09/spike-01-rag-comparado.md) · 16 h.
> Formato del [template de Tarea de Taiga](../../../10-plantillas/tarea-taiga.md); método **SMART** ([`../README.md`](../README.md)). La ficha cuelga en Taiga de su Historia de Usuario bajo EP-09.
>
> **Estado:** ⚪ Borrador (backlog, sin asignar). Cada tarea lleva su etiqueta de tipo de trabajo.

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

**Estimación y dependencias**
Horas: 2 · Paso del orden de construcción: seguridad y resiliencia
Depende de: T2, T3 · Traza: CA3; Escenarios B4, D1.

---

## G03 · T6 — Redactar el informe comparado y el ADR, y proponer historias

**Historia padre:** G03 — Spike: definir la arquitectura de la doble implementación de RAG (SIN IA vs. CON IA vs. capa de decisiones con JEV) *(ref a asignar)*.

**Objetivo (SMART)**
- **Específica:** cerrar el informe con el dictamen por caso y un ADR aceptado por el equipo, y dejar **propuestas** las historias de implementación sin cargarlas.
- **Medible:** hay un informe y un ADR en el repo y, si corresponde, borradores de historias nuevas.
- **Alcanzable:** 2 h, una persona o pareja.
- **Relevante:** sirve a CA3, CA4 y CA5; Escenarios D1–D3.
- **Acotada en el tiempo:** 2 h.

**Pasos / alcance**
- Consolidar el informe comparado con el dictamen por modo.
- Redactar el ADR y registrarlo como decisión del equipo.
- Proponer las historias derivadas, sin cargarlas en Taiga.
- **Queda fuera:** cargar las historias nuevas y aprobar dependencias.

**Criterio de terminado (Done)**
El informe y el ADR están publicados y las historias derivadas quedan propuestas.

**Estimación y dependencias**
Horas: 2 · Paso del orden de construcción: demo y evidencia
Depende de: T2, T3, T4, T5 · Traza: CA3, CA4, CA5; Escenarios D1–D3.
