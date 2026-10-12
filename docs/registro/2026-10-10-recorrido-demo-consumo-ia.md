# Recorrido de la demo de consumo y costo de IA (HU H, Taiga 7815)

- **Fecha:** 2026-10-10.
- **Qué se recorrió:** [`lab/consumo-ia-demo/`](../../lab/consumo-ia-demo/index.html) contra un `llm-service` real
  (compose `consumo-ia-demo` sobre `compose.yaml`, proveedor fake, Postgres y Kafka locales) con el sembrado de
  [`seed.sql`](../../lab/consumo-ia-demo/seed.sql). Guía de uso: sección «Demo del consumo y costo de IA» de
  [07-laboratorio-integracion-local](../02-arquitectura-y-plataforma/07-laboratorio-integracion-local.md).
- **Cómo:** pestaña del navegador integrado de Claude Code apuntada a `http://localhost:8093`; las acciones se
  ejecutaron con un script de JavaScript sobre la página (clics y formularios simulados), no a mano, y se tomaron
  capturas. Proyecto de Docker aislado (`consumo-test`), con una base descartable.
- **Repetición:** el recorrido se hizo tres veces. Las dos últimas fueron de punta a punta sobre una base nueva, sembrada
  por el servicio `consumo-ia-seed` del compose (arranque desde cero: 81 a 92 s) con el `seed.sql` definitivo; la última
  incluye los ajustes de la revisión contra la historia (paso de 0,01, aviso de rango sin datos y el dominio
  `open_answer_grader` en el sembrado).
- **Estado de este documento:** evidencia de quien implementó; falta que una persona repita el recorrido a mano.

## Casos pedidos por la historia

| Caso | Resultado | Evidencia |
|---|---|---|
| **Éxito** en las cinco vistas de administración y la del profesor | Cargan con datos reales del servicio y sin texto roto (`null`, `undefined`, `[object]`) | [Resumen](consumo-ia-demo/01-resumen.jpg), [Proveedores](consumo-ia-demo/02-proveedores.jpg), [Dominios](consumo-ia-demo/03-dominios-detalle.jpg), [Evolución](consumo-ia-demo/04-evolucion.jpg), [Usuarios](consumo-ia-demo/05-usuarios.jpg), [Profesor](consumo-ia-demo/06-profesor-busqueda-garcia.jpg), [Evolución sin datos](consumo-ia-demo/10-evolucion-sin-datos.jpg) |
| **403** sin identidad ADMIN (CA5) | Con «Sin rol ADMIN», Resumen, Proveedores, Dominios, Evolución y Usuarios muestran `Acceso denegado` (`status 403`, `error forbidden`) con Reintentar y sin quedar en blanco. Forzar `X-User-Roles: ADMIN` desde el cliente también devuelve 403: el borde lo sobrescribe | [403](consumo-ia-demo/08-error-403-sin-admin.jpg) |
| **5xx / servicio caído** (CA6) | Con `llm-service` detenido el borde responde 502 y **las seis vistas** muestran «El servicio respondió HTTP 502 sin ProblemDetail», el `X-Request-Id` y Reintentar, sin quedar en blanco. Al reiniciar el servicio, Reintentar recupera la vista | [502](consumo-ia-demo/09-error-502-servicio-caido.jpg) |

## Criterios de aceptación

| CA | Estado | Cómo se comprobó |
|---|---|---|
| CA1: un comando levanta la demo y hay subnavegación entre las cinco vistas | Cumplido con salvedad | `up -d` del compose levantó y la página respondió. Con imágenes ya construidas: **68 s** con volumen existente y **92 s** desde cero (base nueva y sembrada), hasta que el borde devolvió datos. La historia pide menos de un minuto; el primer arranque construye `llm-service` y tarda varios minutos |
| CA2: «Incluir cursos sin IA» cambia las cifras y está apagado por defecto | Cumplido | Costo del mes 5,0225 USD por defecto y 6,2868 USD con el selector; la comisión B (sin IA) solo aparece con el selector |
| CA3: estados cargando, vacío y error | Cumplido | «Cargando…» mientras espera; error con `ProblemDetail`; «Sin datos» con la base vaciada en Resumen, Proveedores, Dominios y Usuarios, y en Evolución con un rango sin consumo (el servicio devuelve puntos en cero y la página lo avisa). En Profesor la lista sale del padrón aun sin datos |
| CA4: buscar alumno, asignar un monto decimal y repartir el mismo monto a varios | Cumplido | Ver Escenario 2 |
| CA5: sin ADMIN, 403 sin romperse | Cumplido | Ver tabla anterior |
| CA6: servicio caído, error y Reintentar, sin quedar en blanco | Cumplido | Ver tabla anterior |

## Escenarios BDD

- **Escenario 1 (Dominios):** el ranking por costo muestra `tutor` primero (1,5375 USD, 31 %) entre nueve dominios; al
  elegir un dominio se ve su detalle con modelos, latencia p50/p95 y errores.
- **Escenario 2 (Profesor):** se busca «garcia» (3 de 12 alumnos), se seleccionan los tres y se asigna 0,10 USD. El
  asignado pasó de 14,0000 a 14,3000 USD y el disponible de 4,0000 a 3,7000 USD, sin superar el total de 18,0000.
- **Escenario 3 (servicio detenido):** al recargar con el servicio detenido aparece el error con Reintentar.

## Lo medido por tarea

| Tarea | Verificación |
|---|---|
| 7832 sembrado | `seed.sql` es idempotente (una segunda ejecución, tras vaciar las tablas, volvió a sembrar bien y la repetida no duplicó) y lo corrió `consumo-ia-seed` (salida 0). Nueve dominios (todos menos `unattributed`) y tres meses (6,4975 / 5,5487 / 5,0225 USD). Cifra de control del mes: 5,0225 USD en 166 llamadas, igual que el Resumen en todas las corridas |
| 7834 borde e identidad | Tres identidades por prefijo; el navegador no puede forzar el rol (probado con `X-User-Roles` y `X-Principal-Type` enviados a mano) |
| 7836 página base | Subnavegación, selector de cursos sin IA (cambia el parámetro y las cifras), estados |
| 7839 Resumen y Proveedores | Barra de uso por proveedor; carga de fondos con `Idempotency-Key`: sube el aportado de openrouter de 20 a 25,5 USD; repetir la clave con otro monto da `409 idempotency_conflict` |
| 7841 Dominios y Evolución | Cambio de granularidad (día 11 puntos, semana 2, mes 1) y de dominio; un «Desde» de más de 12 meses da `422 invalid_parameter` |
| 7842 Usuarios | Pestañas, filtro por curso, tamaño de página, paginación (12 elementos en 3 páginas de 5), búsqueda por nombre en la página y total del curso; bajar el total por debajo de lo asignado da `422 invalid_amount` con `minimum_usd`. La búsqueda filtra solo la página mostrada |
| 7844 Profesor | Indicadores total/asignado/disponible, búsqueda por nombre, legajo o correo, campo con paso de 0,01 (flechas ↑↓ y botones −0,01/+0,01, con piso en cero) y botones +0,10/+0,50/+1, asignación individual y masiva; un monto menor a lo consumido da `422` con `minimum_usd`; uno que excede la bolsa da `409 budget_exceeded` con `available_usd` |

## Lo que no se pudo verificar o difiere

- **Suma de la serie:** el servicio redondea cada punto a 4 decimales, así que la suma puede diferir del total en el
  último decimal según cómo caigan las fechas. En la primera corrida la serie semanal y la mensual dieron 5,0225 USD y
  la diaria 5,0224; en la repetición (sembrado en otro momento) la semanal dio 5,0224. La página lo advierte. El
  «Costo del mes» del Resumen (5,0225 USD, 166 llamadas) sí coincidió con la cifra de control en las dos corridas.
- **Servicio `minio-init` del compose base:** en las dos corridas terminó con error (carrera con el arranque de MinIO).
  Es previo a esta demo, no la afecta y no se tocó.
- **Arranque de 68 s** en una máquina de desarrollo, por encima del minuto que pide la historia (no se optimizó).
- **Recorrido automatizado:** lo ejecutó un script; falta una pasada manual con teclado y lector de pantalla. Solo se
  comprobó lo básico de accesibilidad (controles reales, nombres accesibles, foco visible, estados con `role`).
- **Búsqueda en Usuarios:** filtra solo la página mostrada, porque el servicio guarda UUID y no filtra por nombre. En el
  Profesor la búsqueda abarca a todos los alumnos del padrón.
- **Dominio `unattributed`:** no está en el sembrado (llamadas anteriores al registro); se ve solo con datos reales.
- **Precondición del arranque:** `scripts/up.sh` exige `LLM_CREDENTIALS_MASTER_KEY` y `SPRING_DATASOURCE_PASSWORD` en el
  entorno o en `.env`; sin ellos el «un solo comando» falla antes de levantar nada.
- **Sin ancho de celular** ni otros navegadores.
- **Courses real:** la membresía se validó contra el mock de la demo (`TEACHER` y `STUDENT`); no contra Courses.
- **Gateway real (tarea G4):** el borde de la demo simula la identidad; no se verificó que el Gateway corporativo
  enrute `llm-service` ni que el ADMIN llegue en `X-User-Roles`.
- **Datos:** todo es sintético; las cifras no representan facturación real. El saldo por proveedor es siempre el
  declarado (`DECLARED_ONLY`).
- **Vista del profesor con «Sin rol ADMIN»:** no devuelve 403 porque usa siempre la identidad del docente; es el diseño.
