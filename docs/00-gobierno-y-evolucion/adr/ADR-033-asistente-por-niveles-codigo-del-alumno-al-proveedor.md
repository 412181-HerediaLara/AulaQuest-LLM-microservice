# ADR-033 — Asistente por niveles: código del alumno al proveedor y retención

Estado: propuesto con la implementación de `/assistant/steps` (rama `feature/ai-policy-levels`).
Fecha: 2026-11-09.

## Contexto

El tutor socrático nunca envía código del alumno, tests privados, salidas esperadas ni la solución de
referencia al proveedor. Los niveles `ASSISTED` y `AGENT` (política por intento, fijada por el docente y
congelada en el intento) responden dentro del editor y necesitan ver el código del alumno para ayudar:
el contexto llega en los mensajes de `POST /assistant/steps`.

## Decisiones

1. **Código del alumno al proveedor: sí, solo en `ASSISTED` y `AGENT`.** El nivel `SOCRATIC_TUTOR` mantiene
   la regla anterior. El contexto viaja como dato no confiable (`<mensaje_alumno>`, `<contexto_alumno>`),
   con tope de tamaño (`llm.assistant.max-context-chars`), sin etiquetas propias y con credenciales
   redactadas (`SecretRedactor`) antes de salir.
2. **Nunca al proveedor:** `expected_solution`, tests privados y salidas esperadas. `expected_solution` se usa
   solo en memoria para detectar fugas en la respuesta (`revealsExpectedSolution` corre en todos los niveles).
3. **Retención: solo huellas por defecto.** El registro (`assistant_turn`, `assistant_step`,
   `assistant_tool_call`) guarda hashes SHA-256 y tamaños de pedido, respuesta y argumentos de herramientas;
   no guarda prompts, respuestas ni código. De cada bloque de código devuelto se calcula una huella exacta y
   una normalizada (sin comentarios ni diferencias de espacios) para que la plataforma pueda decir después si
   el alumno pegó un bloque devuelto, sin conservar el bloque.
4. **Contenido completo:** guardar texto de prompts o respuestas requiere una decisión nueva y un
   consentimiento explícito; no existe hoy ninguna propiedad que lo active.
5. **Proveedores:** `ASSISTED` y `AGENT` salen por la cadena de `CODE_AGENT`, con breaker, presupuesto y cupos
   propios (breakers, respaldo, ledger, `ai_call_log` con dominio `assistant` y `function_key=CODE_AGENT`); sin
   modelo asignado el agente de código queda deshabilitado y nunca usa los modelos del Tutor. `SOCRATIC_TUTOR`
   sigue por la cadena del Tutor. No hay camino directo a un proveedor.
6. **Multi-tenant:** las tablas nuevas llevan `organization_id NOT NULL` sin valor por defecto y todas las
   consultas filtran por la organización del llamador.

## Consecuencias

- Los alumnos de un curso con `ASSISTED`/`AGENT` aceptan que su código sale al proveedor configurado; el
  consentimiento y su texto los gestiona el servicio de Desafíos Prácticos.
- Cambiar la retención (3 o 4) exige una nueva migración y revisar este ADR.
