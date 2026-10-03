# Handoff US #368 (feature/rubricas-n-dimensiones-scoring)

Se ha completado la refactorización y resolución de los errores críticos de la US #368 que impedían el correcto funcionamiento de las rúbricas modulares de N dimensiones con puntajes decimales.

## Resumen de Cambios

1. **Tipos de datos y truncamiento**: 
   - Se reemplazó `int` por `BigDecimal` en los pesos de las rúbricas y en los cálculos de `AttemptScore` para evitar truncamiento, resolviendo así el error de suma que antes fallaba en pesos como 33.33. 
   - Se actualizó el esquema de la base de datos (migración V45) para que los pesos sean `NUMERIC(5,2)` y los valores sean recuperados usando `getBigDecimal`.

2. **Cálculos y evaluación**:
   - En `AttemptScore`, se ajustó el cálculo matemático para operar puramente con `BigDecimal`.
   - Se modificó `EvaluatorPrompt.Rendered` para utilizar correctamente `systemPrompt` y un mapa inmutable de `BigDecimal` para los pesos.

3. **Flujo y Duplicación de Intentos**:
   - Se implementó la verificación para intentos duplicados directamente al inicio de `AttemptEvaluationService#evaluate()`. Ahora se emite un `LOG.warn` y se descarta silenciosamente sin generar un evento `SCORE_DEFERRED` erróneo, garantizando la idempotencia del lado del consumidor.

4. **Integración con proveedores fakes**:
   - `FakeProviderAdapter` y `FakeModelAdapter` se ajustaron para parsear dinámicamente las claves de dimensión esperadas usando expresiones regulares sobre el prompt y dejar de forzar la devolución en base a cinco claves institucionales. Esto permite superar los tests de flujo modular que eran rechazados por faltante de claves.

5. **Ajustes de Calidad y Pruebas**:
   - Se arreglaron las violaciones de PMD (como `CommentSize` y calificador `java.util.Set` redundante) y Checkstyle (espacios finales, importaciones no utilizadas).
   - Todos los tests de sombra (`ShadowEvaluationRunnerTest`) y calibración (`CalibrationEvaluationRunnerTest`) fueron actualizados para instanciar correctamente las dependencias ante la inyección de rúbricas customizadas y para comprobar correctamente que estas tareas rechazan rúbricas no institucionales (`DEFAULT_INSTITUTIONAL`).

6. **Limpieza de Documentación y Contratos**:
   - Se actualizó `llm-service.asyncapi.yaml` manteniendo `eventVersion` en 1 (cambio aditivo en properties de dimensions) y eliminando las referencias pendientes a la US #369 que ya no son aplicables.

## Bloqueantes y Defectos Conocidos
- Existe un defecto visual con el \	oString()\ de anchors que debe corregirse a futuro.

## Estado Final
- Pruebas unitarias y de integración: 100% verde y funcionales sin fallas ni dependencias truncadas.
- Quality Gates (Checkstyle, PMD, ArchUnit): Limpios.
- La rama local se encuentra completamente lista para el `git push` manual por parte del equipo de desarrollo.
