# Spec — Registro de modelos embedding-only (ONNX local)

> **Tipo:** especificación de implementación / remediación de review.
> **Objeto:** implementar el fix del PR #355 y cerrar los hallazgos del review sin cambiar
> contratos incompatibles ni agregar migraciones.
> **Servicio:** `llm-service` (Tema 07).
> **Rama de referencia:** `fix/onnx-embedding-kind` (base `origin/develop` `fee2f1010`).
> **PR de referencia:** [#355](https://github.com/2026-P4-BE/tpi-llm/pull/355).
> **Estado:** implementado en esta rama, con tests unitarios y un IT HTTP contra PostgreSQL.
> La verificación completa (`verify`, suite entera y cobertura de bundle) queda a cargo del autor.
> No crea tablas, columnas ni dependencias.
> **Regla:** ningún agente hace `git push`; el push y el merge los hace una persona.

---

## 1. Metadatos

| Campo | Valor |
|---|---|
| Tipo | Especificación de implementación (engineering spec) |
| Capacidad | RAG / embeddings en proceso |
| Épica / ADR | EP-09 · ADR-023 (ONNX local) · ADR-027 (proveedores y modelos) |
| Módulos afectados | `provider-spi`, `provider-onnx-local`, `app` |
| Migraciones Flyway | **Ninguna** |
| Cambios de esquema | **Ninguno** |
| Contratos | `docs/contracts/llm-service.openapi.yaml` solo descripción; sin cambio de schema |
| Dependencias nuevas | **Ninguna** |
| Cobertura exigida | ≥ 90 % (AGENTS.md §6.B) |

---

## 2. Contexto y problema

El tipo de un modelo (`chat`, `embedding`, `moderation`, `decision`) se resuelve en
`ProviderCredentialAdminService.kindOf(...)` → `ModelKinds.of(...)`. Sin `kind` explícito,
`ModelKinds` infiere `embedding` únicamente si el `modelId` contiene el substring `embed`
(`ModelKinds.namedEmbedding`).

El proveedor `onnx-local` publica el modelo `multilingual-e5-base`, que no contiene `embed` en su
nombre. Consecuencias:

1. `POST /admin/provider-credentials/{id}/models` sin `kind` lo registra como `chat`.
2. `PUT /model-assignments/embedding` luego falla con
   `422 LLM_DEPLOYMENT_KIND_MISMATCH` porque `DeploymentKindRule` exige `kind=embedding` para la
   función `EMBEDDING`.
3. `connection-test` tampoco lo ofrece como embedding, así que la pantalla no tiene forma de
   corregir el tipo desde el selector.

`LLM_ONNX_LOCAL_ENABLED=true` solo registra el adapter; no crea el modelo ni la asignación. El
modelo sigue siendo un registro manual del administrador.

El fix introduce una declaración explícita del proveedor: `embeddingOnly()`. Es más robusta que
depender del nombre del modelo y no obliga a mantener una lista de nombres especiales.

---

## 3. Alcance

### Incluye

1. Agregar `AiProviderAdapter.embeddingOnly()` con default `false`.
2. Declarar `embeddingOnly() == true` en `OnnxLocalProviderAdapter`.
3. Delegar el flag en `EndpointGuardedProviderAdapter`, porque `ProviderRegistry` envuelve todos los
   adapters con ese decorador.
4. Usar el flag en `ProviderCredentialAdminService`:
   - al registrar un modelo;
   - al probar la conexión / descubrir modelos.
5. Rechazar `kind != embedding` en un proveedor embedding-only con un error accionable.
6. Resolver el caso de un modelo ya registrado con otro `kind` para que el operador no reciba un
   éxito engañoso.
7. Tests unitarios de las tres capas: SPI/adapter, wrapper y servicio.
8. Actualizar la descripción del contrato OpenAPI que hoy dice que `kind` se infiere solo del nombre.
9. Documentar la operación de limpieza de un deployment viejo con `kind=chat`, si existiera.

### Fuera de alcance

- Crear el modelo o la asignación `embedding` en la base durante el arranque.
- Modificar `DeploymentKindRule`.
- Cambiar el esquema de `llm.model_deployments`, `llm.function_model_config` o Flyway.
- Cambiar el contrato AsyncAPI.
- Agregar un flag de runtime o un feature toggle nuevo para `embeddingOnly`.
- Cambiar el comportamiento de proveedores que ya declaran embeddings pero no son embedding-only
  (por ejemplo OpenAI-compatible).
- Corregir los warnings de javadoc preexistentes que no impiden generar la documentación.
- Tocar el frontend Angular: el contrato de `connection-test` ya devuelve `kind`.

---

## 4. Decisiones y supuestos

| # | Decisión |
|---|---|
| D1 | `embeddingOnly` es una propiedad estática del adapter, no de la credencial. ONNX local siempre vectoriza; no hay un modo “ONNX chat”. |
| D2 | El default del SPI es `false` para no romper adapters de terceros ni exigir cambios en OpenAI-compatible, Anthropic, Gemini o fake. |
| D3 | El flag debe delegarse en todos los decoradores. Hoy el único decorador que envuelve a todos es `EndpointGuardedProviderAdapter`; `LocalDemoOpenAiCompatibleAliasProviderAdapter` se audita pero no se modifica si su delegate sigue siendo OpenAI-compatible. |
| D4 | Si un modelo ya existe con el mismo `kind`, el registro sigue siendo idempotente y devuelve el existente (comportamiento actual). |
| D5 | Si un modelo ya existe con `kind` distinto, **no se muta en silencio**. Se rechaza con un error de validación accionable que indique que hay que quitarlo y volver a registrarlo. Esto evita cambiar un deployment que puede estar en uso. |
| D6 | `connection-test` debe devolver `embedding` para todos los modelos descubiertos por un proveedor embedding-only, sin importar el nombre. |
| D7 | No se agrega migración ni backfill: el estado actual del servidor de referencia no tiene modelos ONNX registrados. Si una base tiene un `chat` viejo, se corrige por la API. |
| D8 | El contrato OpenAPI cambia solo en texto descriptivo; los valores del enum `kind` no cambian. No se requiere bump mayor. |

---

## 5. Diseño

### 5.1. SPI: `AiProviderAdapter`

Archivo: `provider-spi/src/main/java/ar/edu/utn/frc/tup/piv/llm/provider/spi/AiProviderAdapter.java`

Agregar un método default después de `registersEmbeddings`:

```java
/**
 * Por defecto un proveedor sirve texto; el que solo vectoriza (p. ej. un
 * motor en proceso) lo declara para que sus modelos se registren como
 * embeddings aunque el nombre no lo diga (multilingual-e5-base).
 *
 * @return {@code true} si todos sus modelos son de embeddings
 */
default boolean embeddingOnly() {
  return false;
}
```

Requisitos:

- Debe ser `default` para compatibilidad binaria y para no obligar a cambiar implementaciones
  existentes.
- Debe tener javadoc completo, con `@return`.
- No debe agregarse a `ProviderCapabilities`: el flag describe el adapter completo, no una
  capacidad de invocación por modelo.

### 5.2. ONNX local

Archivo: `provider-onnx-local/src/main/java/ar/edu/utn/frc/tup/piv/llm/provider/onnx/OnnxLocalProviderAdapter.java`

```java
@Override
public boolean embeddingOnly() {
  return true;
}
```

No se modifica `discoverModels`, `invoke` ni `embed`. El adapter ya declara capacidades sin
generación de texto y ya devuelve el modelo configurado.

### 5.3. Wrapper de endpoint

Archivo: `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/adapter/out/ai/EndpointGuardedProviderAdapter.java`

```java
@Override
public boolean embeddingOnly() {
  return delegate.embeddingOnly();
}
```

Sin esto, `ProviderRegistry.required(...)` siempre devuelve el wrapper y el flag se pierde.

Auditoría adicional: revisar `LocalDemoOpenAiCompatibleAliasProviderAdapter`. Hoy delega en
`OpenAiCompatibleProviderAdapter`, cuyo default es `false`, así que no hay impacto actual. Si en el
futuro se usa con un delegate embedding-only, debe reenviar el flag.

### 5.4. Registro de modelos

Archivo: `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/application/service/ProviderCredentialAdminService.java`

Secuencia implementada de `registerModel`:

1. Cargar la credencial activa y normalizar `modelId`.
2. Resolver el adapter y `embeddingOnly`.
3. Resolver `resolvedKind`:
   - si `embeddingOnly` y `kind` es nulo o blank → `embedding`;
   - si hay `kind` explícito → respetarlo, normalizado por `ModelKinds.of`;
   - si no → inferir por nombre, como hoy.
4. Si `embeddingOnly` y `resolvedKind != embedding` → `ModelNotRegistrableException`
   (“El proveedor de «…» solo genera embeddings.”).
5. Cargar los modelos vivos (`admin.liveModels(id)`).
6. Si ya existe el mismo `modelId`:
   - si el `kind` existente coincide con `resolvedKind`, devolver el existente (idempotencia);
   - si no coincide, lanzar `ModelNotRegistrableException` con un mensaje del estilo
     “El modelo ya está registrado como chat; quitalo y volvé a registrarlo como embedding.”
     No modificar la fila.
7. Validar la allowlist (`allowlist.allowed(model)`).
8. Calcular `embedding`:
   - `true` si `resolvedKind == embedding` y (`embeddingOnly` o el nombre contiene `embed`).
9. Validar `adapter.registersEmbeddings(...)` o `adapter.isRegistrable(...)` según corresponda.
10. Validar el límite de 3 modelos activos.
11. Persistir con `admin.register(id, providerKey, model, resolvedKind)`.

Pseudocódigo de la parte nueva:

```java
var adapter = registry.required(current.providerKey());
boolean embeddingOnly = adapter.embeddingOnly();

String requestedKind = embeddingOnly && (kind == null || kind.isBlank())
    ? EMBEDDING
    : kind;
String resolvedKind = kindOf(model, requestedKind);

if (embeddingOnly && !EMBEDDING.equals(resolvedKind)) {
  throw new ModelNotRegistrableException(
      "El proveedor de «" + current.displayName() + "» solo genera embeddings.");
}

boolean embedding = EMBEDDING.equals(resolvedKind)
    && (embeddingOnly || ModelKinds.namedEmbedding(model));
```

La comprobación del modelo existente debe ocurrir **después** de resolver el kind efectivo o, como
mínimo, debe comparar el kind existente contra el kind que se está pidiendo. No debe devolver un
`chat` existente cuando el request pide `embedding`.

### 5.5. Probar conexión / descubrimiento

Archivo: el mismo servicio.

En `probe(...)`:

```java
boolean embeddingOnly = adapter.embeddingOnly();
return new ConnectionResult(latency, models.stream()
    .filter(m -> allowlist.allowed(m.modelId()))
    .map(m -> new DiscoveredModel(
        m.modelId(),
        m.displayName(),
        embeddingOnly ? EMBEDDING : kindOf(m.modelId(), null),
        RecommendedModels.functionsFor(m.modelId())))
    .toList());
```

Un proveedor embedding-only no necesita inferir ni validar el tipo por nombre: todo lo que
publica es embedding. Así “Probar conexión” no falla si el nombre del modelo coincide con un
clasificador de moderación o de decisión.

Esto hace que la pantalla de Proveedores ofrezca `multilingual-e5-base` como `embedding` y que el
selector de Embeddings lo muestre.

No se cambia `RecommendedModels`: el modelo ONNX no está en el mapa de recomendados y no debe
estarlo.

### 5.6. Contrato y documentación

Actualizar en `docs/contracts/llm-service.openapi.yaml` la descripción de
`ProviderModelRegistration.kind` (línea aproximada 7347):

Antes:

> Optional; inferred from the name when absent (contains "embed": embedding; a moderation
> classifier: moderation; typesafe/jev-*: decision)…

Después, agregar explícitamente:

> Optional; inferred from the name when absent. A provider that declares itself embedding-only
> (for example `onnx-local`) registers every model as `embedding` even when the name does not
> contain "embed"…

No cambiar el enum ni agregar campos.

Actualizar además la guía operativa del PR o el documento de proveedores con este procedimiento:

1. Si el proveedor ya tiene el modelo registrado como `chat`, quitarlo desde Proveedores.
2. Volver a registrarlo; el `kind` debe ser `embedding`.
3. Asignarlo a la función `embedding`.
4. Verificar que una ingesta de prueba deje `rag_chunks.embedding_model =
   onnx-local:multilingual-e5-base`.

### 5.7. Frontend / consumidores

No hay cambios de código en este repo. El contrato existente ya expone:

- `connection-test` → `models[].kind`;
- `POST /admin/provider-credentials/{id}/models` → `kind` opcional;
- `PUT /model-assignments/embedding` → solo acepta deployments `embedding`.

La UI debe usar el `kind` devuelto por `connection-test` o enviar `kind=embedding` explícito. Si la
UI sigue infiriendo el tipo por nombre, el registro de ONNX fallará o quedará inconsistente.

---

## 6. Criterios de aceptación

- **AC-1:** `OnnxLocalProviderAdapter.embeddingOnly()` devuelve `true`; los demás adapters heredan
  `false`.
- **AC-2:** `EndpointGuardedProviderAdapter.embeddingOnly()` devuelve exactamente lo que devuelve su
  delegate.
- **AC-3:** registrar `multilingual-e5-base` sin `kind` en `onnx-local` devuelve un modelo con
  `kind=embedding`.
- **AC-4:** registrar `multilingual-e5-base` con `kind=embedding` en `onnx-local` devuelve
  `kind=embedding`.
- **AC-5:** registrar un modelo con `kind=chat`, `moderation` o `decision` en un proveedor
  embedding-only responde error de validación y no llama a `admin.register`.
- **AC-6:** `connection-test` de un proveedor embedding-only devuelve `kind=embedding` para todos
  sus modelos, aunque el nombre no contenga `embed`.
- **AC-7:** si el modelo ya existe con el mismo `kind`, el endpoint sigue siendo idempotente.
- **AC-8:** si el modelo ya existe con otro `kind`, el endpoint no devuelve éxito silencioso; informa
  el conflicto y no modifica la fila.
- **AC-9:** el contrato OpenAPI describe el caso embedding-only y no cambia el enum `kind`.
- **AC-10:** el flujo HTTP completo (alta de credencial, `connection-test`, registro y asignación
  a `EMBEDDING`) funciona con un proveedor embedding-only. El IT usa un adapter sintético que
  replica la declaración de ONNX; una ingesta real con el motor cargado sigue sin cubrirse
  automáticamente y queda como verificación manual.
- **AC-11:** no se agregan migraciones, dependencias ni secretos.
- **AC-12:** Checkstyle, PMD y la cobertura ≥ 90 % siguen en verde.

---

## 7. Tests

### 7.1. Tests existentes a conservar

- `ProviderCredentialAdminServiceTest` (registro, allowlist, límite, prueba de conexión).
- `ProviderEndpointGuardTest` (delegación del wrapper).
- `OnnxLocalProviderAdapterTest` (modelo, prefijos, embeddings, errores).
- `DeploymentKindRuleTest` (la asignación embedding sigue rechazando `chat`).

### 7.2. Tests nuevos o ajustados

| Test | Caso | Debe fallar si… |
|---|---|---|
| `ProviderCredentialAdminServiceTest.anEmbeddingOnlyProviderRegistersItsModelAsEmbeddingEvenIfTheNameDoesNotSayIt` | sin `kind` y con `kind=embedding` | el servicio infiere `chat` o no persiste `embedding` |
| `ProviderCredentialAdminServiceTest.anEmbeddingOnlyProviderDoesNotRegisterAChatModel` | `kind=chat` | se permite el registro o se llama a `admin.register` |
| `ProviderCredentialAdminServiceTest.testingAnEmbeddingOnlyProviderOffersItsModelAsEmbedding` | `connection-test` | el modelo se ofrece como `chat` |
| `ProviderCredentialAdminServiceTest.anEmbeddingOnlyProviderRejectsAnExistingModelWithAnotherKind` **nuevo** | `liveModels` contiene el mismo `modelId` con `kind=chat` | el servicio devuelve 200 con `kind=chat` o muta la fila |
| `ProviderCredentialAdminServiceTest.anEmbeddingOnlyProviderReturnsTheExistingModelWhenTheKindMatches` | modelo existente con `kind=embedding` | el servicio vuelve a insertar o rechaza un re-registro válido |
| `ProviderCredentialAdminServiceTest.anyProviderRejectsAnExistingModelWithAnotherKind` | proveedor no embedding-only con un modelo existente de otro `kind` | el rechazo queda limitado a ONNX y el resto sigue devolviendo éxito engañoso |
| `ProviderEndpointGuardTest.theGuardKeepsTheEmbeddingOnlyDeclarationOfTheProvider` | wrapper | el flag se pierde |
| `OnnxLocalProviderAdapterTest.declaresItselfEmbeddingOnlySoItsModelIsNotTakenForChat` | adapter ONNX | el adapter no declara el flag |
| `EmbeddingOnlyProviderRegistrationIT` **nuevo (IT HTTP)** | credencial `onnx-local`, `connection-test`, registro sin `kind`, re-registro con el mismo `kind`, conflicto con un `chat` legado y `PUT /model-assignments/embedding` | el flujo HTTP no asigna el deployment o el conflicto responde 200 |

### 7.3. Cobertura

- Medir con `jacoco:report` sobre la suite completa.
- Objetivo: ≥ 90 % de instrucciones y líneas en las clases tocadas.
- No alcanza con la corrida focalizada: el reporte final del PR debe salir de la suite completa.

---

## 8. Datos, migraciones y operación

- **Sin Flyway.**
- **Sin backfill.** Un deployment `chat` existente se corrige por API:
  1. verificar que no esté asignado a ninguna función;
  2. `DELETE`/quitar el modelo desde Proveedores;
  3. volver a registrarlo como `embedding`;
  4. asignarlo a `EMBEDDING`.
- No borrar filas por SQL manual sin autorización explícita.
- No tocar la base de otros servicios.

---

## 9. Plan de tareas

| ID | Tarea | Depende |
|---|---|---|
| T1 | Agregar `embeddingOnly()` al SPI con javadoc | — |
| T2 | Implementarlo en `OnnxLocalProviderAdapter` | T1 |
| T3 | Delegarlo en `EndpointGuardedProviderAdapter` | T1 |
| T4 | Resolver `kind` y `embeddingOnly` en `ProviderCredentialAdminService` | T1, T2, T3 |
| T5 | Corregir el caso de modelo existente con `kind` distinto | T4 |
| T6 | Ajustar `probe` para `connection-test` | T4 |
| T7 | Agregar/ajustar tests unitarios | T1–T6 |
| T7b | Agregar el IT HTTP de registro y asignación con un proveedor embedding-only | T4, T7 |
| T8 | Actualizar OpenAPI y guía operativa | T4 |
| T9 | Correr gate de calidad y actualizar PR | T7, T7b, T8 |

---

## 10. Verificación y gate

Desde la raíz del repositorio:

```bash
git diff --check
./mvnw clean compile
./mvnw verify
./mvnw jacoco:report
```

Verificaciones adicionales recomendadas durante el desarrollo:

```bash
./mvnw -B -pl app,provider-onnx-local -am \
  -Dtest=ProviderCredentialAdminServiceTest,ProviderEndpointGuardTest,OnnxLocalProviderAdapterTest \
  -Dsurefire.failIfNoSpecifiedTests=false test

./mvnw -B -pl app,provider-spi,provider-onnx-local -am checkstyle:check
./mvnw -B -pl app,provider-spi,provider-onnx-local -am pmd:check
```

Javadoc:

```bash
./mvnw -B -pl app,provider-spi,provider-onnx-local -am -DskipTests javadoc:javadoc
```

`javadoc:javadoc` debe terminar en BUILD SUCCESS. Los warnings de javadoc preexistentes no
bloquean la generación, pero conviene reducirlos en una tarea aparte.

---

## 11. Rollback

El cambio es de código y no persiste datos nuevos:

1. Revertir el commit del PR.
2. Si se registró un modelo ONNX nuevo, quitarlo desde Proveedores si no está en uso.
3. Si se asignó a `embedding`, volver a la asignación anterior por la API.
4. No requiere rollback de base ni migración.

---

## 12. Riesgos y pendientes

| Riesgo | Mitigación |
|---|---|
| Un deployment viejo con `kind=chat` sigue existiendo | AC-8 + procedimiento de limpieza de §8 |
| La UI sigue infiriendo el tipo por nombre | Contrato y guía: usar `connection-test` o enviar `kind=embedding` |
| El flag se pierde en un decorador nuevo | Test de contrato para `EndpointGuardedProviderAdapter`; auditar alias |
| Javadoc global roto por deuda previa | Registro aparte; no bloquea el fix funcional |
| CI de naming falla sin logs | Rerun del check; la rama cumple el regex |
| Modelo en uso al intentar corregir el `kind` | No se muta el deployment; la API rechaza y el operador decide |
