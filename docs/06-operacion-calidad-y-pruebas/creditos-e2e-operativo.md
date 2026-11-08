# Créditos: ejecución administrativa y preparación económica

Para el cierre con `MODEL_CONTEXT`, catálogo, bindings, despliegue y secuencia Tutor, usar la [preparación vigente](preparacion-precios-enforce/cierre-creditos-v1.md). Los inventarios y la certificación `BYTE_BPE` de este documento reflejan el estado anterior a ese cambio; las rutas administrativas conservan su contrato.

## Base y estado acreditado

Actualización de la ampliación #402, 2026-11-03. Último inventario acreditado:
`2026-11-03T21:56:01Z`, imagen `ghcr.io/2026-p4-be/tpi-llm:develop-bb6c0db`,
JAR `aaa9194ce4116a4681163feefa3b14069ec03056ae08248c16175b9db4cc7c28`.
OFF, flags económicos deshabilitados y catálogo vacío. Reemplaza como fotografía del
servidor el inventario previo fix-280a939. Las rutas/DTO de los cuatro archivos
referenciados abajo no tienen diferencias entre ac3b44d y origin/develop bb6c0db.
Ver [matriz y bindings](preparacion-precios-enforce/matriz.md).
No se hizo escritura ni recreación ni se atribuye una prueba positiva de frontend.

El [registro único de cierre](../registro/2026-11-04-pr402-revision.md) identifica el
código probado, sus gates y los límites de esa evidencia. Frontend sigue coordinando
URL, cohorte y sesiones reales; no se intentó crear usuarios ni cohortes.

| Pendiente | Dueño | Cambio/prueba concreta | Estado al preparar esta guía |
|---|---|---|---|
| API administrativa OFF | G03 | Contratos y permisos abajo; validación con sesiones | Implementada; ejecución humana positiva no demostrada |
| Cohorte/usuarios exclusivos | Cursos + Identity | Pedido acotado abajo; sin SQL ni permisos elevados | Dependencia externa, datos no recibidos |
| Inicio económico ante configuración inválida | G03 | Cotizar antes de inicializar; pruebas del cambio en esta rama | Ver evidencia de pruebas del cierre; no desplegado |
| Laboratorio real de admisión/ledger/transporte | G03 | PostgreSQL efímero y endpoint OpenAI-compatible simulado | Ver informe de pruebas del cierre; no confundir con servidor |
| Archivo de bindings montable | G03 + operador | Preflight de imports y montaje opt-in, con aprobación humana | Preparado; no aplicado ni activado |
| Tarifas de proveedor real y cotas | Dueño de cuenta/proveedor + G03 | Evidencia aplicable al modelo/cuenta, snapshot y huella | No inventadas; requiere decisión documentada |
| Activación compartida | Usuario/operador | Diff de flags con cohorte/importe/corte aprobados y ventana | No autorizada; no ejecutada |

## Preparación de frontend en OFF

Todas las rutas siguientes tienen prefijo `/api/llm` y atraviesan el API Gateway con la sesión real.
No fabricar headers de identidad ni compartir cookies/JWT. Gateway y cliente deben conservar
`traceparent`, `X-Request-Id` y el contexto de organización. Registrar evidencia sanitizada, sin HAR completo.

Definir C (cohorte exclusiva), S1/S2 (alumnos sintéticos activos), P (docente activo con can_write),
Plectura (docente de solo lectura) y usuario ajeno. B es la bolsa USD aprobada, A la asignación absoluta
y R la recarga en Créditos. No se eligen importes arbitrarios: obtener autorización de esos montos.
Para una cuenta nueva sin otros compromisos, A+R y el reparto adicional deben caber en B×100000.

| Acción y rol | Request y permiso efectivo | Respuesta/DTO y efecto en OFF |
|---|---|---|
| ADMIN: crear/cambiar bolsa | PUT `/admin/courses/C/ai-budget`, `{"total_usd":"B","reason":"motivo aprobado"}`; llm.budget-admin.write y organización | 200 CourseBudgetResponse; total absoluto versionado; no asigna a alumnos. Mismo total no suma versión. |
| ADMIN/P: bolsa financiera | GET `/courses/C/ai-budget/credits`; llm.budget.read y autorización de cohorte | 200 CreditCoursePoolResponse; total, asignado, disponible distribuible |
| P: asignar | PUT `/courses/C/ai-budget/students/S1/credit-allocation`, `{"credits":"A","reason":"motivo aprobado"}`; llm.budget.write + can_write | 200 CreditAssignmentResponse; reemplaza total, historial ALLOCATION; course_pool no es saldo individual |
| P: recargar | POST `/courses/C/ai-budget/students/S1/top-ups/credits`, `{"credits":"R","reason":"motivo aprobado"}`; llm.budget.write + can_write | 200 CreditTopUpResponse; suma R, fuente PROFESSOR_TOP_UP; conserva id/created_at en replay |
| P: resumen y alumno | GET `/courses/C/ai-consumption/credits`; GET `.../students/S1`; llm.budget.read + Courses | 200 CourseSummary/Student de CourseCreditResponses; Créditos y USD |
| P: historia | GET `/courses/C/ai-consumption/credits/history?student_id=S1&view=MOVEMENTS&limit=20` | 200 CourseCreditResponses.History; sin origen administrativo sensible |
| S1: saldo | GET `/me/ai-consumption?course_cohort_id=C`; llm.my-budget.read y matrícula activa propia | 200 CreditResponses.StudentSummary, sin USD |
| S1: historia | GET `/me/ai-consumption/history?course_cohort_id=C&view=MOVEMENTS&limit=20` | 200 StudentHistory; ALLOCATION/TOP_UP; domain=null en esas escrituras |
| S1: reservas | Mismo GET con view=RESERVATIONS | 200; vacío en una cuenta nueva sin consumo protegido |
| ADMIN: cuenta/historia | GET `/admin/consumption/credits?course_cohort_id=C&student_id=S1`; GET `.../credits/history` con mismos parámetros | 200 AdminSummary/AdminHistory; llm.consumption.read y autorización administrativa |
| ADMIN: política | GET `/admin/consumption/credit-policy` | 200 AdminPolicy; CREDITS_V1, 100000 Créditos/USD |

Asignación y recarga requieren `Idempotency-Key` UUID. En créditos, A/R son cadenas de entero positivo
múltiplo de 10; no fracciones, signo o separadores. La bolsa se escribe en `total_usd`, decimal exacto
de hasta cuatro decimales. No enviar `credits` a ese PUT ni sustituirlo por v2. Permisos de ruta,
organización y Courses se validan conjuntamente: un alias de rol no acredita autorización efectiva.

DTOs de referencia:
[CourseBudgetController](../../app/src/main/java/ar/edu/utn/frc/tup/piv/llm/adapter/in/web/CourseBudgetController.java),
[IndividualBudgetController](../../app/src/main/java/ar/edu/utn/frc/tup/piv/llm/adapter/in/web/IndividualBudgetController.java),
[StudentCreditController](../../app/src/main/java/ar/edu/utn/frc/tup/piv/llm/adapter/in/web/StudentCreditController.java),
[CreditResponses](../../app/src/main/java/ar/edu/utn/frc/tup/piv/llm/adapter/in/web/dto/credits/CreditResponses.java).
El [contrato canónico](../contracts/equipos/creditos-estudiantes.md) incluye respuestas completas sintéticas.

## Checklist que ejecutará Agostina desde las sesiones autorizadas

1. Seleccionar C en tres sesiones separadas ADMIN/P/S1. Confirmar UUID y ruta Gateway en Network.
   No abrir Tutor, generación ni evaluación: OFF no impide llamadas externas.
2. S1 consulta saldo/historial antes de asignar. Esperar `availability.budget_mode=OFF`,
   `initialization_status=UNINITIALIZED`, `status=NOT_ENFORCED`. GET no crea crédito ni cuenta.
3. ADMIN fija B; P refresca bolsa. ADMIN repite mismo total: no nueva versión. Una modificación
   posterior B2 aprobada cambia versión y debe cubrir todo lo repartido y comprometido.
4. P asigna A con clave K1; S1 refresca saldo e historia. Esperar asignación A, movimiento ALLOCATION
   y UNINITIALIZED/NOT_ENFORCED: tener asignación no equivale a haber inicializado el ledger.
5. Replay K1 y mismo body: no suma asignación. K1 con otro body: 409 idempotency_conflict.
   P recarga R con K2; S1 ve A+R y TOP_UP. Replay K2 no vuelve a incrementar.
6. Cotejar valores exactos de S1 con detalle docente y ADMIN. No derivar cargo financiero del costo físico.
7. Exceder bolsa: 409 budget_exceeded; reducir bolsa bajo compromisos: 422 invalid_amount.
   Créditos cero/no múltiplo de 10: 422; JSON malformado: 400. Mostrar ProblemDetail y conservar saldo.
8. Plectura puede consultar pero recibe 403 al escribir; S1 no escribe ni consulta ADMIN.
   Actor sin matrícula/organización: 403; sin sesión: 401. `student_id` en GET propio no selecciona otro
   alumno: parámetro inválido 422. El propio alumno se toma de la identidad autenticada.
9. Para red fallida, usar offline solo en navegador de prueba y una lectura. No interrumpir servicios.
   Respuesta perdida de escritura: refrescar/reintentar con la misma clave; no crear K nueva automáticamente.
   503 controlado necesita interceptor/entorno autorizado, no tumbar Courses/BD; no atribuirlo a backend real.
10. Guardar rol, C/S sintéticos, request_id, clave de idempotencia, body sin auth, status y respuesta
    financiera. Marcar cada caso ejecutado/fallido/no ejecutado con evidencia; no completar casillas por inferencia.

Las escrituras administrativas sí modifican bolsa/asignaciones/auditoría en OFF. Una recarga sin
asignación previa puede crear la primera asignación. No abren ni inicializan la cuenta económica.
Algunas lecturas administrativas/docentes registran auditoría técnica, no saldo. OFF no genera reserva,
consumo PROVIDER_COST, bloqueo estudiantil por agotamiento ni AUTO_INITIAL. Los hechos previos seguirían visibles.
Una asignación creada en fase administrativa se reconoce al inicializar ENFORCE: no se suma otra inicial.

## Pedido único a Cursos/Identity — preparado, no enviado

Solicitar a sus responsables una cohorte C de prueba de la organización de demostración, sin alumnos reales;
P activo con escritura y Plectura activo sin escritura; S1/S2 activos y matriculados; usuario ajeno para
rechazos; ADMIN autorizado de esa organización. Identity debe confirmar permisos efectivos
llm.budget-admin.write/llm.consumption.read para ADMIN, llm.budget.read/write para P y
llm.my-budget.read para S1/S2, según sus políticas vigentes, sin elevar cuentas reales.
Entregar UUID no sensibles, evidencia de can_write y acceso normal a las sesiones por el canal del equipo;
no enviar contraseñas al informe ni pedir acceso a sus bases. Acordar B/A/R y ventana de ejecución.

## ENFORCE: evidencia necesaria y configuración propuesta

No habilitar B8, v2, TRACKING, MANAGED, multidomain ni credencial-availability. Mantener la imagen actual.
ENFORCE exige observation/charging/balance-protection/recovery=true, enabled-functions=TUTOR,
initial-allocation-usd positivo, mínimo actual 0, lista de una sola cohorte C, corte UTC T y referencia
estable. Todo debe aprobarse conjuntamente; una combinación parcial puede impedir el arranque.

Cada deployment facturable alcanzable (Tutor y MODERATOR si clasificador activo; EMBEDDING si retrieval
facturable; candidatos de respaldo) necesita exactamente un binding con deployment-id, credential-id,
configuration-sha256 canónico, price-source=ai_model_price:UUID y cotas de entrada/salida BYTE_BPE.
La credencial efectiva debe coincidir; no copiar secretos. La huella se calcula con
ProviderCostQuotes.configurationFingerprint(Credential.configuration()), no con JSON crudo ni .env.
La cotización usa la fila vigente provider/model/effective_from y precios USD/1000 entrada/salida.
Las cotas deben sustentarse en payload real (chat bytes UTF-8 + framing 128), máximo explícito de salida
y tokenizer certificado; no basta declarar BYTE_BPE. Reserva máxima por etapa:
ceil_8((precio_in×cota_in + precio_out×cota_out)/1000).

El catálogo real sigue pendiente de aprobación y carga autorizada; no existe controlador de escritura
de ai_model_price en este baseline. La evidencia debe venir de la cuenta/proveedor aplicable al deployment,
con modelo, moneda, unidades, vigencia y responsable. No se propone tarifa ni free tier como garantía.
El código actual exige openai-compatible para facturación; fake tiene otra clave y ONNX local no genera
texto. El laboratorio usa su propio endpoint y cotización de test, nunca evidencia de precio productivo.

Fuentes oficiales consultadas el 2026-11-03: [Groq GPT-OSS 120B](https://console.groq.com/docs/model/openai/gpt-oss-120b)
publica entrada/salida USD 0.15/0.60 por millón (conversión candidata: 0.00015/0.00060 por 1000);
[Groq GPT-OSS 20B](https://console.groq.com/docs/model/openai/gpt-oss-20b) publica USD 0.075/0.30
por millón (0.000075/0.00030 por 1000). Son referencias candidatas, **no** tarifas acreditadas para
la cuenta/credencial, vigencia contractual ni autorización para cargar el catálogo o realizar gasto.
Groq publica un precio distinto para entrada cacheada: el catálogo plano actual no representa ese
desglose. Antes de afirmar costo externo exacto debe decidirse cómo tratarlo, sin reemplazar la tarifa
por una estimación inventada. El [repositorio oficial GPT-OSS](https://github.com/openai/gpt-oss)
aporta la implementación del modelo; no acredita por sí solo el framing ni la cota BYTE_BPE del
payload transformado y facturado por Groq. Esa certificación sigue requiriendo evidencia del adapter.

Lista única de decisiones restantes: (1) confirmar C/P/S y B/A/R para el ensayo OFF; (2) elegir
laboratorio aislado sin gasto externo o, para el proveedor real, aprobar cuenta/modalidad/tarifas,
tratamiento de cached input, carga autorizada del catálogo, cotas y máximo de gasto/solicitudes;
(3) aprobar el diff remoto final y la ventana solo cuando lo anterior esté acreditado. La corrección
de cotizar antes de inicializar pertenece a esta rama; comprobar su presencia en la imagen
efectiva usando la matriz, sin asumir que un snapshot anterior sigue vigente.

Preparación vigente del archivo de bindings:
[montaje opt-in](../../labs/credits/compose.economy.yaml),
[preflight que conserva imports](../../labs/credits/config_overlay.py) y
[template intencionalmente incompleto](../../labs/credits/economy-prices.template.yaml).
El patch histórico se retiró por la revisión. El montaje aislado no reemplaza environment;
el preflight genera un overlay externo con la lista completa de imports previos más el
obligatorio. Rechaza fuentes incompatibles en vez de omitirlas. No cambia flags, imagen
o credenciales. El archivo de bindings contendrá solo prices y UUID/huellas/cotas aprobados.

Seguir [OPERATIONS.md](../../labs/credits/OPERATIONS.md) para generar y revisar ese overlay,
validar la misma composición aprobada y preparar el catálogo offline. No hay ejecutor de
carga compartida ni autorización inferida de una referencia CLI. Las pruebas Compose usan
datos sintéticos, sin iniciar servicios: no prueban bindings incompletos ni arranque productivo.

T se elige durante la ventana sin tráfico de C, después del uso excluido y no futuro para JVM/BD.
La apertura estudiantil prospectiva usa historicalDebitUsd=0; no convierte consumos físicos anteriores
en deuda. Si la cuenta ya existe, T/referencia son inmutables y no se cambian para reiniciarla.
InitialAllocation debe ser >0, <=99999999.9999 USD y representable con cuatro decimales. Si S1 ya
tiene asignación, se conserva; si no, AUTO_INITIAL requiere bolsa y puede quedar PENDING_POOL.
Disponible debe cubrir mínimo más sobre; la asignación no se elige antes de conocer cotas/precios.

## Preflight, recreación y rollback para aprobación futura

Dentro de `~/llm-service`, sin volcar secretos, ejecutar solo lectura:

```bash
docker compose -p llm-service -f compose.server.yaml ps --format json
docker compose -p llm-service -f compose.server.yaml images --format json
docker compose -p llm-service -f compose.server.yaml exec -T llm-service sha256sum /app/app.jar
docker compose -p llm-service -f compose.server.yaml exec -T llm-service sh -c \
  'printenv | grep -E "^LLM_GATEWAY_ECONOMY_[A-Z_]+=" | sort'
docker compose -p llm-service -f compose.server.yaml exec -T llm-service sh -c \
  'curl --fail --max-time 5 -sS "http://127.0.0.1:${MANAGEMENT_PORT:-8087}/actuator/health"'
```

Revisar cuentas/operaciones/reservas propias mediante SQL SELECT con `PGOPTIONS=-c default_transaction_read_only=on`.
Comparar baselines de C y otra cohorte sin mostrar usuarios reales. Confirmar destino de laboratorio sin
egress pago, catálogo, bindings, asignación respaldada, permisos, corte/referencia y ventana aprobados.
Observación/recovery y la recreación del proceso tienen alcance global; seleccionar C solo aísla la
admisión estudiantil. Si esos efectos globales no son aceptables, no usar el servidor compartido.

Solo después de autorización sobre diff final y ventana, los comandos serían:

```bash
docker compose -p llm-service -f compose.server.yaml \
  -f /ruta/repo/labs/credits/compose.economy.yaml \
  -f /ruta/externa/imports-aprobables.json config --quiet
docker compose -p llm-service -f compose.server.yaml \
  -f /ruta/repo/labs/credits/compose.economy.yaml \
  -f /ruta/externa/imports-aprobables.json up -d \
  --no-deps --no-build --pull never --force-recreate llm-service
```

No se ejecutaron. config --quiet no prueba las precondiciones Java. Confirmar antes que el tag resuelve
al mismo ID de imagen; pull never no reemplaza esa prueba. No reiniciar postgres/mesh ni usar down.
Tras activar, comprobar health, misma imagen, ENFORCE solo C, OFF en control, inicialización única,
sobre antes de despacho, attempt enlazado, snapshot de precio, liquidación neta, reserva liberada o
retención justificada, replay sin nuevo despacho y concordancia de las tres vistas exactas.

Rollback: detener tráfico de prueba, cambiar conjuntamente modo OFF/charging=false/funciones vacías y
recrear solo llm-service con el comando anterior. Conservar observation/protection/recovery=true mientras
haya operaciones EXPOSED, retenciones o incertidumbre; OFF puede terminar cargos ya autorizados.
No liberar por timeout a ciegas. Cuando la evidencia acredite cierre total, restaurar flags originales
false y campos de activación vacíos/mínimo 0, retirar exclusivamente import/mount añadidos y recrear.
Si nada se abrió ni despachó y está acreditado, puede aprobarse restauración directa del baseline.
No borrar cuentas, precios, movimientos o Flyway; rollback de configuración no deshace las asignaciones
administrativas. Esas se corrigen después mediante comandos públicos autorizados y con historial.
