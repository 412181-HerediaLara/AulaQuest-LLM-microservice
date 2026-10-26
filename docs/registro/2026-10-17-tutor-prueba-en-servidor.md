# Tutor — prueba en el servidor del 17/10/2026

Fecha: 2026-10-17. Épica «G03 — Tutor».
Registro de evidencia operativa posterior a la decisión del
[tutor sin IA como modo degradado](2026-10-15-tutor-sin-ia-modo-degradado.md).

## Despliegue observado

La imagen observada tenía el tag `fix-ai-enabled-1bb6e6a`. Ese commit ya contiene el PR #209 y
V156 en el historial de git. No se verificó el contenido de la imagen ni el estado de Flyway en
el servidor: **no se puede afirmar que faltara el código del tutor sin IA**. El interruptor no
apareció en las variables consultadas y no hubo respuestas `origin: rules`; la contingencia no
quedó verificada como activa.

La separación `no_material`/`insufficient`, integrada después por el PR #217, todavía no estaba
desplegada en la instancia probada: sus métricas seguían usando `result="empty"`.

## Resultados de disponibilidad

Se registraron cinco respuestas `200`, `state: unavailable`, `origin: unavailable` y
`incident_reason: provider_unavailable`:

- **Una por plazo agotado (F1).** El clasificador registró 1616 ms y dos intentos; la invocación
  del tutor registró un timeout de 94 ms y el Gateway informó `DEADLINE_EXHAUSTED`. El pedido
  completo tardó 2597 ms. Los 94 ms son la latencia registrada, no el presupuesto restante medido;
  estos datos no separan exactamente el tiempo de clasificación, espera de material y preparación.
- **Cuatro por capacidad del proveedor.** El Gateway registró `CAPACITY_LIMITED`, HTTP `429` y
  `NEXT_CANDIDATE`; las invocaciones del tutor fallaron en 64 a 68 ms. No se identificó qué cuota
  concreta se agotó ni se observó una señal de breaker abierto en las líneas consultadas.
  Decisión posterior: [segunda cuenta de Groq como respaldo](2026-10-18-tutor-capacidad-groq.md).

## Por qué importa para el tutor sin IA

Estos casos explican para qué sirve el modo degradado: ante fallas del modelo puede ofrecer una
pregunta del catálogo sin otra llamada al proveedor. **No corrige el reparto de plazos ni amplía
la capacidad del proveedor**, y no sustituye el `429` de cuota propia del tutor. Su activación
sigue condicionada a la aceptación de `rules` en Tema 05 y al criterio sobre esos turnos en el
evaluador. La prueba no verificó respuestas del motor de reglas en el servidor.
