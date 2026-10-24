# SDD 08 — Correcciones del code review a la ingesta de repositorios (contrato v1.6.0)

> **Tipo:** Specification-Driven Development (SDD) — correcciones acotadas sobre trabajo ya implementado.
> **Objeto:** cerrar los hallazgos del review de los commits `09e97ff47..0cc14bd96` antes del PR.
> **Rama:** `feature/ep09-rag-repositorio-github` (ya contiene la implementación y el contrato v1.6.0).
> **Fecha:** 2026-10-24.
> **Estado:** propuesto. No crea migraciones, contratos nuevos ni dependencias.
> **Regla:** cada corrección es un commit chico y testeable; el push lo hace una persona.

---

## 1. Punto de partida

### 1.1. Hechos verificados

| Hecho | Evidencia |
|---|---|
| El contrato bilateral está en v1.6.0 y el principal en v9.13.0 | `docs/contracts/equipos/...material-ingestion.asyncapi.yaml`, `docs/contracts/llm-service.asyncapi.yaml` |
| `REPOSITORY` se ingesta con `commit_sha`, selección determinista y límites | `CourseMaterialListener`, `RepositoryMaterialExtractor`, `RepositoryFileSelector` |
| `unit`/`topic` se ignoran en la indexación | `RagMaterialIndexer` pasa `null` en `MaterialMetadata` |
| `main compile` pasa | `./mvnw -pl app -am compile` |
| El árbol de tests **no compila** por errores ajenos a este cambio | `OpenAiModelCatalogTest`, `GeminiModelDiscoveryTest`, `ProviderCredentialAdminServiceTest`, `FakeProviderAdapter`/`PracticalInferenceIT` |

### 1.2. Hallazgos a corregir

| ID | Severidad | Hallazgo | Ubicación |
|---|---|---|---|
| **R1** | Media | `enqueueFile` sigue escribiendo `unit`/`topic` en el job | `CourseMaterialListener.java:300-301` |
| **R2** | Media | El contrato no prohíbe `repository` en `FILE`, `LINK` ni `VIDEO` | bilateral `:225-238`; principal `:1070-1085` |
| **R3** | Media | Se perdió `llm.rag.repository.timeout`; el timeout quedó fijo en 30 s | `RepositoryProperties.java:16-23,45-49`; `application.yml` |
| **R4** | Baja | Comentarios y Javadoc desactualizados (v1.4.0, “LINK o VIDEO”) | `CourseMaterialListener.java:245,313` |
| **R5** | Baja | Un `LINK` a `raw.githubusercontent.com` no se rechaza | `CourseMaterialListener.java:475` |
| **R6** | Baja | La exclusión de `test`/`spec` aplica a todo el árbol, también a `docs/` | `RepositoryFileSelector.java:46-48,139` |
| **R7** | Baja | Descripciones de `size_bytes`/`media_type` omiten `REPOSITORY` | bilateral `:302,309`; principal `:1137` |
| **R8** | Baja | Faltan tests de mismatch de SHA, LINK de `githubusercontent` y `unit`/`topic` en `FILE` | `CourseMaterialListenerTest`, `RepositoryFileSelectorTest` |
| **R9** | Info | Sin coalescencia de versiones `n+1`/`n+2`; el indexer descarta la vieja, pero paga sus embeddings | `RagMaterialIndexer` |

### 1.3. Restricciones

1. **Sin DDL:** se usan las columnas de `V186` y las existentes. No se borran columnas.
2. **Sin cambio de canales, keys, envelope ni `failure_reason`.**
3. **Sin dependencias nuevas.**
4. **Compatibilidad hacia atrás:** `FILE`/`LINK`/`VIDEO` siguen validando; `unit`/`topic` siguen aceptándose.
5. **No se toca** el comportamiento de `LINK`/`VIDEO` más allá de rechazar hosts de GitHub.
6. **Gate bloqueado por baseline:** antes de `verify` hay que resolver o aislar los errores de
   compilación de tests ajenos (probablemente sincronizando con `origin/develop`). No se
   desactivan tests ni se bajan umbrales.

---

## 2. Criterios de aceptación

- **AC-1 (R1):** un `COURSE_MATERIAL_PUBLISHED` con `source_type=FILE` se encola con `unit` y `topic`
  en `null`; el payload puede traerlos y se ignoran sin error.
- **AC-2 (R2):** un `FILE`, `LINK` o `VIDEO` con `repository` **no valida** contra el schema; un
  `REPOSITORY` sin `repository` tampoco.
- **AC-3 (R3):** `llm.rag.repository.timeout` vuelve a configurar el timeout; su default es `30s` y
  un valor inválido o no positivo cae al default.
- **AC-4 (R4):** no quedan comentarios que digan “v1.4.0” ni “solo LINK o VIDEO” donde el método
  también maneja `REPOSITORY`.
- **AC-5 (R5):** un `LINK` con host `github.com`, `*.github.com` o `*.githubusercontent.com` termina
  en dead-letter con un motivo explícito; un `LINK` a otro host sigue funcionando.
- **AC-6 (R6):** `docs/test/guia.md` se indexa como Markdown; `src/test/java/A.java` se excluye
  cuando el código está habilitado. `node_modules`, `dist`, `build`, `target` y `vendor` se excluyen
  siempre.
- **AC-7 (R7):** las descripciones de `size_bytes` y `media_type` dicen “no aplica a LINK, VIDEO ni
  REPOSITORY”.
- **AC-8 (R8):** hay tests que fallan si se reintroduce cualquiera de R1, R2, R3, R5 o R6.
- **AC-9 (R9):** el costo de versiones encoladas queda documentado como riesgo aceptado en la
  operación, sin cambio de código.
- **AC-10 (negativo):** el cambio no crea migraciones, no modifica eventos de resultado y no viaja
  ningún token ni URL en logs.

---

## 3. Diseño de las correcciones

### 3.1. R1 — `unit`/`topic` en `FILE`

`CourseMaterialListener.enqueueFile`:

```java
// unit y topic se aceptan por compatibilidad pero no se aplican al RAG.
null,
null,
```

Sin cambios en `RagIngestionJob`, `RagDocumentRepository` ni en el contrato. `RagMaterialIndexer`
ya pasa `null` a `MaterialMetadata`.

### 3.2. R2 — prohibir `repository` fuera de `REPOSITORY`

En el contrato bilateral y en el principal:

1. Bloque `LINK`/`VIDEO` (`then.not.anyOf`): agregar `- required: [repository]`.
2. Bloque `FILE` (`then`): agregar

```yaml
not:
  anyOf:
    - required: [repository]
```

3. Bloque sin `source_type` (`not: { required: [source_type] }`): agregar el mismo `not`.

No se prohíbe `url` en `FILE` para no romper emisores existentes que la manden de más; solo se
prohíbe `repository`, que es el campo nuevo y ambiguo.

### 3.3. R3 — restaurar el timeout configurable

`RepositoryProperties`:

```java
@DefaultValue("false") boolean indexSourceCode,
@DefaultValue("30s") Duration timeout) {
```

`effectiveTimeout()`:

```java
return timeout == null || timeout.isNegative() || timeout.isZero()
    ? Duration.ofSeconds(DEFAULT_TIMEOUT_SECONDS) : timeout;
```

`application.yml`, bajo `llm.rag.repository`:

```yaml
timeout: ${LLM_RAG_REPOSITORY_TIMEOUT:30s}
```

Actualizar el constructor de `GitHubRepositoryExtractionAdapterTest` con `Duration.ofSeconds(5)`.
Agregar `RepositoryPropertiesTest` con default, override y valor inválido.

### 3.4. R4 — comentarios

- `enqueue` (línea ~245): “LINK, VIDEO y REPOSITORY están implementados desde v1.5.0/v1.6.0”.
- Javadoc de `enqueueExternal`: “LINK, VIDEO o REPOSITORY”.
- El comentario de `source_disabled` deja de decir “propuestos en v1.4.0”.

### 3.5. R5 — hosts de GitHub en `LINK`

Reemplazar `isGitHubUrl` por:

```java
private static boolean isGitHubUrl(String url) {
  try {
    String host = java.net.URI.create(url.trim()).getHost();
    if (host == null) {
      return false;
    }
    String lower = host.toLowerCase(Locale.ROOT);
    return lower.equals("github.com")
        || lower.endsWith(".github.com")
        || lower.endsWith(".githubusercontent.com");
  } catch (IllegalArgumentException invalid) {
    return false;
  }
}
```

Motivo en dead-letter: `COURSE_MATERIAL_PUBLISHED con url de LINK de GitHub; usar source_type REPOSITORY`.

### 3.6. R6 — exclusión de tests solo para código

Separar conjuntos en `RepositoryFileSelector`:

```java
private static final Set<String> ALWAYS_EXCLUDED_DIRECTORIES = Set.of(
    ".git", "node_modules", "dist", "build", "target", "vendor");

private static final Set<String> CODE_TEST_DIRECTORIES = Set.of(
    "test", "tests", "__tests__", "spec");
```

Regla: `CODE_TEST_DIRECTORIES` se aplica **solo** si `path.startsWith("src/")`. En el resto del
árbol, `test`/`spec` son nombres válidos. `ALWAYS_EXCLUDED_DIRECTORIES` se aplica siempre.

### 3.7. R7 — descripciones del contrato

`size_bytes`: “Solo FILE. Tope efectivo 20 MB; no aplica a LINK, VIDEO ni REPOSITORY.”
`media_type`: “LINK, VIDEO y REPOSITORY no declaran `media_type`.”

### 3.8. R8 — tests

| Test | Caso |
|---|---|
| `CourseMaterialListenerTest` | `FILE` con `unit`/`topic` en el payload → `Source.unit()` y `topic()` nulos |
| `CourseMaterialListenerTest` | `REPOSITORY` con `commit_sha` distinto del SHA de la URL → dead-letter |
| `CourseMaterialListenerTest` | `LINK` con `raw.githubusercontent.com` → dead-letter |
| `RepositoryFileSelectorTest` | `docs/test/guia.md` se selecciona; `src/test/java/A.java` se excluye con código habilitado |
| `RepositoryPropertiesTest` | timeout default `30s`, override y valor inválido |
| `MaterialIngestionContractConformanceTest` | `repository` prohibido en `FILE`/`LINK`/`VIDEO` (leer el `not` del schema) |

### 3.9. R9 — riesgo documentado

Agregar una nota en `docs/03-capacidades-de-ia/rag-e-ingesta/03-operacion-y-contrato-de-ingesta.md`:
“Un refresh doble de Cursos encola dos versiones; el indexer descarta la vieja por la guarda de
versión activa, pero sus embeddings ya se pagaron. Se acepta en el MVP y se medirá si el refresh se
usa con frecuencia.”

---

## 4. Unidades de trabajo

| ID | Unidad | Archivos | Dep. | Prueba | h |
|---|---|---|---|---|---:|
| **U01** | `unit`/`topic` nulos en `FILE` | `CourseMaterialListener` | — | listener | 1 |
| **U02** | Prohibir `repository` fuera de `REPOSITORY` | ambos AsyncAPI | — | conformidad | 1 |
| **U03** | Restaurar timeout configurable | `RepositoryProperties`, `application.yml`, test | — | properties + adapter | 1 |
| **U04** | Hosts de GitHub en `LINK` | `CourseMaterialListener` | — | listener | 0,5 |
| **U05** | Exclusión de tests solo en `src/` | `RepositoryFileSelector` | — | selector | 1 |
| **U06** | Comentarios y descripciones | listener + contratos | U02 | revisión | 0,5 |
| **U07** | Tests de regresión y docs del riesgo | tests + operación | U01–U06 | focalizados | 2 |
| **Total** | | | | | **7** |

## 5. DAG y secuencia

```
U02 ─┬─> U06
     ├─> U07
U01 ─┤
U03 ─┤
U04 ─┤
U05 ─┘
```

**PR sugerido (uno solo, `fix/` o la misma rama):**

1. `fix(rag): deja de poblar unit/topic en FILE` → U01.
2. `fix(contracts): prohíbe repository fuera de REPOSITORY` → U02, U06, U07 (conformidad).
3. `fix(rag): restaura el timeout configurable de GitHub` → U03.
4. `fix(rag): rechaza hosts de GitHub en LINK` → U04, U07 (listener).
5. `fix(rag): limita la exclusión de tests a src` → U05, U07 (selector).
6. `docs(rag): documenta el costo de refrescos encolados` → U07.

Si se prefiere un único commit: `fix(rag): cierra los hallazgos del review de repositorios`.

## 6. Trazabilidad review ↔ AC ↔ unidad ↔ prueba

| Hallazgo | AC | Unidad | Prueba |
|---|---|---|---|
| R1 | AC-1 | U01 | `CourseMaterialListenerTest` |
| R2 | AC-2 | U02 | `MaterialIngestionContractConformanceTest` |
| R3 | AC-3 | U03 | `RepositoryPropertiesTest`, adapter |
| R4 | AC-4 | U06 | revisión |
| R5 | AC-5 | U04 | `CourseMaterialListenerTest` |
| R6 | AC-6 | U05 | `RepositoryFileSelectorTest` |
| R7 | AC-7 | U06 | conformidad / revisión |
| R8 | AC-8 | U07 | todas las anteriores |
| R9 | AC-9 | U07 | doc |

## 7. Riesgos y decisiones

1. **Baseline de tests roto:** no es de este cambio, pero bloquea el gate. Antes de `verify`, sincronizar
   con `origin/develop` o aislar el módulo de proveedores. No se tocan tests ajenos.
2. **`repository` en `FILE`:** prohibirlo es un cambio restrictivo del schema. Un emisor que hoy mande
   `repository` de más empezaría a fallar; hoy no existe ninguno (el origen es nuevo y el flag está en
   `false`), por lo que el riesgo es nulo.
3. **Timeout:** restaurar el componente del record cambia el orden de los componentes; Spring bindea
   por nombre y el único constructor de test se actualiza.
4. **Exclusión de `test`:** la regla `src/` deja `docs/test` indexable y mantiene `src/test` fuera.
   Si un repo de código no usa `src/`, sus tests podrían indexarse; se acepta en el MVP y se ve en el
   manifiesto.
5. **Coalescencia:** no se implementa. Se documenta y se mide.

## 8. Verificación y Definition of Done

```bash
git diff --check
./mvnw -pl app -am compile
./mvnw -pl app test -Dtest=CourseMaterialListenerTest
./mvnw -pl app test -Dtest=RepositoryFileSelectorTest
./mvnw -pl app test -Dtest=RepositoryPropertiesTest
./mvnw -pl app test -Dtest=MaterialIngestionContractConformanceTest
./mvnw verify
./mvnw jacoco:report
```

- [ ] Los 6 tests focalizados pasan.
- [ ] `main compile` y `test-compile` verdes (el baseline ajeno resuelto).
- [ ] Cobertura ≥ 90 % y Checkstyle/PMD sin cambios de reglas.
- [ ] `git diff --check` limpio.
- [ ] Contratos parsean y el test de conformidad los lee.
- [ ] Sin migraciones ni dependencias nuevas.
- [ ] Sin `git push` (lo hace una persona).

## 9. Fuera de alcance

- Implementar coalescencia de versiones.
- Indexar imágenes/OCR dentro de repositorios.
- Reingesta incremental por `blob sha`.
- Repositorios privados.
- Cambios en `failure_reason`, canales, keys o envelope.
