# GPT-OSS, cotas y política económica propuesta

Investigación del 2026-11-03 para la ampliación de #402. Código examinado: baseline
ac3b44d, servidor identificado por bb6c0db en la matriz. Los enlaces externos son
evidencia del modelo/documentación pública, no una certificación contractual de Groq.

## Discrepancia confirmada y corrección mínima

El [tokenizer oficial de GPT-OSS](https://github.com/openai/gpt-oss/blob/main/gpt_oss/tokenizer.py)
construye `o200k_harmony` con los ranks y patrón de `o200k_base`, agregando tokens de
control Harmony. Incluir `gpt-oss` en la lista CL100K exacta era incorrecto. El conteo
por bytes evitaba el subconteo de codepoints/4 pero producía falsos excesos de contexto.
GPT-OSS ahora usa O200K_BASE ordinario de JTokkit 1.1.0, dependencia ya instalada, con
`exactTokenizer=false` e ID `jtokkit:o200k_base:ordinary`. Cuenta cada componente literal,
incluidos espacios y textos que parecen tokens de control; no interpreta ni fabrica framing.
No hay margen extra en SkillContextBudgetService: el límite configurado se conserva.
No se cambian modelos, credenciales ni snapshots persistidos. Este conteo NO sirve como
cota financiera del request remoto. La reserva y liquidación siguen sus validaciones propias.

Evidencia primaria: [tiktoken o200k_harmony](https://github.com/openai/tiktoken/blob/main/tiktoken_ext/openai_public.py)
reutiliza patrón/ranks de o200k_base y añade tokens especiales;
[JTokkit 1.1.0](https://javadoc.io/static/com.knuddels/jtokkit/1.1.0/com/knuddels/jtokkit/api/Encoding.html)
provee countTokensOrdinary, sin tratar secuencias de control como instrucciones del tokenizer.
Se comprobó que el recurso o200k_base.tiktoken de la dependencia coincide con el hash
oficial `446a9538cb6c348e3516120d7c08b09f57c36495e2acfffe59a5bf8b0cfb1a2d`.
Esto justifica el conteo de contenido, no una equivalencia con la serialización de Groq.

### Comparación reproducible y consumidores

Casos fijados en JtokkitContextBudgetEstimatorTest. CL100K es el conteo anterior a esta PR;
bytes es el de la revisión anterior. El límite institucional de ejemplo es 8192, sin modificarlo.

| Contenido literal Java | CL100K anterior | Bytes revisión anterior | O200K ordinario actual |
| --- | ---: | ---: | ---: |
| hello world | 2 | 11 | 2 |
| áéíóú | 5 | 10 | 5 |
| 😀😀 | 4 | 8 | 2 |
| 中文测试 | 3 | 12 | 2 |
| un espacio | 1 | 1 | 1 |
| hello world seguido de espacio, repeat(1000) | 2001 | 12000 | 2001 |
| 中文.repeat(2000) | 4000 | 12000 | 2000 |
| 😀.repeat(3000) | 6000 | 12000 | 3000 |

Los tres últimos eran falsos within_limit=false por bytes. Ahora caben en el presupuesto
consultivo; 9000 emojis siguen fuera. No se afirma que un request completo de esos tamaños
sea aceptado por Groq: el framing/sistema/historial no suministrados no están en la estimación.
SkillContextBudget calcula total <= limit; ContextBudgetEstimateResponse solo lo proyecta.
El backend no usa ese booleano para aprobar/rechazar creación de skills o inferencia.
EvaluatorSkillDirectives conserva sus topes independientes en codepoints, sin cambios.
CalibrationBudgetService consume la ventana del snapshot y la política institucional; no
compara tokenizer_id ni checksum con el estimador. Sus límites de cantidad/bytes de skills
y su validación del total recibido siguen independientes de este endpoint consultivo.
El workbench sí condiciona el avance de su wizard a withinLimit; esta corrección evita
sus falsos bloqueos por bytes. No hay consumidor interno que exija exact_tokenizer=true.
La compatibilidad con el frontend compartido sigue sin verificar por falta de checkout.
Campos, tipos y semántica de estimación del contrato se conservan; GPT-OSS publica false.

### Snapshots y recertificación controlada

No se ejecuta recertificación, migración ni UPDATE sobre deployments existentes. El lector
JdbcProviderCapabilityAdapter acepta los IDs históricos no vacíos y no recalcula ni contrasta
su checksum con el estimador actual. El checksum es integridad reproducible, no firma ni
certificación BYTE_BPE. Prueba PostgreSQL: leer/estimar conserva íntegro el JSON persistido
y un ID distinto no vuelve un snapshot fresco automáticamente elegible para refresh.

DeploymentCapabilityService.persist solo escribe al certificarse: mismo formato
`deployment-capabilities/1`, ventana del catálogo, ID actual, observed_at y checksum que
incluye esos valores. Cambiar ID cambia el checksum de una certificación nueva; no invalida
ni modifica retrospectivamente la anterior. No se fija ni falsifica el checksum para evitarlo.
El worker preexistente está habilitado por defecto, consulta cada 5 min y considera antiguos
los snapshots de más de 24 h; su refresh puede reemplazar ID/checksum en un futuro redeploy.

Procedimiento operativo, pendiente de autorización: (1) inventariar snapshots y configuración
vigentes sin secretos; (2) si deben permanecer congelados durante el redeploy, aprobar usar
`llm.providers.capability-refresh.enabled=false` mediante el mecanismo externo ya existente;
es global y también pospone nuevas certificaciones, no es una selección por cohorte;
(3) aprobar una ventana para restaurar el valor anterior y dejar recertificar al worker existente
con catálogo accesible; no hay endpoint de recertificación individual en este alcance;
(4) verificar ventana/model_version conservados, ID actual, observed_at y checksum nuevos,
keys ajenas preservadas y lectura/admisión de calibración. No restaurar solo un ID dentro de
un JSON con checksum ni convertir este snapshot en aprobación económica. No se aplicó ningún paso.


`DeploymentCapabilityService` publica el identificador del estimador al descubrir
capabilities. El cambio evita nuevas afirmaciones falsas; no corrige retroactivamente
las capabilities del servidor. Su actualización requiere la operación autorizada
correspondiente y posterior comprobación de checksum/snapshot; no un UPDATE manual.

## Qué exige realmente la cotización

`IndividualBudgetSettings.TokenLimits` requiere máximos positivos y el identificador
literal `BYTE_BPE`. `ProviderCostQuotes` verifica binding, deployment, credencial
efectiva, huella, fuente de precio seleccionada y límites del despacho. No implementa
un tokenizer ni acredita por sí mismo la hipótesis BYTE_BPE. Una propiedad que diga
BYTE_BPE o un checksum de capabilities no son prueba de esa hipótesis.

`PhysicalProviderCall.chatBounds` utiliza bytes UTF-8 del prompt construido + 128 y
el máximo explícito de salida. Para BPE sobre bytes, el número de tokens de contenido
ordinario no supera sus bytes iniciales; esto no demuestra que el framing remoto,
los tokens especiales, las transformaciones del proveedor o una plantilla de razonamiento
quepan en los 128 adicionales. No se encontró evidencia pública que certifique ese
límite para el servicio Groq. No se aumenta arbitrariamente ni se elimina esa validación.

## Recorrido y límites efectivos

| Etapa | Entrada que debe cubrirse | Salida y evidencia | Estado de la cota |
|---|---|---|---|
| MODERATOR/invokeDecision | Prompt de clasificación y pregunta no confiable, separadores y framing | Adapter aplica 512 salvo override explícito; recorrido GPT-OSS ordinario sin esquema extra | Bytes locales medibles; framing remoto sin certificación |
| EMBEDDING/retrieval | Consulta; selección de hasta tres fragmentos, cada uno hasta 1200 caracteres Java | ONNX instalado, excepción local no facturable | Sin binding de costo externo; no convertir caracteres en tokens arbitrariamente |
| TUTOR principal y dos respaldos | Sistema según versión, historial de cuatro mensajes, pregunta, material recuperado, idioma y envoltorios de texto no confiable | Adapter aplica 512 en este recorrido; mismo requisito en cada respaldo | Falta cota superior acreditada del prompt completo y framing remoto |

`LangChain4jModelAdapter` concatena sistema y usuario con dos saltos de línea; el
request factory los envía como un mensaje de usuario y aplica `max_tokens`.
El clasificador GPT-OSS agrega `reasoning_effort=low`; esto no cambia la cota de entrada
en una certificación demostrada. No se publican prompts privados en esta evidencia.
Los tests existentes del adapter comprueban el límite 512 para ambas funciones.

El historial tiene cantidad limitada, pero eso no prueba un máximo universal en bytes
del contenido almacenado. Tampoco lo prueban la ventana 131072 del modelo, los timeouts
ni el límite de fragmentos. El binding puede rechazar un payload que supere su máximo
antes del despacho; no se reduce silenciosamente contenido o reserva para hacerlo pasar.
La prevalidación de catálogo falla antes de crear cuenta/grant; un exceso detectado al
preparar un payload posterior no implica que nunca se haya inicializado la cuenta.

Para cerrar la certificación se necesita: contrato/evidencia de Groq del formato real,
tokenizer y tokens especiales aplicados; límite superior del framing por request
incluyendo razonamiento; demostrar el sobre completo de cada constructor de prompts
y overrides; confirmar que `max_tokens=512` limita el total liquidable de salida
incluido razonamiento. Responsable técnico: G03 con soporte/documentación del proveedor.
Un ejemplo de usage remoto, incluso aprobado y pago, no demuestra una cota universal.

## Política de precios para aprobación

Propuesta: valorar todos los `prompt_tokens` y `completion_tokens` con tarifas públicas
estándar, sin descontar caché, con USD/1000 exactamente representables a seis decimales:

| Modelo | Input | Output |
|---|---:|---:|
| openai/gpt-oss-120b | 0.000150 | 0.000600 |
| openai/gpt-oss-20b | 0.000075 | 0.000300 |

Fuentes oficiales: [120B](https://console.groq.com/docs/model/openai/gpt-oss-120b),
[20B](https://console.groq.com/docs/model/openai/gpt-oss-20b),
[caché](https://console.groq.com/docs/prompt-caching) y
[razonamiento](https://console.groq.com/docs/reasoning), consultadas 2026-11-03.
Estas son tarifas públicas verificadas, no autorización de uso ni confirmación de las
condiciones comerciales de cada cuenta. La fecha efectiva debe aprobarse expresamente.

`ChatReplyMapper` usa los totales prompt/completion; no resta `cached_tokens` ni suma
otra vez `reasoning_tokens` a completion. Las nuevas pruebas fijan esa conducta y
comprueban que detalles parciales no inventan totales ausentes. La SPI conserva reasoning
opcional, pero este mapper no lo rellena. No se altera usage para lograr un débito positivo.

El catálogo actual solo distingue provider/model/fecha, no credencial, tier, caché ni
descuentos. La propuesta puede ser conservadora frente al precio estándar de entrada
con descuento de caché, pero no garantiza igualar o superar cualquier contrato privado
o recargo. Debe aprobarse como valoración interna, separada de costo exacto de factura.
Si se exige conciliación de factura con descuentos por cuenta, esta política no resuelve
ese requisito: no se inventa un provider/model distinto ni se amplía el contrato aquí.

## Decisión de activación

El laboratorio HTTP local con ledger real puede y debe ejecutarse sin Groq y sin gasto;
sus tarifas sintéticas no certifican estas tarifas o cotas productivas. El consumo Groq
en ENFORCE permanece bloqueado por evidencia insuficiente del sobre BYTE_BPE, además de
las autorizaciones económicas y operativas pendientes. No se añade un bypass productivo.
