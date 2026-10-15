# Sprint 3 — infraestructura económica interna del Gateway

## Alcance y control de ejecución

Incremento en desarrollo, sin activación de cobros ni rutas HTTP nuevas. No constituye una
aprobación de K1, ADR-027, tarifas o pagadores. Las cuentas de curso y alumno son identidades
técnicas; su selección funcional requiere una decisión posterior.

Base comprobada el 15/10/2026: `origin/develop` en
`310ff4be2d30cd070737dbab09a4f32f529a8d05`. Rama aislada:
`feature/s03/llm-s03-ai-gateway-economia-durable`. El checkout
`integration/pr-156-rag`, el laboratorio y los worktrees anteriores se preservan.

La recuperación de #7903 es selectiva: se conservan sus nueve commits en la rama original
(`b6aaaf8fbee5d0086061296277b76fbefc2aee63`). Los dos archivos locales se preservaron adicionalmente
en el directorio común de Git, fuera del árbol versionable. No se importan su V97, los cambios
de Tutor ni OpenAPI. Se reutilizan conceptos de reserva y bloqueo por curso, corrigiendo el
fencing, los estados inciertos y la autorización de cada intento.

## Fases autorizadas

1. F0: aislamiento, baseline, preservación y comprobación de dependencias.
2. F1: identidades, evidencia de uso/costo, estados y puertos internos.
3. F2: persistencia del intento físico antes del despacho, con una única bitácora canónica.
4. F3: ledger lógico, reserva atómica, fencing y cierre idempotente.
5. F4: recuperación, reconciliación interna, métricas y pruebas de fallos.
6. Validación y documentación del incremento; integración funcional separada.

Cada fase registra aquí su evidencia. La guía de ejecución es este documento; los informes
privados no se publican ni se convierten en documentación normativa.

## Dependencias bloqueadas

- **G177 / F5**: #177 introduce un presupuesto agregado por función y día UTC, no solamente
  por corrida. No se implementa otra autoridad persistente para ese recurso. Su HEAD observado
  es `6f7fbeafded2923844ee82c008b367cba1eaef1e`; las migraciones llegan hasta V137.
- **#182**: abierta en `cb0773e2ac8c9a8ec20ad682ba8ec9f7bc994099`. No se copia Vault ni la
  selección administrativa. Las identidades económicas deben sobrevivir al cambio de candidato,
  deployment y credencial; una credencial nunca define por sí sola el pagador.
- **Producto**: tarifas, pagadores, resolución monetaria de incertidumbre y apertura histórica
  requieren aprobación. Ninguna configuración ausente habilita despacho protegido.
- **Integración funcional**: Tutor, material lookup, asignaciones y CourseBudgetService requieren
  autorización específica. El núcleo se demuestra mediante fixtures propios del Gateway.

## Evidencia F0

- Worktree nuevo y limpio desde develop remoto actualizado, sin cambiar ramas anteriores.
- Migraciones de develop hasta V98; #174, #177 y #182 se revisaron para evitar sus versiones.
- Docker Desktop no responde por `dockerDesktopLinuxEngine`. No se inicia ni modifica
  infraestructura. Las pruebas PostgreSQL se escribirán sin declarar garantías empíricas hasta
  ejecutarlas con un motor real.
- Sin proveedores comerciales, push, PR, escrituras de Taiga ni acceso a producción.

## Evidencia F1

- Modelos puros de cuenta, intención, tarifa explícita, claim, estado, uso y precio.
- Puerto de ledger separado de observación física; ambos conservan identidades estables.
- Uso parcial conservado: se guarda el conteo conocido, sin calcular un costo completo.
- Cinco tests de invariantes ejecutados sin fallos; compilación correcta.
- Checkstyle y PMD del módulo app correctos tras ajustar código y documentación.
- No hay selección de pagador, tarifa productiva ni contrato público nuevo.
