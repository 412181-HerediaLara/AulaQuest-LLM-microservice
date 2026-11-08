# Matriz de precios y bindings de TUTOR

Inventario histórico del 03/11: no copiar sus UUID, huellas ni estados como configuración actual. La [preparación de Créditos V1](cierre-creditos-v1.md) aplica `MODEL_CONTEXT` a Groq GPT-OSS y exige revalidar la cadena efectiva antes de activar ENFORCE.

## Evidencia y alcance

Inventario SSH de solo lectura: 2026-11-03T21:56:01Z (18:56:01 Argentina), contrastes posteriores en la misma sesión. Imagen real ghcr.io/2026-p4-be/tpi-llm:develop-bb6c0db, ID sha256:dec6fc4b34268eebcc32baf352c269ea1530fd3c445987c6d60999ce8ff7e061. JAR SHA-256 aaa9194ce4116a4681163feefa3b14069ec03056ae08248c16175b9db4cc7c28. Fuentes del servidor: build-bb6c0db/app/src/main. El baseline anterior fix-280a939 ya no representa el servidor.

Consultas SELECT con default_transaction_read_only=on, únicamente esquema llm, vía docker compose -p llm-service -f compose.server.yaml. No se imprimieron ni persistieron mapas de configuración, endpoints privados, propietarios, claves ni .env. No se llamó a proveedores. No se modificó el servidor. Este documento y los dos adjuntos son propuestas locales, no configuración operativa.

Funciones globales tutor/moderator/embedding: enabled=true. Overrides de curso para esas funciones: 0. Activaciones personales habilitadas para esas funciones: 0. Existen 3 credenciales USER activas, pero sin activación en este flujo: no son candidatos actuales y no se exponen sus identidades. La selección personal requiere activación explícita; una alta futura obliga a repetir el inventario. No hay candidatos COURSE actuales. GLOBAL significa institucional reutilizable, no saldo ni garantía de que distintas keys tengan facturación independiente.

## Matriz de candidatos actuales

| Etapa / origen / prioridad | Adapter / proveedor real | Modelo | deployment_id | credential_id | Alcance y estados | Elegibilidad económica actual |
|---|---|---|---|---|---|---|
| tutor BACKUP p1 | openai-compatible / GROQ | openai/gpt-oss-120b | 11ccfc6a-fc05-4c31-b3fc-49d02e0bc75f | 4d7e25d9-3d79-4194-a082-72eac3381458 | GLOBAL, ACTIVE, ENABLED | Bloqueado: sin fila/precio aprobado, sin binding y sin certificación de cota |
| tutor BACKUP p2 | openai-compatible / GROQ | openai/gpt-oss-120b | a8adb41b-1427-4fba-91db-f822e9c8d34a | 073d9bf2-cd3a-4f07-99a8-8981f968a4e6 | GLOBAL, ACTIVE, ENABLED | Bloqueado: sin fila/precio aprobado, sin binding y sin certificación de cota |
| embedding GLOBAL p0 | onnx-local / LOCAL_OR_OTHER_UNVERIFIED | multilingual-e5-base | dc7441b0-bee4-4ce7-ba12-f305aa097899 | b80a3386-6f4a-4c66-aed3-0fdf34c85987 | GLOBAL, ACTIVE, ENABLED | Excepción local no facturable; no fila/binding externo |
| moderator GLOBAL p0 | openai-compatible / GROQ | openai/gpt-oss-20b | 973dbe03-3ce4-4f3a-9dfd-42c258dad6cd | 30dad84e-7492-4d8c-9464-46225bc079f5 | GLOBAL, ACTIVE, ENABLED | Bloqueado: sin fila/precio aprobado, sin binding y sin certificación de cota |
| tutor GLOBAL p0 | openai-compatible / GROQ | openai/gpt-oss-120b | 5bb9f6f1-7f04-4278-aead-805cd9114fee | a6d76268-c259-4d98-a575-1f2a66a50adf | GLOBAL, ACTIVE, ENABLED | Bloqueado: sin fila/precio aprobado, sin binding y sin certificación de cota |

TUTOR tiene tres candidatos del mismo proveedor real Groq y el mismo modelo. No son diversidad de proveedor: una caída o cuota compartida puede afectar a los tres. La cadena persistida no garantiza despacho: selección viva, breakers, deadline y política de categorías determinan si se alcanza cada respaldo. Los tres requieren cobertura de precio/binding para no dejar un fallback sin cotización. enabled-functions=TUTOR no exime MODERATOR ni embedding del mismo turno: TutorEconomicGate abre el scope de solicitud completo.

El clasificador MODERATOR está habilitado por default del application.yml, sin override de entorno; invoca invokeDecision. No confundirlo con social_moderation ni agregar su modelo safeguard a esta matriz. Retrieval está habilitado y ONNX local está activo. No se incluyen generador, evaluador, agentes ni chat RAG independiente; multidomain continúa vacío. Para cambios futuros de cohorte o activaciones personales, esta matriz debe regenerarse.

## Huellas canónicas

| deployment_id | configuration_sha256 |
|---|---|
| 11ccfc6a-fc05-4c31-b3fc-49d02e0bc75f | 13c308d3be4266b2febbdb819e827ac7c51ed4fcd17bf14d9eabf6be5a7e6c2b |
| a8adb41b-1427-4fba-91db-f822e9c8d34a | 13c308d3be4266b2febbdb819e827ac7c51ed4fcd17bf14d9eabf6be5a7e6c2b |
| dc7441b0-bee4-4ce7-ba12-f305aa097899 | e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855 |
| 973dbe03-3ce4-4f3a-9dfd-42c258dad6cd | 13c308d3be4266b2febbdb819e827ac7c51ed4fcd17bf14d9eabf6be5a7e6c2b |
| 5bb9f6f1-7f04-4278-aead-805cd9114fee | 13c308d3be4266b2febbdb819e827ac7c51ed4fcd17bf14d9eabf6be5a7e6c2b |

Se aplicó exactamente la serialización de ProviderCostQuotes.configurationFingerprint: orden TreeMap, longitud Java UTF-16 de claves y valores, marcador -1: para null, concatenación sin ambigüedad, SHA-256 UTF-8. El cálculo se ejecutó en memoria del servidor mediante una reproducción del algoritmo (no una invocación directa al método Java); no hash del JSON, del secreto ni de .env. Código de referencia: application/service/gateway/economy/ProviderCostQuotes.java, método configurationFingerprint. Las cuatro credenciales Groq tienen igual huella porque comparten configuración pública; eso no implica misma API key. La huella local corresponde al mapa vacío. Revalidar huellas después de cualquier cambio de configuración y antes de aplicar.

## Tarifas oficiales y filas propuestas

Consulta de fuentes primarias: 2026-11-03. Moneda USD. Tarifas públicas estándar por un millón de tokens:

| Modelo / candidatos | Input normal | Output | USD/1000 input | USD/1000 output | Clasificación |
|---|---:|---:|---:|---:|---|
| gpt-oss-120b: principal y dos respaldos | 0.15 | 0.60 | 0.00015000 | 0.00060000 | Tarifa pública verificada; aplicación a la cuenta pendiente |
| gpt-oss-20b: clasificador | 0.075 | 0.30 | 0.00007500 | 0.00030000 | Tarifa pública verificada; aplicación a la cuenta pendiente |
| multilingual-e5-base: embedding ONNX | No aplica | No aplica | No crear fila | No crear fila | No facturable local por excepción explícita de G03; no tarifa gratuita de Groq |

Fuentes: [Groq GPT-OSS 120B](https://console.groq.com/docs/model/openai/gpt-oss-120b) y [Groq GPT-OSS 20B](https://console.groq.com/docs/model/openai/gpt-oss-20b). No se conoce desde la BD si las cuentas tienen condiciones comerciales, free tier, caché, tier flex/batch o descuentos. Ninguna key se clasifica como gratuita por su nombre o disponibilidad. Fecha de observación no equivale a fecha contractual de vigencia.

Ambas páginas publican una categoría cached input inferior y separada. ai_model_price guarda una tarifa plana de input/output por provider/model, y el ledger actual calcula con esos dos valores: no representa por separado caché ni tier/cuenta. Aplicar tarifa estándar a todos los tokens necesita aprobación explícita de esa política; no se presenta como costo exacto de factura cuando existan descuentos. Si distintas credenciales necesitan precios diferentes para igual provider/model, el catálogo actual no los distingue. No resolverlo inventando un model/provider ni usando un precio cero.

Catálogo actual: 0 filas. Propuesta: crear dos filas, una por provider/model, compartidas por los candidatos correspondientes. [catalogo-propuesto.json](catalogo-propuesto.json) tiene valores exactos y UUID reservados localmente para revisión; NO existen aún en BD. effective_from queda null porque requiere un instante aprobado, no una fecha retroactiva arbitraria. No se ejecutó SQL de escritura en el servidor compartido. El preparador offline de [OPERATIONS.md](../../../labs/credits/OPERATIONS.md) valida y genera una propuesta de transacción; no la ejecuta ni acredita autorización. La carga real queda fuera del tooling de esta PR, a cargo del propietario de datos/Operaciones mediante su procedimiento aprobado. Las pruebas SQL usan solo PostgreSQL efímero.

- 120B: id 42006824-ee2a-4ffe-a8d8-4d3fb47260b8; price_source ai_model_price:42006824-ee2a-4ffe-a8d8-4d3fb47260b8.
- 20B: id 6e1ae4fa-c987-4b3d-bed1-91ff3b261f53; price_source ai_model_price:6e1ae4fa-c987-4b3d-bed1-91ff3b261f53.

AiModelPriceRepository elige la fila más reciente con effective_from <= instante de cotización. Después de una eventual carga autorizada hay que consultar y confirmar UUID, precios, vigencia y unicidad de selección. Si el mecanismo autorizado genera otros UUID, reemplazar price-source en los bindings. El binding se valida por igualdad con el snapshot seleccionado: no basta que apunte a una fila con precio equivalente.

## Límites reales y certificación pendiente

LangChain4jModelAdapter.DEFAULT_MAX_OUTPUT_TOKENS=512 para TUTOR y MODERATOR; el clasificador usa invokeDecision y el Tutor usa la cadena de candidatos. Es el máximo de salida del adapter en el recorrido examinado sin override; no confundir con el máximo de 65536 del modelo publicado por Groq. La configuración pública de las cuatro keys no aporta overrides maxTokens. Los bindings propuestos usan 512 y requieren contrastar cualquier ruta de decisión especializada/override antes de autorizar.

La entrada económica se cota en PhysicalProviderCall.chatBounds como bytes UTF-8 del prompt construido + 128 de framing. No es una tokenización exacta. Falta una cota superior certificada del prompt completo que incluya sistema, historial, mensaje, material recuperado y serialización de cada etapa. Los timeouts (Tutor 6000 ms, clasificador 1500 ms, retrieval 1500 ms) no limitan tokens ni certifican ese sobre. No se usa 131072 como max-input-tokens: es la ventana anunciada del modelo, no prueba de límite en bytes del payload G03.

Las capabilities de los cuatro deployments Groq declaran context_window_tokens=131072 y tokenizer_id=jtokkit:cl100k_base, con snapshot deployment-capabilities/1. Esto NO acredita que GPT-OSS servido por Groq use ese tokenizer. El [tokenizer oficial publicado por OpenAI](https://huggingface.co/openai/gpt-oss-120b/raw/main/tokenizer_config.json) describe tokens especiales Harmony y una clase PreTrainedTokenizerFast; no certifica la cota bytes+128 del transporte Groq. Hace falta evidencia de byte-level BPE real, tratamiento de Unicode/tokens especiales y overhead fijo de la serialización. Una firma de capabilities no demuestra esas propiedades.

BYTE_BPE es el único token-bound aceptado por IndividualBudgetSettings, pero escribir ese string no certifica la hipótesis. Los cuatro bindings quedan bloqueados hasta resolverla; no se inventa max-input-tokens. Para embedding local el método stageMaximum reconoce costo cero solo si ProviderAvailabilityPort confirma modelo local no facturable y credencial/deployment coinciden; no necesita un binding externo con precio cero. El código instalado de ONNX y su configuración habilitada sustentan la excepción estática; no se invocó embedding como prueba en esta sesión.

## Propuesta de bindings

[bindings-propuestos.yaml](bindings-propuestos.yaml) contiene cuatro entradas con deployment, credencial, huella y price-source exactos propuestos. Los dos campos pendientes son intencionalmente inválidos para que el archivo no pueda habilitar ENFORCE por accidente. No es un archivo listo para importar. ONNX se omite por su excepción local. No se cambian modelos, keys ni funciones.

La cotización facturable actual acepta openai-compatible y revalida credencial efectiva, provider/model, huella, fuente de precio, cotas reales y límites enviados. Los cuatro Groq cumplen el tipo de adapter y estados persistidos; ninguno es elegible para admisión económica completa hoy por catálogo/bindings/certificación pendientes. Las credenciales ACTIVE no prueban saldo, permisos de modelo ni disponibilidad remota: no se hizo test de conexión ni inferencia.

## Datos que no se pueden completar automáticamente con esta lectura

1. Modalidad comercial y precio realmente aplicable a cada cuenta Groq, tratamiento de caché/reasoning, descuentos y aprobación financiera. Necesita confirmación del dueño de las cuentas; no acceso a sus secretos.
2. Fecha efectiva aprobada de las filas y política de valuación económica frente a factura: catálogo no modela tarifas por credencial ni caché. Valores públicos propuestos no son aprobación de gasto.
3. Certificación del tokenizer y framing de Groq y cota completa por etapa. Es trabajo técnico de G03 con evidencia del proveedor; no se transfiere como un dato que frontend deba inventar.
4. Cohorte exclusiva, asignación inicial respaldada, corte prospectivo y referencia de aprobación. No son propiedades inferibles de la lista de deployments.
5. Disponibilidad remota, gasto autorizado y consumo/token usage reportado: requieren prueba explícitamente aprobada o confirmación documental, no llamadas pagas en esta tarea.

## Checklist exacto previo a ENFORCE

- [x] Identificar imagen/JAR actuales y las cinco relaciones de deployment/credencial.
- [x] Identificar principal, dos backups, MODERATOR, embedding local y ausencia de activaciones personales/overrides.
- [x] Calcular huellas canónicas sin exponer configuración; obtener precios públicos y conversión exacta USD/1000.
- [ ] Confirmar política comercial/aplicabilidad por cuenta y resolver input cached con la capacidad real del catálogo.
- [ ] Certificar BYTE_BPE y framing; fijar max-input-tokens por cada etapa y confirmar salida 512 sin overrides.
- [ ] Aprobar UUID/precios/effective_from y mecanismo autorizado de carga; verificar filas mediante SELECT antes de referenciarlas.
- [ ] Reemplazar placeholders y comprobar cuatro bindings exactos; no agregar tarifa de ONNX.
- [ ] Revalidar lista de candidatos, activaciones personales, huellas, estados y selección de snapshot justo antes de aplicar.
- [ ] Revisar montaje externo de configuración con import obligatorio y sin exponer secretos; validar Compose y precondiciones Java en laboratorio.
- [ ] Aprobar C única, importe inicial, corte UTC no retroactivo y referencia estable; funds >= mínimo + sobre de todas las etapas.
- [ ] Aprobar en conjunto observation/charging/protection/recovery=true y functions=TUTOR; preservar multidomain vacío, B8/v2 apagados y sin TRACKING/MANAGED.
- [ ] Aprobar diff y ventana de recreación solo llm-service, misma imagen; rollback OFF/charging=false con recuperación/protección preservadas si hay incertidumbre.

No se ejecutó ningún punto de escritura. Estos datos permiten aprobar un paquete concreto después de resolver las cotas y la política de precios; todavía no justifican activar ENFORCE.

## Cierre técnico de la ampliación de #402

La discrepancia está confirmada: `o200k_harmony` de GPT-OSS usa los ranks de
`o200k_base`, no `cl100k_base`. La rama elimina la declaración de exactitud GPT-OSS
del estimador CL100K; conserva una estimación aproximada sin fingir implementar Harmony.
No reescribe capabilities persistidas ni modifica deployments: revalidarlas antes de activar.

[Certificación y política propuesta](tokenizacion-y-politica.md) detalla la composición
por etapa, los límites, usage y la evidencia pendiente del transporte Groq. El catálogo
se normaliza exactamente a seis decimales, sin redondear. La política estándar es una
propuesta de valoración interna conservadora, pendiente de aprobación, no una afirmación
de costo exacto de factura. El laboratorio no certifica el framing remoto.
