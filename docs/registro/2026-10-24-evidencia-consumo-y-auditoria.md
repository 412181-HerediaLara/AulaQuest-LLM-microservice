# Correcciones de evidencia, catálogo, consumo y auditoría

Referencia: PDF de correcciones del 23/10 y planilla de reparto. Los números
no coinciden entre fuentes: la correspondencia se hace por título.

| Planilla | PDF | Entrega |
| --- | --- | --- |
| T04 | T04, interacciones elegibles | Mínimo seguro: sin muestras |
| T10 | T10, bases DEMO/E2E | Excluir los dos nombres exactos del catálogo base |
| T11 | T12, permisos de pendientes | Pospuesta por indicación del solicitante |
| T19 | T20, clasificación de consumo | Membresía real de Cursos |
| T20 | T21, telemetría y lecturas | Métricas y auditoría de lecturas |

## Evidencia real: limitación constatada

Se eliminaron las conversaciones y los datos personales inventados de
EligibleInteractionsService. La alternativa mínima segura del PDF devuelve
un catálogo vacío y 404 en la vista previa. Conserva autenticación y autorización
de cohorte en el controller.

La propiedad llm.golden-set.eligible-interactions-enabled=false hace explícito
este estado. Activarla sin una fuente real devuelve un error de dependencia,
nunca muestras.

La variante ideal del plan queda pendiente: llm.conversations solo conserva
challenge_id, título y metadatos; llm.messages conserva turnos, pero no el
enunciado original. El puerto de Desafíos disponible lista id, título y estado,
tampoco enunciados. No se presenta el título como enunciado ni se crea una
migración o contrato nuevo. Para publicar conversaciones reales se necesita
acordar una fuente de contexto real del desafío.

## Catálogo institucional

golden-sets/base-versions excluye únicamente:

- DEMO · Golden Set institucional (no certifica)
- Golden set de prueba E2E del calibrador (sintético, 16/10)

No se borran registros ni referencias históricas. Un nombre legítimo que
contenga palabras como E2E o demostración sigue visible. Las APIs y el modelo
de respuesta conservan su forma.

## Consumo por rol

La base agrega consumo y última asignación por pareja usuario/cohorte, sin
clasificar por dominio ni por dinero asignado. La aplicación lee el roster de
cada cohorte candidata una vez por solicitud (CourseRosterPort, `GET
/api/course/course-cohorts/{id}/participants` en páginas de 100), filtra por rol
real, calcula el total y finalmente pagina, manteniendo el orden por costo e ids.
Del roster solo se toman usuario y rol; nombres y emails se descartan.

Se normalizan los alias existentes de alumno y docente. El rol histórico
informado por Cursos se usa aunque su matrícula ya no esté activa; esto no
otorga permisos de acceso. Un rol no reconocido no se asigna a una pestaña, y
tampoco quien no figura en el roster (ex-miembro) ni los usuarios de una cohorte
inactiva (Cursos responde 404): quedan fuera de ambas pestañas sin tirar la página.
Una caída de Cursos conserva el error controlado de dependencia, no un listado
vacío exitoso. No se alteran el flag de privacidad ni los importes.

## Observabilidad

- llm.guard.decision{mode,capability,decision} diferencia NO_AI de UNKNOWN
  y observa RAG local sin modificar las decisiones existentes.
- llm.gateway.unattributed{function} permite localizar funciones sin dominio.
- El runner de calibración de compatibilidad declara platform; los productores
  de tutor, RAG, generador, evaluación y moderación conservan su atribución explícita.
- El registro de uso sin parámetro de atribución respeta AiCallScope.
- Las lecturas exitosas de rúbricas, golden sets, agente y auditoría registran
  audit.read mediante AuditLoggingPort antes de serializar la respuesta.
  Solo se guardan actor, ruta parametrizada, recurso, cohorte y trazabilidad.
  No se auditan cuerpos de error ni se copian respuestas, prompts o transcripciones.
  Si no se puede persistir la auditoría, la lectura falla.

No hay cambios en permisos de pendientes, esquemas OpenAPI/AsyncAPI, dependencias,
migraciones ni frontend. Se actualiza únicamente la descripción de clasificación
en OpenAPI y en el contrato de pantallas de Backoffice, que todavía explicaban
la heurística reemplazada.

La proyección de dinero mantiene asignado/restante en cero para docentes aunque
conserven una asignación histórica de alumno, sin modificar el ledger ni el consumo.
El runner de compatibilidad completa el dominio ausente sin sobreescribir el curso,
el usuario ni un dominio que otro productor ya haya declarado.

La vista de consumo conserva su flag de privacidad. Al habilitarla, la clasificación
depende de Cursos y lee el roster de cada cohorte candidata antes de paginar: una
cohorte de 300 alumnos son 3 llamadas, no 300. Sin filtro de curso son tantas
lecturas como cohortes distintas con consumo. Falta verificar en el entorno
compartido que el Gateway enrute la ruta de participantes para M2M.

## Validación

- `mvnw.cmd clean compile`: aprobado sobre la versión final de los cambios.
- Suite focalizada: 77 pruebas, sin fallos, errores ni omisiones. Incluye roles y
  paginación, importes históricos, exclusión exacta de fixtures, ausencia de
  muestras, atribución y restauración del contexto, dominio nulo, métricas
  opcionales y errores HTTP controlados de auditoría.
- `git diff --check`: aprobado.
- Comparación del contrato OpenAPI: solo cambia la descripción de la
  clasificación; las rutas, esquemas, parámetros, respuestas y seguridad
  permanecen iguales a la base.
- Suite unitaria completa de app: 8.174 pruebas, 0 fallos, 0 errores, 15 omitidas.
- `mvnw.cmd verify`: incompleto e interrumpido localmente después de un arranque
  prolongado de ModerationDemoConsoleIT. Resultado parcial de integración:
  990 pruebas, 0 fallos, 0 errores, 7 omitidas. Se observaron timeouts HTTP/JDBC
  en segundo plano y la captura de hilos mostró inicialización Spring/AOP activa.
  No se determinó una causa raíz ni se considera aprobado el gate; debe repetirse.
- `mvnw.cmd jacoco:report`: generado correctamente con los datos disponibles.
  La integración fue interrumpida; esto no sustituye el gate de cobertura completo.
- `javadoc:javadoc`: no ejecutado.

Las pruebas se ejecutan localmente con infraestructura de Testcontainers.
No se realizó un despliegue ni un smoke contra los otros micros compartidos.
Los logs de ejecución se conservan en el espacio de trabajo del chat y el
borrador de descripción del PR enumera resultados y limitaciones.

Durante la preparación del commit se actualizó develop de 982266796 a 6f6887271.
Se resolvieron los conflictos documentales conservando ambos contenidos.
Las cifras de pruebas anteriores corresponden a la base previa a esa actualización;
se requiere repetir la suite completa sobre la base final.

Controles estáticos finales: mvnw.cmd -DskipTests package checkstyle:check pmd:check
terminó con BUILD SUCCESS. No ejecuta pruebas ni sustituye verify.
El reporte JaCoCo parcial informa 78,91 % de líneas, 76,55 % de instrucciones y
75,16 % de ramas; no alcanza el 90 % y debe regenerarse después de completar
la suite sobre la base final. No se modificaron umbrales ni reglas de calidad.
