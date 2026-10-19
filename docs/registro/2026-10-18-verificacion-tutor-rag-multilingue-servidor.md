# Tutor — verificación E2E multilingüe y RAG cross-lingual en el servidor (18/10/2026)

Fecha: 2026-10-18. Épica «G03 — Tutor» ([`LLM-EP05-H05`](../07-planificacion-y-trabajo-equipo/09-epicas-historias-tareas-sprints/historias/ep-05/h05.md)).
Registro de la verificación de extremo a extremo (solo lectura / ejecución de flujo del tutor) en
el servidor compartido una vez desplegado el PR #193
([síntesis cross-lingual y mimetismo lingüístico](2026-10-15-tutor-sintesis-cross-lingual.md)).

---

## 1. Entorno y estado de los servicios verificados

- **Descubrimiento Eureka:** `LLM-SERVICE` (`:8084`, health `:8085/actuator/health`) registrado en
  estado `UP`.
- **Integración con Tema 05 (`practical-challenge-service`, `:8094`):** contenedor activo con
  `TUTOR_CLIENT=http` apuntando a `http://llm-service:8084`.
- **Curso y cohorte de prueba:** materia **Programación III**
  (`course_cohort_id = dafa123c-89f5-4721-922b-ac286923a11c`).
- **Material pedagógico indexado en `rag_documents` / `rag_chunks` (estado `READY`):**
  1. `TUP_3C_PIII_BE_TEO_U3_Algoritmos.pdf` — 30 páginas, **143 chunks** (Español).
  2. `TUP_3C_PIII_BE_TEO_U4_MicroservicioSpring.pdf` — 33 páginas, **119 chunks** (Español).
  3. `https://angular.dev/overview` — **9 chunks** (Inglés).

---

## 2. Casos de prueba ejecutados de extremo a extremo

Todas las pruebas se ejecutaron invocando el flujo real de desafíos prácticos
(`POST /api/v1/practical-challenges/attempts/{attemptId}/tutor/messages` en
`practical-challenge-service` $\rightarrow$ `POST /api/llm/tutor/interactions` en `llm-service`):

| # | Escenario probado | Idioma de la pregunta | Material RAG recuperado (`<material_curso>`) | Resultado HTTP / Estado | Comportamiento observado en la respuesta del Tutor |
| :-: | :--- | :---: | :--- | :---: | :--- |
| **1** | Consulta inicial de orientación sobre el desafío (`attemptId = 05ccbed9-...`) | **Español** | Sin material específico (`v1` / general) | `200 OK` (`state: completed`) | Guía socrática en español explicando cómo encarar el objetivo paso a paso sin revelar código. |
| **2** | Misma consulta de orientación en el mismo intento cambiando a inglés | **Inglés** | Sin material específico (`v1` / general) | `200 OK` (`state: completed`) | Mimetismo inmediato: responde 100 % en inglés manteniendo el hilo de la conversación. |
| **3** | Consulta conceptual sobre algoritmos y estructuras de datos | **Español** | `TUP_3C_PIII_BE_TEO_U3_Algoritmos.pdf` *(Español)* | `200 OK` (`state: completed`, `prompt_version: v2`) | Recupera fragmentos de la Unidad 3 y formula preguntas guía en español alineadas con el PDF de la cátedra. |
| **4** | **Cross-Lingual (`ES → EN`):** Consulta en español sobre componentes en Angular (`attemptId = 8c945c22-...`) | **Español** | `https://angular.dev/overview` *(Inglés)* | `200 OK` (`state: completed`, `prompt_version: v2`) | Recupera los chunks en inglés de Angular y explica/pregunta en **español**, conservando intactos los términos `@Component`, `template` y `selector`. |
| **5** | **Cross-Lingual (`EN → ES`):** Consulta en inglés sobre microservicios y Eureka (`attemptId = c4232bcf-...`) | **Inglés** | `TUP_3C_PIII_BE_TEO_U4_MicroservicioSpring.pdf` *(Español)* | `200 OK` (`state: completed`, `prompt_version: v2`) | Recupera los chunks en español de la Unidad 4 (`multilingual-e5-base`) y realiza la síntesis socrática en **inglés** sin traducir términos técnicos (`Spring Boot`, `Eureka`, `API Gateway`). |

---

## 3. Verificación del estado visual en el Frontend web

Durante la revisión en modo lectura del contenedor `webapp` y del repositorio `2026-PIV-TPI-FE` se
confirmó por qué el panel visual del chat del tutor no aparece actualmente al abrir un desafío desde
el navegador web:

- En `practical-challenges.routes.ts` (commit `6da33f4a` de Tema 05), la ruta
  `attempts/:attemptId` dejó de montar `AttemptWorkspacePageComponent` (que incluía el botón
  *"Abrir tutor IA"* y `<app-attempt-tutor-panel>`) y pasó a montar `AttemptLaunchPageComponent`
  (que redirige a la aplicación de escritorio vía Docker `tpi-desktop`), mientras que la vista
  inline (`AttemptInlineWorkspacePageComponent`) solo renderiza el editor de código.
- Por su parte, la ruta `/ai-tutor` del menú general corresponde a una maqueta estática desconectada
  del backend.
- **Conclusión:** el flujo backend entre `practical-challenge-service` y `llm-service` (incluyendo
  RAG, mimetismo lingüístico y síntesis cross-lingual) se encuentra 100 % operativo en el servidor.
