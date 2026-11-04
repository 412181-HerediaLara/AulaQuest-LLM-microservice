# Ampliación local de #402: implementación y pruebas focalizadas

> Registro histórico de la ampliación y la integración inicial. Los gates pendientes o
> interrumpidos indicados abajo corresponden a esos cortes anteriores; no son el estado
> final de revisión. Ver [correcciones y evidencia vigente](2026-11-04-pr402-revision.md).

Rama `fix/g03-credit-e2e-closure`, PR existente #402, base develop. Al comenzar,
HEAD y origin/fix/g03-credit-e2e-closure coincidían en ac3b44d89b2dea229976a5af8be5ae13ed33956d.
origin/develop era bb6c0db15; divergencia 1 commit propio / 41 commits de develop.
Solo estaban sin seguimiento los tres archivos de preparación de precios. No se
integraron ramas ni se tocaron otros worktrees. Sin push, edición remota de PR o servidor.

La PR original ya aportaba prevalidación de cotización antes de inicializar la cuenta,
laboratorio HTTP local/PostgreSQL, replay y guía administrativa. Esta ampliación agrega
la corrección mínima del tokenizer, cobertura de errores y mecanismo operativo de precios.

## Matriz de cierre

| Frente | Estado | Evidencia o siguiente acción concreta | ¿Impide consumo? |
|---|---|---|---|
| GPT-OSS mal declarado exacto con CL100K | IMPLEMENTADO Y VALIDADO con unitarios | Se elimina solo el reconocimiento exacto de GPT-OSS; Unicode y tokens Harmony quedan aproximados | No en laboratorio; no certifica Groq |
| Cotización y usage | IMPLEMENTADO Y VALIDADO con unitarios | Límites exactos/excedidos, overflow, precios inválidos, caché y razonamiento sin doble conteo | No en laboratorio |
| Reserva → HTTP simulado → liquidación → replay | IMPLEMENTADO Y VALIDADO en laboratorio | 4 IT focalizados con PostgreSQL efímero; incluye tres errores de catálogo antes de cuenta/grant/despacho | No; no prueba servidor/frontend |
| Importador append-only de precios | IMPLEMENTADO Y VALIDADO en PostgreSQL efímero | Validación offline, exactitud de escala, replay, conflicto y rollback atómico del lote; carga compartida nunca ejecutada | No en laboratorio |
| Dos filas públicas propuestas y cuatro bindings | PREPARADO PARA ACTIVACIÓN condicionada | Matriz con snapshot de IDs, huellas y fuentes; placeholders intencionales hasta certificar cotas | Sí en Groq hasta completar/aprobar |
| Import externo Spring/Compose y rollback | PREPARADO PARA ACTIVACIÓN condicionada | Overlay opt-in validado offline; comandos y diff no sensible en OPERATIONS.md | Sí hasta aprobación operativa |
| Política estándar/caché, fecha, fondos, cohorte y ventana | PENDIENTE DE APROBACIÓN HUMANA | Dueño de cuentas/operador: aprobar valoración interna, timestamps, asignación respaldada, C única y diff final | Sí en compartido; no en laboratorio |
| BYTE_BPE del transporte Groq | BLOQUEADO POR EVIDENCIA TÉCNICA INSUFICIENTE | G03 + proveedor: acreditar framing y límite total liquidable; derivar sobre completo por etapa | Sí para consumo Groq protegido; no para laboratorio |
| Sesiones ADMIN/PROFESOR/ALUMNO | Dependencia externa, no demostrado | Agostina/frontend + Cursos/Identity confirman URL, C, cuentas, permisos y sesiones; guía utilizable en OFF | Sí para aceptación frontend; no para laboratorio |
| Gates del árbol ampliado y compatibilidad tras integrar otra PR | Postergados por instrucción humana | Integración a cargo del operador; luego gate completo sin cambiar reglas | Impide declarar listo para merge, no conservar implementación |

## Evidencia ejecutada

- Unitarios focalizados: `./mvnw.cmd -B -pl app -am test -Dtest=JtokkitContextBudgetEstimatorTest,ProviderCostQuotesTest,ChatReplyMapperTest,IndividualBudgetInvocationTest,LangChain4jModelAdapterTest,DeploymentCapabilityServiceTest -Dsurefire.failIfNoSpecifiedTests=false`.
  BUILD SUCCESS: app 48 y provider-openai-compatible 2, sin fallos/errores/skips.
- `./labs/credits/run.ps1`: BUILD SUCCESS, reporte nuevo con **4 tests, 0 fallos,
  0 errores, 0 skips**, tiempo de la clase 92.217 s. Entrada MockMvc con fixtures
  de pertenencia/autenticación, HTTP loopback y ledger real; no E2E del Gateway/frontend.
- `python -B -m unittest discover -s labs/credits -p test_catalog.py -v`:
  **5 tests OK**, 8.247 s. PostgreSQL propio, sin red ni puertos, esquema de precios
  extraído de V82 sin modificarla. Precios sintéticos solo en tests.
- Compose `config --quiet`: exit 0 sobre copias temporales de compose.server.yaml
  y compose.economy.yaml, con valores sintéticos; sin leer .env ni levantar servicios.
- `clean compile` había terminado exitosamente antes de la nueva instrucción.
  `verify` se detuvo al recibirla; no hay resultado válido del gate completo ampliado.
  No se ejecutó JaCoCo nuevo ni se atribuye cobertura del árbol anterior a este árbol.
  Los logs locales ignorados están en informes/creditos-ampliacion; no se versionan.

No se modificaron contratos, migraciones, dependencias, configuraciones productivas,
AGENTS.md, CLAUDE.md ni reglas/umbrales de calidad. Python es tooling operativo local,
no servicio ni dependencia del JAR. El laboratorio permanece exclusivamente en test;
no se añadió perfil ni bypass activable en producción. No se reconstruyó/inspeccionó
un JAR nuevo como parte de los gates diferidos. B8, TRACKING, MANAGED, v2 y multidomain
no se habilitaron. La compatibilidad completa tras integrar develop sigue por verificar.

## Documentos para continuar

- [Guía administrativa para Agostina](../06-operacion-calidad-y-pruebas/creditos-e2e-operativo.md).
- [Matriz, catálogo y bindings](../06-operacion-calidad-y-pruebas/preparacion-precios-enforce/matriz.md).
- [Tokenización, sobre y política](../06-operacion-calidad-y-pruebas/preparacion-precios-enforce/tokenizacion-y-politica.md).
- [Carga, preflight, activación y rollback](../../labs/credits/OPERATIONS.md).
- [Laboratorio reproducible](../../labs/credits/README.md).
- [Título y descripción locales para la misma PR](pr402-descripcion-propuesta.md).

El gate completo se ejecutará una vez sobre el árbol que resulte de la integración
autorizada posterior: diff/check, clean compile, verify (Checkstyle/PMD incluidos) y
jacoco:report, con baseline versionado y cobertura requerida. No se recomienda publicar
como listo para merge antes de esa evidencia. El servidor necesita un redeploy humano
aprobado de la versión mergeada y una autorización separada para activar su configuración.

## Integración de develop — 2026-11-04

Se integró localmente origin/develop `7ce0f9727` (merge de #396) mediante merge,
sin rebase ni reescritura de los commits económicos. El worktree estaba limpio.
Git no produjo conflictos y no había archivos modificados en ambos lados desde
el ancestro común. El código de Mercado conserva exactamente la versión de develop;
AGENTS.md y CLAUDE.md no cambian. Los commits propios de #402 permanecen incorporados.

Esta comprobación acredita integración de Git, no compatibilidad funcional completa.
No se repitieron Maven, verify, Checkstyle/PMD ni cobertura: siguen pendientes por
instrucción humana. Sin push, edición de PR remota, despliegue o cambios del servidor.
