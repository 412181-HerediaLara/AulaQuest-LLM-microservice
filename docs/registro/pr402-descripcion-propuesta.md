## Description

Tutor valida ahora el sobre económico antes de inicializar la cuenta o conceder crédito.
Precios ausentes, referencias desalineadas y vigencias futuras rechazan la operación sin
cuenta/grant ni despacho. El laboratorio reproduce ADMIN → PROFESOR → ALUMNO → reserva →
consumo → liquidación → replay con PostgreSQL efímero y un proveedor HTTP simulado.

La rama corrige la declaración de exactitud CL100K para GPT-OSS y prepara la matriz de
principal, dos respaldos, clasificador y embedding local. Incluye dos filas de precios
estándar propuestas y cuatro bindings pendientes de cotas y aprobación económica.
BYTE_BPE de Groq continúa bloqueado por evidencia insuficiente del framing; no se inventan
límites ni se usan tarifas sintéticas como valores productivos.

Correcciones de revisión:

- El overlay estático solo monta el archivo. El preflight offline genera un overlay que
  preserva los imports previos y agrega el obligatorio, rechazando fuentes incompatibles.
  Se retiró el patch antiguo que sobrescribía SPRING_CONFIG_IMPORT.
- Se retiró el ejecutor contra la BD compartida: no existen --apply, --expected-image ni
  --approval-reference. La herramienta únicamente valida y genera SQL propuesto offline.
  Una referencia de propuesta no acredita aprobación ni auditoría. La carga real queda en
  el procedimiento autorizado del propietario de datos/Operaciones.
- La evidencia identifica el commit probado y distingue los gates actuales de los registros
  históricos. No se presenta el resultado del árbol original como prueba de este código.

Sin cambios de contratos, esquema, dependencias o reglas de calidad. No se activa ENFORCE,
B8/Mercado, TRACKING, MANAGED, v2 ni multidomain; el servidor permanece sin cambios.

## Related Issue

Conservar la referencia de la issue de economía estudiantil G03 cuando la confirme el equipo.
Esta preparación no crea ni cierra issues ni inventa una vinculación.

## Motivation and Context

Consolidar el cierre técnico en #402 y preparar la operación posterior sin efectos
financieros ante una configuración inválida. La entrada de laboratorio es MockMvc con
fixtures de identidad/pertenencia: no acredita sesiones reales del frontend, Gateway,
Courses o Identity. La ejecución administrativa OFF queda a cargo de las sesiones autorizadas.

## How Has This Been Tested?

Evidencia vigente: [cierre de revisión](https://github.com/2026-P4-BE/tpi-llm/blob/fix/g03-credit-e2e-closure/docs/registro/2026-11-04-pr402-revision.md).

Código probado: `d7dddbca35c90e36f3a6b62bf312a11c592408c7`. El commit documental posterior no modifica el código ejecutado.

- `git diff --check`, `clean compile`, `verify` y `jacoco:report`: aprobados, exit 0.
- Maven: 12.225 tests ejecutados, 0 fallos y 0 errores; 49 omisiones existentes enumeradas
  en la evidencia. Verify completo terminó en 32 min 34 s, sin exclusiones nuevas.
- Checkstyle/PMD y umbrales JaCoCo aprobados. App: 96,078% líneas, 96,414% instrucciones
  y 85,961% ramas.
- TutorEconomicBudgetIT 19/19, EconomicLedgerIT 75/75, CreditMarketChannelIT 31/31 y
  CreditProvenanceIT 66/66, sin fallos/errores/skips en esas clases.
- Tooling offline: 12 tests aprobados, incluidos PostgreSQL efímero y merge real de Compose.
- JAR inspeccionado: scripts y clases del laboratorio ausentes; sin perfil/bypass nuevo.

Los tests Python se ejecutan por separado: Maven/JaCoCo no los incluyen. Comprueban
preservación real de Compose, rechazos/confidencialidad y SQL propuesto con PostgreSQL efímero.
No hay un comando operativo que aplique ese SQL al servidor compartido.

## Checklist

- [x] Revisión propia y pruebas focalizadas de los cambios.
- [x] Documentación operativa actualizada y separación explícita de autorizaciones.
- [x] Sin cambios de contratos, esquema, dependencias o quality gates.
- [x] Develop con #396 integrado; los cambios de Mercado se conservan.
- [x] Gate completo del código corregido acreditado con contadores, omisiones y hashes.
- [ ] Vinculación de issue confirmada por el equipo.
- [ ] Sesiones/cohorte y aceptación frontend reales.
- [ ] Autorización independiente de catálogo, cotas, fondos, corte, diff y ventana operativa.
- [ ] mvn javadoc:javadoc ejecutado.
