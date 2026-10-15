# AI Gateway — cierre del incremento económico durable de Sprint 3

Fecha: 2026-10-15. Épica EP-02. Rama feature/s03/llm-s03-ai-gateway-economia-durable.
Estado: implementación técnica para revisión Draft, flags desactivados; no aprobación de Producto.

## Problema y cambio

El writer legacy registra consumo mediante una cola y mezcla estimaciones con ausencia de datos.
El incremento añade preparación durable anterior al adapter, identidad de intento, evidencia
refinable y un núcleo lógico separado con reserva atómica, fencing e idempotencia. Conserva
ai_call_log como fuente física canónica y las columnas de credencial de #182.

El baseline integrado es develop 74c719b5. V138/V139 de Picco y V140 de Moderación no se modifican;
V141 está propuesta por #187 y las propias son V142/V143/V144. No se importa V97 de #7903.

## Documentación y responsabilidades

- [Arquitectura y once diagramas](../02-arquitectura-y-plataforma/15-ai-gateway-y-economia-durable.md).
- [Invariantes y estado EP-02](../06-operacion-calidad-y-pruebas/04-estado-de-implementacion/ep-02/economia-durable.md).
- [Operación y diagnóstico](../06-operacion-calidad-y-pruebas/04-estado-de-implementacion/ep-02/runbook-ai-gateway.md).
- [Tests y evidencia por corte](../06-operacion-calidad-y-pruebas/04-estado-de-implementacion/ep-02/economia-durable-pruebas.md).

Picco conserva Vault/ABM/selección. Los responsables de cada módulo conservan sus contratos y
funcionalidad. No cambian OpenAPI, AsyncAPI ni producción. Las reglas económicas de pagadores,
tarifas, débitos F7 y apertura histórica siguen pendientes; no se crea un ADR para fingir su aprobación.
ADR-027 conserva su estado documental propio y no se redefine desde este incremento.

## Fuera del cierre

G177/F5, integración funcional de cargos lógicos, piso de asignaciones, Calibración, streaming
administrativo, reportes/débitos F7, activación y despliegue necesitan acuerdos posteriores.
El cierre de esta PR no depende de implementarlos. La auditoría privada no se publica.
Los gates y cualquier fallo externo están en la matriz, sin inferir cierre de historias en Taiga.
