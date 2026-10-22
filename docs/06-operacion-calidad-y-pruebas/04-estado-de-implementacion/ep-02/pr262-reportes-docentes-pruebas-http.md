# Validación HTTP de reportes docentes y autorización — PR #262

## Alcance y frontera de la evidencia

La PR #262 se integró en develop mediante 4743936c631c361befba66c01ab1d480114ad579.
Estas pruebas complementan sus escenarios MockMvc con requests TCP a un servidor Spring Boot
en puerto aleatorio, serialización JSON real y consultas a PostgreSQL Testcontainers/pgvector.
Se ejecutan las migraciones existentes; no se agregan migraciones ni dependencias.

No es una E2E de plataforma: Courses se sustituye por CourseMembershipPort, los headers se
preparan como entrada confiable de test y las credenciales de prueba usan el almacén local
del perfil test. No demuestra validación JWT/sanitización del Gateway, Vault desplegado,
aceptación de pantallas, facturación comercial ni disponibilidad de un proveedor real.

## Matriz de regresión

| Suite | Evidencia que aporta |
|---|---|
| CourseConsumptionHttpSecurityIT | Identidad ausente, alumno, docente ajeno, permisos de lectura, membresía y caída de Courses, ADMIN y separación de cohortes |
| CourseConsumptionHttpAggregationIT | Conservación de llamadas/tokens/costos entre proyecciones, GLOBAL/COURSE/USER, NULL, modo IA desconocido, fallos y respaldos |
| CourseConsumptionHttpCalendarIT | Bordes UTC, offsets, semana ISO, cambio de año, mes calendario, bisiesto, 366 días y períodos vacíos |
| CourseConsumptionHttpValidationIT | Binding de filtros, límites, campos de ProblemDetail, entradas con forma de inyección y rechazo antes de SQL |
| CourseConsumptionHttpAuditIT | Actor, correlación, filtros normalizados, orden auditoría/lectura y fallos cerrados sin exposición de diagnósticos |
| CourseBudgetHumanHttpJourneyIT | ADMIN fija bolsa, docente reparte, lectura posterior, replay/conflicto, permisos revocados y rechazo atómico de alumnos ajenos |
| TeacherModelChainHttpRegressionIT | Tres credenciales distintas, prioridades repetidas/fuera de rango, orden de respaldos, ownership y conservación de cadena tras rechazo |
| CourseConsumptionHttpWireContractIT | Tipos JSON y nombres snake_case del contrato consumidor, vacíos, dominio null y ausencia de datos personales/financieros |
| CourseConsumptionHttpServiceCompatibilityIT | Equivalencia humana/M2M autorizada, membresía, lectura sin escritura y auditoría del usuario delegado |
| CourseConsumptionHttpVolumeIT | Totales mayores a 32 bits, más de 100 intentos, cohorte ajena con volumen, muchos NULL y precisión persistida |
| CourseConsumptionTemporalPolicyTest | Cambio de día/semana/mes con reloj fijo, zonas del servidor y transición parcial/final sin modificar importes |

## Decisiones del harness

- Cada escenario genera cohortes y usuarios propios: no limpia ni trunca tablas compartidas.
- Los eventos sintéticos se insertan solo en la base efímera de LLM, con timestamps explícitos.
- Ninguna prueba consulta bases de otros servicios ni llama proveedores pagos.
- El cliente HTTP no reintenta automáticamente un 503: una invocación representa una petición.
  Así se puede exigir una auditoría por petición y comprobar el orden de los efectos.
- Los escenarios negativos parten de una cadena válida o alumnos válidos, para que otra regla
  no oculte la regresión de autorización o de prioridades que se intenta detectar.
- Los cálculos esperados se fijan desde los datos de prueba, sin obtenerlos del servicio bajo test.
- Se conservan los costos desconocidos en NULL; el formato público de cuatro decimales se
  comprueba separado de la precisión persistida. Un cero informativo no acredita gratuidad.
- No se fijan límites de tiempo de rendimiento dependientes de la máquina de CI.

## Ejecución local

Requiere Java 21 y Docker disponible. Desde la raíz:

```text
./mvnw -B -pl app -am test \
  -Dtest=CourseConsumptionHttp*IT,CourseBudgetHumanHttpJourneyIT,TeacherModelChainHttpRegressionIT,CourseConsumptionTemporalPolicyTest \
  -Dsurefire.failIfNoSpecifiedTests=false
```

Las clases terminadas en IT participan además de la verificación de integración configurada
en el repositorio. Los reportes XML de Surefire/Failsafe identifican cada caso parametrizado.
Para el gate final se mantienen git diff --check, clean compile, verify y jacoco:report,
sin modificar exclusiones, reglas o umbrales de calidad.

## E2E desplegada que sigue siendo necesaria

1. Confirmar el SHA desplegado de LLM, Gateway, Courses y frontend.
2. Entrar como docente autorizado, docente de solo lectura, docente ajeno, alumno y ADMIN.
3. Verificar que el Gateway derive identidad desde la sesión y reemplace headers del cliente.
4. Consumir resumen, dominios y evolución con dos cohortes y filtros UTC conocidos.
5. Comprobar que la pantalla preserve estimated, errores 401/403/422/503 y estados vacíos.
6. Crear una asignación individual y masiva, reintentar con la misma clave y rechazar escritura
   de solo lectura; comparar lectura posterior y auditoría.
7. Elegir principal/respaldos autorizados y rechazar prioridades duplicadas sin alterar la cadena.
8. Registrar request-id, rol, cohorte sintética, HTTP esperado/real y evidencia sin secretos.

Estas pruebas no habilitan cobros, no resuelven F5/F7 y no sustituyen aprobaciones operativas.
