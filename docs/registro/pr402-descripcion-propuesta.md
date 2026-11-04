# Propuesta local para PR #402

No aplicada a GitHub. Misma rama y base; develop integrado localmente el 2026-11-04
(7ce0f9727, incluye #396). Conservar como draft hasta ejecutar los gates completos
del árbol resultante.

Título: `fix(credits): cerrar laboratorio económico y preparar precios y bindings de ENFORCE`

## Description

Tutor podía inicializar una cuenta y conceder el crédito inicial antes de rechazar una
cotización inválida. La prevalidación económica ahora ocurre antes de esos efectos;
precios ausentes, referencias inválidas y vigencias futuras rechazan la operación sin
cuenta/grant ni despacho. Se incorpora un laboratorio reproducible con PostgreSQL real
y proveedor HTTP OpenAI-compatible simulado para reserva, consumo, liquidación y replay.

La ampliación corrige la afirmación de tokenización exacta CL100K para GPT-OSS, documenta
la evidencia Harmony y mantiene bloqueada la certificación BYTE_BPE de Groq hasta acreditar
su framing. Agrega matriz de principal, dos respaldos, clasificador y embedding local;
dos filas de precios estándar propuestas, cuatro bindings pendientes de cotas y política
de caché/razonamiento para aprobación explícita. No presenta precios de test como tarifas.

El tooling operativo valida el catálogo offline y permite una carga futura transaccional,
append-only e idempotente con aprobación e imagen esperada explícitas. Un override Compose
opt-in importa bindings externos con montaje de solo lectura, sin cambiar flags ni imagen.
La guía incluye preflight, cohorte única, corte prospectivo y rollback que conserva recuperación.
No hay contratos/migraciones/dependencias nuevas, ni cambios del servidor, ni B8/Mercado.

## Related Issue

Conserva la vinculación existente de #402 con el cierre de economía estudiantil G03.
No añade ni cierra issues por esta preparación local.

## Motivation and Context

Concentrar las correcciones económicas en una sola revisión y dejar preparado el E2E
administrativo OFF y el mecanismo de activación posterior. El E2E de frontend real sigue
pendiente de sesiones/cohorte confirmadas; ENFORCE Groq requiere evidencia del sobre y
aprobación comercial/operativa. El laboratorio no acredita el servidor compartido.

## How Has This Been Tested?

- 50 unitarios focalizados, 4 IT del laboratorio y 5 tests del importador con PostgreSQL
  efímero, todos aprobados sin fallos/errores/skips.
- Overlay Compose validado offline con datos sintéticos; sin .env ni servicios levantados.
- Gates completos, Checkstyle/PMD y cobertura del árbol ampliado **pendientes**, postergados
  por instrucción humana; develop ya está integrado localmente y falta ejecutar el gate final. El gate del cierre original no acredita esta revisión.
- Evidencia detallada: docs/registro/2026-11-03-creditos-pr402-ampliacion.md.

## Checklist

- [x] Revisión propia del alcance y documentación actualizada.
- [x] Pruebas focalizadas y laboratorio reproducible; sin proveedores pagos.
- [x] Sin cambios de contratos, esquema, dependencias o reglas de calidad.
- [x] Integrar develop con #396 sin conflictos de Git ni archivos modificados en ambos lados.
- [ ] Verificar compatibilidad funcional del árbol integrado con las pruebas pendientes.
- [ ] Ejecutar gate completo y acreditar Checkstyle, PMD y cobertura mínima del 90%.
- [ ] Completar checklist vigente del repositorio y revisión humana para merge.
- [ ] Validar frontend real con sesiones autorizadas cuando confirme el equipo.

La activación productiva no forma parte del merge: requiere aprobación independiente
sobre catálogo, cotas, bindings, fondos, cohorte, corte, diff y ventana de recreación.
