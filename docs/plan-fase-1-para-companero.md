# Plan de cierre de la Fase 1 y traspaso a la Fase 2 (consumo y costo de IA)

> Tiene tres partes: (1) el plan, (2) el prompt para el agente de quien ejecute la Fase 1
> (autocontenido), (3) la plantilla del traspaso que ese agente debe generar al terminar, para
> arrancar la Fase 2 con el estado real.

---

## Parte 1 — Plan: Fase 1 entera, en orden, un PR por etapa

**Reparto acordado:** una persona hace la Fase 1 completa (18 HU, 77 tareas, 314 h); otra hace la Fase 2
(9 HU, 37 tareas, 151 h) **después**, ya con datos reales (registro persistente y saldo en base).

### Reglas de cada etapa
- Una rama `feature/<descripcion>` desde `develop` actualizado y **un PR a `develop` por etapa**.
- Antes de cada PR: `git diff --check`, `./mvnw clean verify` y `./mvnw jacoco:report` en verde
  (cobertura ≥ 90 %), y `/revisar-pr` sobre la rama. La evidencia va pegada en el cuerpo del PR.
- Nada de migraciones, OpenAPI ni AsyncAPI sin **aprobación explícita previa** (se propone, se espera el
  sí, recién entonces se escribe).
- Taiga: las tareas pasan a **Done solo cuando el PR se mergea**.
- Dinero siempre `BigDecimal`/`NUMERIC` y cadena decimal en el wire; nunca `double`.

### Etapas

| Etapa | Contenido (HU de Taiga) | Horas | Aprobaciones previas |
|---|---|---|---|
| **0 Decisiones** | A1 (qué se guarda, retención, lista de dominios), J1 (bolsa, mínimo, decimales), G4 (el Gateway enruta `llm-service` y ADMIN llega con su rol) | 9 | Producto y responsable de datos |
| **1 Registro persistente** | HU N (ref 7847): N1 migración, N2 persistir sin prompts, N3 dominio/curso/usuario opcionales, N4 precios con decimales, N5 reconstruir contadores, N6 curso usa IA, N7 pruebas, N8 docs | 34 | **Migración N1** |
| **2 Atribución** | T1 a T7: cada función informa dominio, curso y usuario. T4 (RAG) va como **propuesta a su dueño** | 35 | Dueño de cada función |
| **3 Consultas** | A2 y A3 (filtro `include_non_ai`), B proveedores (migración B2), C dominios, D evolución | 65 | **Migración B2** y **OpenAPI** |
| **4 Reparto y usuarios** | J bolsa y reparto (migración J2), luego E consumo por usuario (solo ADMIN) | 53 | **Migración J2**, **OpenAPI** |
| **5 Pantallas** | H demo HTML → I Angular → G5 y G6 (conformidad y portar a Backoffice) | 94 | Conformidad de Backoffice |
| **6 Aviso de techo (opcional)** | F evento de umbral 70/90/100 % | 11 | **AsyncAPI** |
| **7 Cierre y traspaso** | Validar la Fase 1 con evidencia y generar el prompt de la Fase 2 (Parte 3) | 0 | — |

G1, G2 y G3 (contrato, brief y 22 ejemplos) **ya están hechas** y viajan en el PR de admin delegado; las
horas restantes de G suman 9 (G4 en la etapa 0, G5 y G6 en la 5). Total: 314 h.

### Qué conviene paralelizar dentro de la Fase 1 (si colaboran varios)
La etapa 5 (H e I) trabaja sobre los fixtures y no necesita el backend; la propuesta T4 al dueño del RAG
y las decisiones A1/J1 son documentos. Lo demás es secuencial: B, C, D, E y J leen lo que guarda N.

### Definición de "Fase 1 terminada"
- [ ] N1 aprobada y aplicada; cada llamada de IA deja un registro persistente sin prompts ni respuestas.
- [ ] T1 a T7 atribuyen dominio, curso y usuario (T4 entregada al dueño del RAG).
- [ ] Endpoints de consumo, proveedores, dominios, evolución, usuarios y reparto publicados en el
      OpenAPI **con aprobación**, con dinero exacto y `include_non_ai=false` por defecto.
- [ ] El profesor reparte USD con decimales sin superar la bolsa, con idempotencia y concurrencia probadas.
- [ ] Demo HTML recorrida (éxito, 403, 5xx) y Angular portada con la conformidad de Backoffice.
- [ ] Todos los PR mergeados, tareas en Done, y evidencia del gate de cada PR.
- [ ] Traspaso a la Fase 2 generado (Parte 3).

---

## Parte 2 — Prompt para el agente del compañero (pegar completo)

````
Trabajás en el repositorio `tpi-llm` (llm-service, Tema 07, grupo G03). Respondé en español y con
honestidad: si algo falla o no se verificó, decilo; no declares nada "listo" sin evidencia.

## Reglas que no se negocian
- Leé `CLAUDE.md` y `AGENTS.md` del repo antes de actuar. Nunca `git push` (lo hace la persona),
  nunca `Co-Authored-By` ni atribución a IA en commits o PR. Commits con la identidad de git de la
  persona, asunto en inglés con Conventional Commits.
- Sin migraciones Flyway, sin cambios en `llm-service.openapi.yaml` / AsyncAPI y sin tocar quality
  gates sin aprobación explícita y puntual de la persona. Proponé primero; escribí después.
- El AI Gateway y el código de otras funciones no se modifican como efecto colateral; el RAG es de otro
  equipo (cliente, sin editarlo).
- Dinero con `BigDecimal`/`NUMERIC`, cadena decimal en el wire, nunca `double`. Tablas y columnas en
  inglés y snake_case. Errores `ProblemDetail` con `type` `urn:tpi:llm:problem:<slug>` y extensión
  `error`. `traceparent` y `X-Request-Id` en todo.
- Skills del repo: `project-gitflow-guard` antes de git, `project-quality-gate` antes de declarar algo
  listo, `/revisar-pr` antes de abrir cada PR.
- Si falta un dato o algo contradice el repo, frená y preguntá; no improvises.

## Objetivo
Implementar la **Fase 1 (informativa)** del consumo y costo de IA: medir cada llamada con dominio, curso
y usuario, mostrarlo, y que el profesor reparta dinero en USD con decimales entre sus alumnos. **No se
corta nada** (eso es la Fase 2, de otra persona, y va después). Cursos sin IA fuera por defecto
(`include_non_ai=false`); el consumo sin curso se ve como `PLATFORM`.

## Estado de partida
- Hoy el consumo es un **mock en memoria**: `GatewayUsageLog` (últimas 500 llamadas) y `GatewayBudget`
  (topes fijos) en `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/application/service/gateway/`.
  `ModelFunction` solo tiene TUTOR, EVALUATOR, MODERATOR, GENERATOR y EMBEDDING: el "dominio" es una
  dimensión nueva (propuesta: tutor, agent, personalized_challenge, evaluator, rag, moderation,
  generator, open_answer_grader, platform; a confirmar en A1).
- `CourseMembershipPort` valida docente/alumno contra Courses. `ai_enabled` de Courses (HU ref 7692) aún
  no tiene lector.
- El contrato propuesto para las pantallas y 22 ejemplos JSON están en
  `docs/contracts/equipos/tema-12-consumo-ia-pantallas.md` y `docs/contracts/examples/consumo-ia/`
  (PR de admin delegado; usalos desde `develop` cuando esté mergeado).
- Backlog en Taiga, proyecto 1804026, épica 346 (id 367567) y 170 (id 367417): G 7806, A 7813, B 7826,
  C 7888, D 7816, E 7837, F 7859, H 7815, I 7848, J 7814, N 7847, T1 7817, T2 7827, T3 7849, T4 7858,
  T5 7884, T6 7891, T7 7898. Cada HU tiene sus tareas SMART con horas y "Depende de". Las herramientas de
  Taiga son deferred (ToolSearch); `epics_related_userstories_add` falla, no lo uses.

## Orden (un PR a `develop` por etapa)
0. Decisiones: A1, J1, G4 (con producto, responsable de datos y quien administra el Gateway).
1. HU N: migración N1 **(pedir aprobación)**, persistir sin prompts, campos opcionales, precios con
   decimales, reconstruir contadores, pruebas, docs.
2. T1 a T7: cada función informa dominio, curso y usuario (T4 como propuesta al dueño del RAG).
3. A2/A3, B (migración B2), C, D. Endpoints nuevos: **proponer el cambio de OpenAPI y esperar el sí**.
4. J (migración J2) y luego E.
5. H demo HTML → I Angular → G5/G6.
6. F (opcional, AsyncAPI con aprobación).
7. Cierre: validar la Fase 1 y generar el prompt de traspaso a la Fase 2 (formato abajo).

## Cómo trabajar
- **No escribas código antes de mostrarme el plan de la etapa en curso** (tareas, dependencias,
  criterios de aceptación observables) y esperar mi sí.
- Una etapa = una rama `feature/...` + un PR en borrador hasta que el gate esté verde. Pegá en el cuerpo
  la evidencia real (comandos, resultado, cobertura) y lo que **no** pudiste verificar.
- El gate (`./mvnw clean verify`, ≈ 8 min, necesita Docker/Testcontainers) conviene correrlo en un
  worktree aislado. Si falla por entorno (memoria virtual agotada, error 1455, Docker colgado), no lo
  cuentes como defecto del código: reportalo y reintentá cuando se libere.
- Los verificadores y workers deben comparar texto real, no confiar en resúmenes.
- Cada etapa terminada: actualizá Taiga solo cuando el PR esté **mergeado** (Done).

## Al terminar la Fase 1
Generá el "Prompt de traspaso a la Fase 2" con **el estado real** (PR mergeados, tablas y versiones de
migración, nombres de clases y puertos, endpoints publicados, decisiones abiertas, qué no se hizo).
````

---

## Parte 3 — Plantilla del traspaso que debe generar el agente al terminar

El agente debe completar cada sección con datos reales (nada de "pendiente" sin motivo):

```
## Traspaso a la Fase 2 — consumo y costo de IA

1. PR mergeados: número, título y commit de cada etapa (0 a 6).
2. Base de datos: migraciones aplicadas (versión y archivo), tablas y columnas finales; próxima
   versión Flyway libre; retención acordada en A1.
3. Código disponible para la Fase 2 (nombres reales):
   - registro persistente de llamadas (puerto, adaptador, servicio de consulta);
   - contexto de invocación con dominio, curso y usuario, y lista cerrada de dominios;
   - bolsa del curso y saldo por alumno (puertos de lectura y de asignación);
   - filtro `include_non_ai` y cómo se resuelve `ai_enabled`;
   - tabla de precios y cálculo de costo con BigDecimal.
4. Endpoints publicados en el OpenAPI (con aprobación) y los que quedaron solo propuestos.
5. Funciones que ya atribuyen (T1 a T7) y cuáles quedaron pendientes o como propuesta.
6. Decisiones cerradas en A1/J1 y las que siguen abiertas (incluida la tabla K1: qué función
   descuenta del alumno y cuál del curso).
7. Evidencia: gate y cobertura de cada PR; lo que NO se verificó y por qué.
8. Estado de Taiga: HU en Done, HU abiertas, refs de la Fase 2 (K 7903, L1 7920, L2 7935, L3 7901,
   L4 7912, L5 7929, L6 7902, L7 7913, M 7930).
9. Lecciones del entorno (memoria, Docker, worktree del gate, trabajo sin commitear ajeno).
10. Primer paso recomendado para la HU K con datos reales: qué puerto leer, qué migración (si la hay)
    proponer, y qué pregunta cerrar con producto antes de escribir código.
```
