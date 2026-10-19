# Tutor — segunda cuenta de Groq como respaldo ante el límite de capacidad

Fecha: 2026-10-18. Épica «G03 — Tutor», US #10762.
Estado: **decidida, pendiente de aplicar en el servidor.** Sin cambios de código, contratos ni
base de datos.

## Por qué

En la [prueba del servidor del 17/10/2026](2026-10-17-tutor-prueba-en-servidor.md), cuatro de las
cinco respuestas «no disponible» fueron HTTP `429` de Groq, clasificadas como `CAPACITY_LIMITED`.
El Gateway decidió `NEXT_CANDIDATE`, pero la invocación falló igual: el tutor tenía un solo
candidato configurado.

El límite de Groq es por cuenta: pedidos y tokens por minuto y por día. Con una sola cuenta,
cuando se llega al tope el tutor deja de responder hasta que el límite se libera.

## Qué ya permite el AI Gateway

Sin código nuevo (ver el [runbook del AI Gateway](../06-operacion-calidad-y-pruebas/04-estado-de-implementacion/ep-02/runbook-ai-gateway.md)):

- El tutor (`ModelFunction.TUTOR`) prueba hasta **3 candidatos en orden** (A → B → C), dentro de
  un único plazo total (`llm.gateway.tutor.max-candidates` y `max-attempts`).
- Un `429` queda como `CAPACITY_LIMITED` y produce `NEXT_CANDIDATE`, sin abrir el breaker.
- La lista se consulta y se reemplaza con `GET`/`PUT /api/llm/model-assignments/TUTOR/candidates`,
  sin reiniciar el servicio.
- Los candidatos tienen que usar **credenciales distintas** (`ModelAssignmentService`, ADR-027),
  no proveedores distintos: una segunda key de Groq de otra cuenta es válida.
- Un `429` vuelve en decenas de milisegundos (64 a 68 ms en la prueba), así que pasar al
  candidato B casi no consume el plazo del tutor.

## Decisión

Sumar como **candidato B** del tutor un deployment con una key de **otra cuenta de Groq** y el
mismo modelo del candidato A. El candidato A sigue siendo el principal.

## Opciones evaluadas

| Opción | Resultado |
|---|---|
| Segunda cuenta de Groq como candidato B | **Elegida:** sin costo, sin código y con el mismo modelo, así que la calidad de las respuestas no cambia |
| Otro proveedor como candidato (Gemini, Anthropic u otro compatible con OpenAI; los módulos `provider-*` ya existen) | Posible a futuro como candidato C: no depende de Groq, pero requiere otra cuenta y las respuestas pueden variar de estilo |
| Plan pago de Groq | Descartada por ahora: tiene costo y sigue habiendo un solo candidato |
| Repetir la misma key como respaldo | No sirve: comparte el mismo límite. Además la validación la rechaza |

## Cómo se aplica

1. Generar la key en la consola de Groq de la segunda cuenta.
2. Cargarla en el Vault de la plataforma (ADR-027). La key nunca va al repositorio, a Taiga, al
   chat ni a los logs.
3. Crear el deployment con el mismo modelo del tutor.
4. Armar la lista con `PUT /api/llm/model-assignments/TUTOR/candidates` (A principal, B la cuenta
   nueva). Requiere el scope `llm.model-assignment.manage`.
5. Verificar con `GET /api/llm/model-assignments/TUTOR/candidates` y una prueba corta. La métrica
   `llm.gateway.routing.failovers` muestra cuándo se usó el respaldo.

## Límites

- Si las dos cuentas llegan al tope al mismo tiempo, vuelve el «no disponible».
- Cada cuenta tiene su propio breaker (HU 10086), pero ante una caída general de Groq fallan las
  dos. Para ese caso el respaldo útil es otro proveedor (la opción del candidato C).
- No corrige la falla por plazo agotado del clasificador (F1 de la prueba); eso va en la US
  #10761.
- El clasificador del tutor (capa 4) no usa esta lista de candidatos. Si también recibe `429`, se
  analiza aparte.
- No sustituye el `429` de cuota propia del tutor (15 mensajes por desafío, 60 por día), que es un
  límite por alumno y no del proveedor.

## Qué no cambia

Contratos con otros equipos, base de datos, código y lo que ve el alumno. El interruptor del
tutor sin IA sigue apagado.
