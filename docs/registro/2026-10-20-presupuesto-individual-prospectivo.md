# Decisión funcional — presupuesto individual prospectivo de IA

Fecha de registro: 2026-10-20. Fuente: instrucciones y aclaraciones expresas del usuario
en la aprobación del «Plan final — Presupuesto individual y cobro por consumo del AI Gateway».
El usuario comunica las decisiones del líder Facu. Este registro no inventa un acta externa,
firmas ni aprobación institucional; tampoco constituye autorización operativa de despliegue.

## Reglas aprobadas

- Alumno + cohorte identifica un saldo independiente. Bolsa de cohorte como techo; sin
  capacidad la asignación inicial configurable queda pendiente, no se fabrica crédito.
- Inicialización única, sin reinicios mensuales. Asignación existente, incluso cero, excluye
  otro importe inicial. Recarga es incremento manual ADMIN/docente de su propia cohorte.
- Passthrough del costo proveedor, sin margen, por cada intento con costo sustentado,
  incluyendo fallos y failover. Estimaciones ajustables; fallback genérico no es tarifa fiable.
- Flujo de asistencia del alumno incluye clasificador, embeddings/retrieval y generación.
  Ingesta/reindexado corresponden al curso. Moderación de seguridad, evaluación institucional,
  calibración, shadow y mantenimiento no descuentan saldo del alumno.
- Admisión con reservas y mínimo configurado. Costo tardío excepcional se registra completo;
  deuda negativa auditable bloquea nuevas admisiones, sin ocultar gasto ni perdonar incertidumbre.
- Corte prospectivo explícito: conservar asignaciones/débitos conciliados anteriores,
  sin cobrar retrospectivamente filas antiguas ni otorgar un segundo importe inicial.
- Observación primero; enforcement opt-in por cohortes, OFF por defecto. No se fijan montos
  productivos, precios, hosts, secretos ni aperturas reales por esta aprobación.

## Alcance autorizado y entregas

### Ampliación aprobada el 2026-10-21

El usuario aprobó el plan de cierre económico multidominio en una sola rama/PR: contexto
compartido, agente, núcleo RAG, disponibilidad por revisión de credencial, rotación, métricas,
contratos, V166/V167 candidatas y pruebas. La numeración debe comprobarse antes de publicar.
La autorización HTTP estudiantil RAG queda condicionada al acuerdo o merge compatible de #230.
Sin esa condición no se declara habilitada ni completada, aunque el núcleo se valide localmente.

También se autorizó mantener Taiga #170 con estados, comentarios y correcciones propias de
descripción expresamente aprobadas por fila. No se autorizan cierres antes del merge,
reasignaciones ajenas ni cambios de requisitos oficiales. Crear tareas requiere una herramienta
MCP expuesta: el permiso add_task del usuario no reemplaza esa capacidad.

Este registro conserva el origen en instrucciones del usuario, que comunica el acuerdo del equipo;
no acredita acta, firma institucional, despliegue ni aceptación de contratos por otro equipo.

Se autoriza ampliar el ledger existente, nuevas migraciones aditivas y los cuatro contratos
financieros descritos en OpenAPI, con ADMIN/docente de cohorte/alumno propio. No se crea
otra autoridad F5/G177 ni wallet. Primera PR: presupuesto, liquidación y Tutor vertical.
Segunda PR después de su merge: otros dominios y disponibilidad económica compartida.

Fuentes canónicas de implementación y operación:

- [Economía y runbook](../06-operacion-calidad-y-pruebas/04-estado-de-implementacion/ep-02/economia-durable.md).
- [Contrato Back Office](../contracts/equipos/tema-12-consumo-ia-pantallas.md).
- [Arquitectura](../02-arquitectura-y-plataforma/15-ai-gateway-y-economia-durable.md).

La conformidad previa de Back Office fue sobre informes, no las nuevas APIs financieras.
Restan monto/mínimo concretos, verificación de tarifa/destino, coordinación de migraciones,
versión realmente desplegada, todos los escritores actualizados y E2E en entorno autorizado.
