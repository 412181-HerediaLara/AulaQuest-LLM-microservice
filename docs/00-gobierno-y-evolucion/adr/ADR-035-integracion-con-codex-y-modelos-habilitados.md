# ADR-035 — Integración con Codex y modelos habilitados por proveedor

Estado: propuesto.
Fecha: 2026-11-14.
Relacionados: ADR-027 (keys en Vault y configuración por curso), ADR-029 (key personal del docente),
ADR-032 (modo por función y caída a la organización), ADR-033 (asistente por niveles y código del alumno al
proveedor), ADR-034 (BYOK del alumno en el asistente).
Modificada parcialmente por ADR-036 (catálogo BYOK sin credencial de la organización).

## Contexto

ADR-034 habilitó que el alumno use su propia key de OpenAI o Gemini en el asistente del IDE, como una credencial
`STUDENT` guardada en el Vault y elegida por la política del curso. Queda un caso que esa decisión no cubre: el alumno
con plan Plus o Pro de ChatGPT ya paga un acceso a modelos que no se puede usar con una key de API. Hace falta un
camino para conectar esa cuenta y usar sus modelos como un proveedor BYOK más, sin aflojar ninguna regla del
asistente: prompt, herramientas, filtro de salida, clasificador, topes por paso, cuotas diarias y la compuerta de
función quedan idénticos.

Además, ADR-034 dejó que el ADMIN marque qué modelos del sistema son aptos para cada función y que el curso fije
**un** modelo por proveedor y función. Con varios modelos disponibles por proveedor, el curso necesita una lista
ordenada y no un único valor.

## Decisiones

1. **Proveedor BYOK `chatgpt-codex`.** El alumno conecta su cuenta de ChatGPT y el asistente usa los modelos de
   Codex con esa cuenta. El proveedor se identifica como `chatgpt-codex` y la etiqueta pública es
   `ChatGPT (Codex)`. Entra por el mismo camino que los demás proveedores BYOK: credencial `STUDENT` en el Vault,
   elegida por la política del curso y sujeta a las mismas reglas del asistente (solo intentos `PRACTICE`, funciones
   `tutor` y `code_agent`, compuerta de función y tope por desafío). No hay un flag nuevo: sin política de práctica y
   sin credencial del alumno, todo se comporta como hoy.

2. **Conexión por autorización de dispositivo iniciada por el servidor, con estado sellado y sin base de datos.** El
   alumno no pega tokens: el servidor inicia la autorización de dispositivo con `llm.chatgpt-codex.client-id` y
   devuelve un `login_handle` opaco de un solo uso, un `user_code` y la URL de verificación. El alumno completa la
   autorización fuera de la plataforma y el cliente consulta el estado; mientras no termina, la respuesta es
   `PENDING`, y cuando termina el servidor canjea el código, guarda la credencial y responde `CONNECTED` con la key
   enmascarada. El estado del intento viaja sellado y no se persiste en ninguna tabla; por eso el uso único se
   garantiza en memoria de la instancia del servicio, hasta que el intento vence: el primer `poll` que obtiene la
   autorización del proveedor reclama el intento y un segundo `poll` del mismo handle, concurrente o posterior,
   responde 410. Si el canje de tokens falla, la reclamación se libera para que el alumno reintente. Con varias
   instancias, la garantía es por instancia. Un handle vencido, ya usado o de otro alumno responde 410 sin distinguir
   el motivo; cuando el proveedor informa que el intento expiró (HTTP 404 en el pedido del token de dispositivo), la
   respuesta es 410 en lugar de dejar al alumno en `PENDING` (HTTP 403 sigue significando pendiente). La URL base del
   proveedor la fija el servidor y el alumno no puede elegir un destino.

3. **Tokens en el Vault y refresh serializado por credencial.** La credencial `STUDENT` guarda `accessToken`,
   `refreshToken`, `accountId` y `expiresAt` (epoch millis como string) en el Vault; la configuración pública solo
   lleva la `baseUrl` fija. Cuando el access token está por vencer (margen `llm.chatgpt-codex.refresh-skew`), el
   servidor lo renueva con el refresh token y persiste el par nuevo, porque el refresh token rota. El refresh se
   serializa por credencial: dos pedidos concurrentes del mismo alumno no compiten por el mismo refresh token.

4. **Responses API y `store: false` siempre.** Toda llamada usa la Responses API del proveedor con el modelo pedido,
   `instructions` obligatorio, el historial completo en `input`, `stream: true` y `store: false`. El intercambio no se
   guarda en el proveedor y el adaptador no expone la opción de cambiarlo; el encabezado de cuenta y el originador
   fijo viajan en cada pedido. La llamada no pasa por los créditos de la plataforma: corre como llamada personal
   (`PersonalKeyCall`) y `ai_call_log` la registra con alcance `STUDENT`.

5. **Modelos de Codex en el catálogo, sin credencial del sistema y con alta/baja por ADMIN.** Los modelos de Codex
   viven como filas de `llm.model_deployments` con `provider_key='chatgpt-codex'`, `credential_id` nulo y la
   organización del ADMIN. No hay credencial del sistema: la credencial de la llamada es siempre la del alumno, y así
   la invocación fija del turno y `deployments.byId` funcionan sin cambios. El ADMIN los da de alta y de baja con
   `POST /admin/byok-models/catalog` y `DELETE /admin/byok-models/catalog/{deploymentId}` (permisos
   `llm.catalog.write` y `llm.catalog.read`, igual que `/admin/byok-models`) y los marca por función con el
   `PUT /admin/byok-models` existente. Los modelos que no funcionan con una cuenta de ChatGPT no se dan de alta.

6. **Varios modelos por proveedor y función en la política del curso, en orden de prioridad.** El pedido de
   `PUT /courses/{courseId}/student-key-policy` acepta varios `models` para el mismo `provider` y `function`; el orden
   de la lista es la prioridad y el turno usa el primero utilizable. Repetir el mismo despliegue en la lista responde
   422. La respuesta conserva la forma actual, así que los clientes anteriores siguen funcionando. El modelo elegido
   queda registrado en `assistant_turn_credential` y la lista ordenada deja preparado que, más adelante, el alumno
   elija entre los modelos habilitados sin cambiar el contrato de la política.

7. **Apagado por defecto en `admitted-providers`.** `chatgpt-codex` no se admite hasta que el operador lo agregue a
   `llm.student-keys.admitted-providers`, igual que Gemini. Encenderlo exige la verificación manual del checklist de
   BYOK con una cuenta real: conexión, autorización vencida, refresh, cuota, timeout y errores sin secretos.

8. **Errores mapeados a las razones existentes del 424.** Un fallo de la credencial del alumno sigue respondiendo 424
   `LLM_STUDENT_KEY` con las razones de ADR-034: `CAPACITY_LIMITED`, `PROVIDER_HTTP_429` y los errores económicos
   cuentan como `QUOTA`; `ACCESS_DENIED`, `INVALID_CREDENTIAL` y `PROVIDER_AUTHENTICATION_FAILED` como `INVALID`; el
   resto como `FAILED`. No se agregan razones ni se filtra texto del proveedor. Un fallo de la autorización de
   dispositivo del lado del proveedor responde 502 sin texto del proveedor.

9. **Alcance de esta enmienda.** Esta decisión modifica la decisión 4 de ADR-034 (proveedores admitidos) y la
   decisión 6 (el curso fija un único modelo por proveedor y función). El resto de ADR-034 sigue vigente sin cambios.
   Toda la superficie es aditiva: nuevos endpoints y campos opcionales; ningún campo existente cambia de forma.

### Excepción explícita: el cliente de autorización vive en `app`

Las llamadas al host de autorización (pedido del código de dispositivo, canje del código y refresh del token) viven en
`app`, en `adapter/out/codex/ChatGptCodexAuthClient`, y no en el módulo `provider-chatgpt-codex`. La razón es que
administran la credencial OAuth del alumno y no son inferencia de modelos: la inferencia sigue pasando únicamente por
el AI Gateway y por el módulo `provider-chatgpt-codex`. El cliente acota esa superficie: la URL base la fija el
servidor y el alumno no puede elegir un destino, nunca sigue redirecciones, usa 20 s de conexión y 20 s de lectura, y
sus mensajes de error no copian el cuerpo del proveedor ni tokens, códigos ni el handle. Mover el cliente detrás del
SPI de proveedores queda como trabajo posterior posible.

## Consecuencias

- El alumno suma un proveedor BYOK sin key de API: conecta su cuenta de ChatGPT y el asistente usa los modelos de
  Codex con su plan. La identidad del proveedor, sus tokens y su cuenta quedan fuera de la base, en el Vault.
- El ADMIN administra el catálogo de Codex de su organización y el profesor ordena varios modelos por proveedor y
  función; la política sigue siendo el interruptor del curso y borrarla vuelve todo al sistema.
- El refresh serializado evita carreras entre pasos concurrentes del mismo alumno y mantiene una sola credencial
  vigente por cuenta.
- La integración queda apagada por defecto: mientras `chatgpt-codex` no esté en `admitted-providers`, no se ofrece ni
  se usa, y el comportamiento actual no cambia.
- Limitación conocida, en revisión: el refresh rota el refresh token en el proveedor, así que un fallo al persistir el
  secreto nuevo deja la key necesitando reconexión; además, el refresh corre dentro de la transacción del lock de la
  credencial, con un timeout HTTP de hasta 40 s.
- Checklist manual de habilitación: [byok-habilitacion-de-proveedores-y-modelos](../../06-operacion-calidad-y-pruebas/byok-habilitacion-de-proveedores-y-modelos.md).
