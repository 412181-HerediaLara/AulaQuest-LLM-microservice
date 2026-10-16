# ADR-023 — Proveedor real de embeddings para el RAG (EP-09): ONNX local vs. Gemini por M1

- **Estado:** Aceptado (2026-10-01) para **desarrollo** — el responsable de LLM-EP09-H03 eligió la
  opción A y aprobó las dependencias nuevas en `pom.xml`; el adaptador quedó implementado.
  **Actualización (2026-10-13):** el equipo **adoptó la Opción A (ONNX local) como default** del RAG
  ([registro](../../registro/2026-10-13-onnx-default-embeddings.md)); la prueba de recursos en el pod
  (F. Soria) **queda pendiente de formalizar** (`Pendientes` #2). El
  [ADR-025](ADR-025-arquitectura-doble-implementacion-rag.md) (2026-10-08) **precisa este alcance**:
  originalmente dejó el proveedor `(a medir)`; **con la decisión del 2026-10-13 queda adoptada la
  Opción A (ONNX local)**. Sigue sin autorizar migraciones ni el `UPDATE` masivo de reindexado, que se
  piden aparte (AGENTS.md §3).
- **Fecha:** 2026-10-01
- **Origen:** tarea Taiga #3943 de la HU #3942 (LLM-EP09-H03, "Buscar en el material con embeddings
  reales a través del AI Gateway").
- **Relación con otros ADR:** precisa —no reemplaza— el
  [ADR-006 narrado](../02-decisiones-y-pendientes.md#adr-006--embeddings-locales-no-por-api)
  ("Embeddings locales, no por API"). Se apoya en ADR-004 (pgvector), ADR-005 (Java exclusivo),
  ADR-016 (langchain4j dentro de los adapters) y
  [ADR-003](ADR-003-estructura-multimodulo-y-variables-de-entorno.md) (módulos `provider-*`).
- **Numeración:** ID local de la carpeta `adr/`. Se toma 023 porque 001–022 ya están usados en el
  registro narrado de [`02-decisiones-y-pendientes.md`](../02-decisiones-y-pendientes.md) o en esta
  carpeta.

## Contexto

### Qué hay hoy en el código (verificado)

| Pieza | Qué hace hoy |
|---|---|
| [`EmbeddingPort`](../../../app/src/main/java/ar/edu/utn/frc/tup/piv/llm/domain/ai/EmbeddingPort.java) | Puerto de dominio: `embed`, `embedBatch`, `provider()`, `model()`. No distingue texto de consulta de texto de documento. |
| [`FakeEmbeddingAdapter`](../../../app/src/main/java/ar/edu/utn/frc/tup/piv/llm/adapter/out/ai/FakeEmbeddingAdapter.java) | **Única** implementación (`@Component`). SHA-256 del texto repetido hasta 768 dims y normalizado. Su Javadoc menciona como trabajo futuro "Google `text-embedding-004` u otro, vía langchain4j". |
| [`EmbeddingInvocationService`](../../../app/src/main/java/ar/edu/utn/frc/tup/piv/llm/application/service/EmbeddingInvocationService.java) | Resuelve `ModelFunction.EMBEDDING` en `function_model_config` → `model_deployment`, envuelve la llamada en `GatewayExecutor` (presupuesto, breaker, timeout, uso) y valida **768 dims** en `embed`. `embedBatch` **no** valida dimensión (validador vacío). |
| [`ModelFunction.EMBEDDING`](../../../app/src/main/java/ar/edu/utn/frc/tup/piv/llm/domain/ai/ModelFunction.java) | Quinta función de la tabla función→despliegue, agregada para EP-09. |
| [`V28__tutor_conversations_and_rag.sql`](../../../app/src/main/resources/db/migration/V28__tutor_conversations_and_rag.sql) | `rag_chunks.embedding vector(768)`, índice HNSW `vector_cosine_ops`. El comentario fija 768 = `text-embedding-004`. `rag_chunks` guarda `content` (texto del chunk) pero **no** guarda qué proveedor/modelo generó el vector. |
| `provider-spi` ([`AiProviderAdapter`](../../../provider-spi/src/main/java/ar/edu/utn/frc/tup/piv/llm/provider/spi/AiProviderAdapter.java)) | Contrato de proveedor: `descriptor`, `validate`, `discoverModels`, `invoke`, `stream`. **Solo texto**: no hay operación de embeddings ni flag de capacidad para ella en `ProviderCapabilities`. |
| [`provider-gemini`](../../../provider-gemini/src/main/java/ar/edu/utn/frc/tup/piv/llm/provider/gemini/GeminiProviderAdapter.java) | Usa `GoogleAiGeminiChatModel` de `langchain4j-google-ai-gemini` (BOM 1.20.0). El mismo artefacto ya trae `GoogleAiEmbeddingModel` con `outputDimensionality(Integer)` y `taskType(RETRIEVAL_QUERY / RETRIEVAL_DOCUMENT / …)` — verificado con `javap` sobre el jar 1.20.0 del repositorio Maven local. |
| [`Dockerfile`](../../../Dockerfile) | Runtime `eclipse-temurin:21-jre` (Ubuntu, glibc) + `wget`. **No es distroless** hoy; el criterio "imagen distroless" del pedido se evalúa como restricción futura (ver §Criterios). |

**Hueco común a ambas opciones (verificado):** `EmbeddingInvocationService` resuelve proveedor y
modelo del despliegue asignado, pero siempre llama al único bean `EmbeddingPort` (el fake). La
asignación de `function_model_config` para `embedding` hoy solo alimenta métricas y presupuesto: no
elige el adaptador. Cualquier proveedor real necesita un `EmbeddingPort` que despache por el
proveedor del despliegue, igual que `ProviderInvocationGateway` + `ProviderRegistry` hacen para texto.

### La contradicción documental a resolver

| Fuente | Qué dice |
|---|---|
| [ADR-006](../02-decisiones-y-pendientes.md#adr-006--embeddings-locales-no-por-api) (decisión tomada) | Embeddings **locales**, "modelo multilingüe corriendo en un contenedor propio"; motivo principal: no mandar el material del docente a un tercero (RF-NFR-09, RSK-01). |
| [Backlog S14](../../07-planificacion-y-trabajo-equipo/04-backlog-ejecutable.md) (línea "Embeddings/retrieval") | "ONNX local, top-k, umbral y filtro obligatorio de cohorte/material". |
| [04 — Funciones de IA §Embeddings](../../03-capacidades-de-ia/02-funciones-de-ia.md) | Compara local (BGE-m3, multilingual-e5) vs. Gemini vs. OpenAI; la ingesta usa "embeddings locales → pgvector". |
| [12 — Almacenamiento e ingesta §10](../../03-capacidades-de-ia/rag-e-ingesta/01-almacenamiento-e-ingesta.md#10-cuánto-cuesta-la-ingesta) | "Embeddings de 400 chunks · Local · USD 0". |
| [02 — Arquitectura y stack](../../02-arquitectura-y-plataforma/01-arquitectura-y-stack.md) | Embeddings en Java: "DJL · ONNX Runtime — funciona, incómodo"; "o directamente por API mientras el corpus sea chico". |
| `FakeEmbeddingAdapter` / V28 | Apuntan a Google `text-embedding-004` como referencia (heredado de la demo `demoLLMSpringAi`). |

La documentación de gobierno ya decidió "local"; el código heredó "Google" de la demo. Este ADR
compara las dos y fija cuál se implementa en LLM-EP09-H03.

## Opciones

- **A — ONNX local dentro del proceso `llm-service`.** Un modelo multilingüe de 768 dims exportado a
  ONNX corre con ONNX Runtime en la JVM, empaquetado como un módulo `provider-*` (p. ej.
  `provider-onnx-local`, nombre a confirmar) que implementa el SPI. Candidatos de 768 dims según sus
  model cards en Hugging Face: `intfloat/multilingual-e5-base` y
  `sentence-transformers/paraphrase-multilingual-mpnet-base-v2`. A diferencia del texto literal de
  ADR-006, **no** es un contenedor aparte (eso implicaría Python o un segundo servicio Java, ver
  ADR-005).
- **B — Gemini embeddings vía `provider-gemini` y el AI Gateway (M1).** `GeminiProviderAdapter`
  suma una operación de embeddings con `GoogleAiEmbeddingModel`; el material del docente y las
  preguntas del alumno viajan a la API de Google.

Descartadas sin análisis profundo: OpenAI `text-embedding-3-*` (mismo problema de privacidad que B,
sin ventaja sobre B y con otro proveedor más a declarar) y BGE-m3 (1024 dims según su model card:
obliga a migrar `vector(768)`).

## Comparación

| Criterio | A — ONNX local | B — Gemini por M1 |
|---|---|---|
| **Dimensión vs. `vector(768)`** | Compatible sin migrar si se elige un modelo nativo de 768 (e5-base, mpnet multilingüe). `multilingual-e5-small` (384) y BGE-m3 (1024) **no** sirven sin migración. | `text-embedding-004` es 768 nativo. `gemini-embedding-001` es 3072 por defecto y admite `outputDimensionality=768` (documentación de Google; el builder de langchain4j 1.20.0 expone el parámetro). Vigencia y fecha de retiro de `text-embedding-004` **(a confirmar)**. Con `vector_cosine_ops` la renormalización tras truncar no cambia el ranking del coseno. |
| **Costo por ingesta** | USD 0 marginal por llamada; el costo es CPU/RAM del pod durante la ingesta (a medir). Coincide con doc 12 §10. | Por token enviado según la tabla de precios vigente de Google **(a confirmar; no se fija cifra en este ADR)**. Estimación de volumen: `Σ tokens de chunks`, con la misma heurística de `GatewayUsageLog.estimateTokens` que ya usa el gateway. Existe free tier **(a confirmar condiciones y cuotas)**. |
| **Costo por consulta** | USD 0 marginal; una inferencia por pregunta del alumno. | Una llamada por pregunta (tokens de la pregunta); bajo en monto pero recurrente y sujeto a cuota/rate limit del proveedor **(a confirmar)**. |
| **Latencia** | Sin red; depende de CPU, largo del texto y tamaño de lote. **A medir** en el pod objetivo (no hay benchmark propio en el repo). | Ida y vuelta HTTPS a Google + cola del proveedor. **A medir.** Hoy el timeout configurado es `llm.rag.embedding-timeout-ms: 8000` para ambos caminos. |
| **Disponibilidad** | Sin dependencia externa en la ruta de la pregunta; el breaker del gateway casi nunca abriría por red. | La búsqueda RAG cae si Google no responde o se agota la cuota: el chat responde `UNAVAILABLE`. |
| **Privacidad (RF-NFR-09, RSK-01)** | El material del docente no sale del servicio. No agrega proveedores al Anexo A de los T&C. Es exactamente el motivo de ADR-006. | El material completo del docente (todos los chunks) y cada pregunta del alumno se envían a Google. **Hay que declararlo** en el Anexo A (E12-07) y revisar si los términos del tier usado permiten a Google usar los datos para mejorar productos **(a confirmar en los términos vigentes)**. Exige superseder ADR-006. |
| **Imagen del contenedor** | Crece por: (1) runtime ONNX con binarios nativos (`.so` para linux x64/aarch64, glibc), y (2) el archivo del modelo `.onnx` + tokenizer. Tamaños **a confirmar** midiendo la imagen. El runtime actual (`temurin:21-jre`, glibc) los soporta. Si la imagen migra a distroless, verificar que la base incluya `libstdc++` (variante `cc`) **(a confirmar)**. Más RAM residente por el modelo cargado (doc 04 estima ~2 GB para un contenedor local con BGE-m3; para e5-base en proceso **a medir**). | Sin cambio de tamaño ni binarios nativos: `langchain4j-google-ai-gemini` ya está en el classpath. |
| **Dependencias nuevas a aprobar (§3 "Consultar primero")** | Sí. Alternativas: `dev.langchain4j:langchain4j-embeddings` (+ el módulo del modelo, si existe uno de 768 dims multilingüe empaquetado — **a confirmar**; si no, carga de un `.onnx` propio) **o** `com.microsoft.onnxruntime:onnxruntime` + un tokenizer (p. ej. DJL `ai.djl.huggingface:tokenizers`). Más la decisión de cómo se distribuye el archivo del modelo (dentro del jar, capa de la imagen o volumen) y su licencia (MIT en las model cards de e5 y Apache-2.0 en mpnet — **a confirmar** al elegir). | Ninguna dependencia Maven nueva. Sí un cambio de contrato interno en `provider-spi`. |
| **Encaje con `function_model_config` / M1** | Un `model_deployment` del proveedor local asignado a `embedding`. El adapter local declara `credentialFields` vacíos; que el flujo de credenciales/despliegues (V26) acepte un proveedor sin secretos está **a confirmar** (`provider-fake` puede servir de precedente). Pasa igual por `GatewayExecutor`: presupuesto, breaker, uso y trazabilidad se conservan. `discoverModels` devuelve el modelo empaquetado. | Encaje directo: credencial Gemini ya existente → despliegue de un modelo de embeddings → asignación a `embedding`. `discoverModels` ya lista los modelos de la API (incluidos los de embeddings, sin filtrar por capacidad). |
| **Cambios de código comunes** | (1) `EmbeddingPort` enrutador por proveedor del despliegue; (2) operación de embeddings en el SPI (método `default` que lance `UNSUPPORTED` + flag de capacidad); (3) validar 768 dims también en `embedBatch`; (4) distinguir consulta vs. documento en el puerto (e5 requiere prefijos `query:` / `passage:` según su model card; Gemini usa `taskType`). Agregar un componente a `ProviderCapabilities` rompe en compilación a los cuatro `provider-*` — cambio interno, no de contrato público. | Mismo listado (1)–(4). |
| **Calidad de recuperación en español** | Sin medición propia. **A medir** contra el KPI de la épica (85 % de recuperación correcta, ver [README de EP-09](../../06-operacion-calidad-y-pruebas/04-estado-de-implementacion/ep-09/README.md) hueco 6). | Ídem: **a medir**. No se citan rankings públicos como evidencia porque no se verificaron para este corpus. |

## Decisión (recomendada)

**Opción A — ONNX local en proceso, con un modelo multilingüe nativo de 768 dims, publicado como un
módulo `provider-*` detrás del SPI y gobernado por M1.** Candidato principal:
`intfloat/multilingual-e5-base`; alternativa: `paraphrase-multilingual-mpnet-base-v2`. La elección
final entre ambos sale del spike de medición (ver Pendientes).

Por qué:

1. **Es lo que ya está decidido.** ADR-006 y el backlog S14 piden local/ONNX; B obligaría a
   superseder ADR-006 y a reabrir RF-NFR-09/RSK-01. Este ADR solo precisa la forma: en proceso, no
   contenedor aparte (ADR-005 descarta Python y un segundo servicio no se justifica a esta escala).
2. **Privacidad del material del docente** sin condiciones: nada sale del servicio y no hay que
   ampliar el Anexo A de los T&C.
3. **`vector(768)` se conserva** sin migración de tipo.
4. **Sin costo marginal ni dependencia externa** en la ruta de la pregunta del alumno.

**B queda como alternativa documentada**, con el mismo SPI: si el spike muestra calidad insuficiente
en español o un costo de imagen/RAM inaceptable, habilitar B es agregar la operación de embeddings
a `GeminiProviderAdapter` y cambiar la asignación de `embedding` — previa aprobación formal que
supersede ADR-006 y actualice el Anexo A.

## Consecuencias

**Positivas**

- El material del docente no sale de la infraestructura del Tema 07.
- El RAG deja de depender de red y cuota externa para cada pregunta.
- El enrutamiento por despliegue que hay que construir de todos modos deja B a un cambio de
  configuración de distancia, sin tocar `RagChatService` ni `RagIngestionService`.

**Negativas / costos**

- **Dependencias nuevas** (ONNX Runtime y tokenizer, o `langchain4j-embeddings`): requieren
  aprobación explícita antes de tocar `pom.xml`.
- **Imagen más grande y binarios nativos** (`.so` de ONNX Runtime) + archivo del modelo: hay que
  decidir cómo se versiona y distribuye el modelo, y controlar el arranque (carga del modelo) frente
  a las sondas de readiness.
- **Más RAM y CPU en el pod de `llm-service`**: la ingesta de un PDF grande compite con el tutor
  en el mismo proceso. Mitigación a evaluar: ingesta por cola interna (`SKIP LOCKED`) con
  concurrencia acotada.
- **Cambio de contrato interno en `provider-spi`** (operación de embeddings + capacidad), que toca a
  todos los módulos `provider-*`.
- **La calidad depende de un modelo base mediano**; sin medición no se puede afirmar el KPI de 85 %.

**Neutras**

- `function_model_config` y `ModelFunction.EMBEDDING` no cambian de forma: se agrega un proveedor
  y un despliegue más.
- La validación de 768 dims de `EmbeddingInvocationService` sigue siendo la red de seguridad contra
  un modelo mal configurado (y debe extenderse a `embedBatch`).

## Plan de reindexado de los chunks generados con el fake

Hechos que condicionan el plan (verificados en V28 y en el fake):

- Todos los vectores existentes en `rag_chunks.embedding` salieron de `FakeEmbeddingAdapter`
  (es la única implementación). **No son comparables** con vectores reales: mezclarlos degrada la
  búsqueda en silencio, sin errores.
- `rag_chunks.content` guarda el texto del chunk → **no hace falta volver a subir ni re-extraer
  PDFs**: reindexar es recalcular el vector desde `content`.
- No hay columna que diga qué modelo generó cada vector.
- El fake es determinístico → el rollback es recalcular con el fake.

Pasos:

1. **Inventario (solo lectura):** contar chunks y documentos activos por `course_cohort_id` en cada
   entorno. Si en un entorno solo hay datos de laboratorio, la alternativa más simple es borrar y
   re-subir esos documentos de prueba — **requiere autorización explícita** (es DML destructivo).
2. **Trazabilidad del modelo (requiere aprobación de migración, AGENTS.md §3 "Consultar primero"):**
   se propone una columna `embedding_model` (o `embedding_deployment_id`) en `rag_chunks` o
   `rag_documents` para que la búsqueda filtre por el modelo activo y la ingesta detecte vectores
   viejos. **No se crea en esta tarea.** Sin esa columna, el corte tiene que ser atómico (paso 4).
3. **Proceso de reindexado:** trabajo administrativo, idempotente y por lotes, particionado por
   `course_cohort_id`, que lee `content`, llama a `EmbeddingInvocationService.embedBatch` (pasa por
   M1: uso, presupuesto, breaker) y hace `UPDATE rag_chunks SET embedding = ?` por `id`. Corre por la
   cola interna (`SKIP LOCKED`), con `traceparent`/`X-Request-Id` propios del trabajo. El `UPDATE`
   masivo es DML y **se ejecuta solo con autorización explícita** por entorno.
4. **Corte:** con ingesta y chat RAG en mantenimiento (o con la columna del paso 2 filtrando), se
   asigna `embedding` al despliegue real, se reindexa todo, se verifica y recién ahí se reabre.
   Sin la columna no se permite un estado mixto fake/real.
5. **Índice HNSW:** pgvector mantiene el índice en cada `UPDATE`; evaluar si conviene `REINDEX`
   después del lote masivo **(a confirmar midiendo tiempos y tamaño)** — también requiere
   autorización.
6. **Verificación:** (a) ningún vector con dimensión ≠ 768 (ya lo valida el servicio); (b) conteo de
   chunks reindexados = inventario; (c) preguntas de control por curso con fuente/página esperada,
   para medir el KPI de recuperación; (d) aislamiento por cohorte sin cambios
   (`RagChatServiceTest.documentsFromAnotherCohortAreNeverAuthorized` + prueba de integración con
   pgvector real, hoy pendiente según el README de EP-09).
7. **Rollback:** reasignar `embedding` al despliegue fake y recalcular con el mismo proceso del
   paso 3 (el fake reproduce los vectores originales).

## Implementación (LLM-EP09-H03)

Lo que quedó en código, con lo verificado al implementar (reemplaza los "(a confirmar)" de arriba
que se pudieron medir):

| Pieza | Qué hace |
|---|---|
| `provider-spi`: `AiProviderAdapter.embed(...)` + `ProviderEmbeddingRequest`, `ProviderEmbeddings`, `EmbeddingInputType` | Operación de embeddings **opcional** (método `default` que lanza `UNSUPPORTED_OPERATION`): los cuatro proveedores existentes no cambian. No se tocó `ProviderCapabilities`. |
| Módulo nuevo `provider-onnx-local` (`OnnxLocalProviderAdapter`, `OnnxTextEmbedder`, `OnnxLocalAutoConfiguration`) | Clave `onnx-local`, sin campos de credencial. Prefijos `query:` / `passage:` (model card de e5). Solo se registra con `llm.provider.onnx-local.enabled=true` y carga el modelo **al arrancar**: si faltan los archivos el servicio no levanta (falla rápido, no en la primera pregunta). |
| `app`: `DeploymentEmbeddingAdapter` (`@Primary`) | `EmbeddingPort` de runtime: despacha al proveedor del despliegue asignado a `embedding` vía `ProviderInvocationGateway.embed`. El proveedor `fake` sigue resolviéndose con `FakeEmbeddingAdapter` (laboratorio y tests sin cambios). |
| `EmbeddingPort.embedQuery/embedDocuments` (métodos `default`) | El servicio pasa el despliegue resuelto; los adaptadores de un solo proveedor no cambian. |
| `EmbeddingInvocationService` | Usa esos métodos y ahora valida 768 dims **también en lote** (tolera vectores nulos o vacíos, como antes; rechaza los de otra dimensión). |
| `application.yml`, `.env.example`, ADR-003 §4 | Variables `LLM_ONNX_LOCAL_ENABLED`, `_MODEL_ID`, `_MODEL_PATH`, `_TOKENIZER_PATH`; precio `onnx-local: 0.0`. |

**Sin migraciones:** `provider_credentials` y `model_deployments` validan `provider_key` con la
regex `^[a-z][a-z0-9-]{1,63}$` (V26), que `onnx-local` cumple; el CHECK de `function_model_config`
ya admite `embedding` (V28). El alta de credencial sin secretos ya funcionaba (precedente:
`provider-fake`).

**Datos verificados:**

- Dependencias que trae `dev.langchain4j:langchain4j-embeddings:1.20.0-beta30` (versión del BOM
  1.20.0): `com.microsoft.onnxruntime:onnxruntime:1.20.0` (88,7 MB, binarios nativos para linux
  x64/aarch64, macOS y Windows), `ai.djl.huggingface:tokenizers:0.36.0` (17,8 MB, idem) y
  `ai.djl:api:0.36.0` (1 MB). ~108 MB de jars en total, medido en el repositorio Maven local.
- El BOM 1.20.0 **no** trae ningún modelo multilingüe de 768 dims empaquetado (solo
  `all-minilm-l6-v2`, `bge-small-en/zh` y `e5-small-v2`, todos de 384): el modelo se carga desde
  archivos.
- Archivos de `Xenova/multilingual-e5-base` (API de Hugging Face, `onnx/`): `model.onnx` fp32
  1.110.059.084 bytes, `model_quantized.onnx` int8 278.647.662 bytes, `tokenizer.json` 17.082.660
  bytes. Licencia MIT (`cardData` de `intfloat/multilingual-e5-base`). **No se versionan**: se
  montan como volumen de solo lectura y se apuntan con las variables de entorno.
- `OnnxEmbeddingModel` de langchain4j carga el modelo XLM-RoBERTa de e5 sin adaptaciones y devuelve
  768 dims; en `OnnxTextEmbedderRealModelTest` (modelo int8) la pregunta sobre árboles binarios
  queda más cerca del pasaje sobre árboles que del de fotosíntesis. Ese test se salta si no está
  `LLM_ONNX_LOCAL_MODEL_PATH`.
- Latencia: el test completo (carga del modelo + 2 llamadas) tardó ~5–6 s en un contenedor
  `temurin-21` sobre Apple Silicon. **No es un benchmark**: la latencia por consulta y por lote en
  el pod objetivo sigue a medir.

## Pendientes

1. Aprobación de este ADR (y, si se eligiera B, de un ADR que supersede ADR-006).
2. **Spike de medición** (sin mergear dependencias): tamaño de imagen y RAM con cada candidato,
   latencia por consulta y por lote en el pod objetivo, calidad de recuperación con un corpus real
   autorizado de la cátedra. Las cifras se registran en el README de EP-09 con su fuente.
   **2026-10-13:** la prueba de recursos en el pod (F. Soria) **ya se hizo pero no está documentada**;
   falta formalizarla en el README de EP-09 con su fuente.
3. ~~Aprobación de dependencias nuevas en `pom.xml`~~ (aprobado 2026-10-01). Falta decidir cómo se
   distribuye el archivo del modelo en cada entorno (volumen, imagen derivada o descarga en el deploy).
4. ~~Diseño del cambio en `provider-spi` y del `EmbeddingPort` enrutador~~ (implementado).
5. ~~Confirmar que el flujo de credenciales/despliegues admite un proveedor sin secretos~~ (sí).
6. Aprobación (o rechazo) de la migración de trazabilidad del modelo del paso 2.
7. Autorización por entorno para el `UPDATE` masivo de reindexado.

## Referencias

- [ADR-006 — Embeddings locales, no por API](../02-decisiones-y-pendientes.md#adr-006--embeddings-locales-no-por-api)
- [ADR-016 — langchain4j como cliente de LLM](../02-decisiones-y-pendientes.md#adr-016--langchain4j-como-cliente-de-llm-y-capa-de-salida-estructurada)
- [ADR-003 — Estructura multi-módulo y variables de entorno](ADR-003-estructura-multimodulo-y-variables-de-entorno.md)
- [04 — Funciones de IA §Embeddings](../../03-capacidades-de-ia/02-funciones-de-ia.md)
- [12 — Almacenamiento e ingesta](../../03-capacidades-de-ia/rag-e-ingesta/01-almacenamiento-e-ingesta.md)
- [Backlog ejecutable — S14](../../07-planificacion-y-trabajo-equipo/04-backlog-ejecutable.md)
- [Estado de EP-09](../../06-operacion-calidad-y-pruebas/04-estado-de-implementacion/ep-09/README.md)
- Model cards en Hugging Face: `intfloat/multilingual-e5-base`,
  `sentence-transformers/paraphrase-multilingual-mpnet-base-v2`, `BAAI/bge-m3` (dimensiones y licencias).
- Documentación de Google AI para Gemini embeddings (`text-embedding-004`, `gemini-embedding-001`,
  `outputDimensionality`, `taskType`) y su tabla de precios — consultar la versión vigente al aprobar.
