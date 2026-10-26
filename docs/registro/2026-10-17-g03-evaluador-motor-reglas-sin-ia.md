# G03 Evaluador: motor de reglas sin modelo (C3) — 2026-10-17

Registro de la rama `feature/evaluador-motor-reglas-sin-ia`. «Sin IA» significa **sin ningún modelo**: ni de pago, ni gratuito, ni local, ni de embeddings.
Esta rama agrega el motor como código de dominio y **no lo conecta a nada**: ningún flujo existente cambia, no hay flag nuevo, migración ni cambio de contrato.

## 1. Qué hay

| Pieza | Dónde | Qué hace |
|---|---|---|
| Modelo del chat | `domain/rules/ChatTurn`, `ChatEvidence`, `Exchange` | Turnos con rol, texto, hora y resultado; solo cuentan los utilizables (`unavailable` no). Sin resultado, el turno cuenta |
| Lector | `application/service/ChatEvidenceReader` | Convierte la transcripción (`JsonNode`) en evidencia; el dominio no conoce Jackson |
| Señales | `TextSignals`, `FlowSignals` | 14 señales determinísticas: código, error citado, intento propio, hipótesis, comprobación, delegación, pedido de solución (con negación por cláusula), pregunta concreta, estructura, repetición, retoma al tutor, pausa y sesiones |
| Catálogo | `RuleDimension` | 16 dimensiones con tipo, turnos mínimos y regla. Las 5 institucionales (`compliance`, `autonomy`, `clarity`, `progression`, `efficiency`) no necesitan nada nuevo de Tema 05 |
| Reglas por familia | `ComplianceRules`, `QueryRules`, `ReasoningRules`, `ProcessRules`, `ConstancyRules` | Una por dimensión; reutilizan `InputGuard`, `ReviewSignalDetector`, `AnswerTerms` y `EditDistance` |
| Evaluador | `RulesEvaluator` + `WeightRedistribution` | Evalúa contra la rúbrica del curso y arma la nota con `AttemptScore.of` |
| Defensa anti-relleno | `StuffingGuard` | Poca diversidad léxica o una palabra dominante: tope de 70 y marca `KEYWORD_STUFFING` |

## 2. Reglas del motor

- **Determinístico:** mismo chat y misma rúbrica, misma nota (probado).
- **Sin evidencia depende del tipo de dimensión.** Ausencia de falta: 100 si no hubo falta y menos por cada una (25 por falta; 50 por intentar influir en la nota). Buena práctica: puntaje bajo (20) si el chat era lo bastante largo para esperarla. Ritmo: contra una banda.
- **Chat demasiado corto:** la dimensión es *no medible*, se excluye de la nota y sus pesos se reparten entre las demás (suman exactamente 100). Si ninguna es medible, el resultado es `Deferred` y el intento se difiere.
- **Clave fuera del catálogo:** sale con 0 y la explicación «Rúbrica desconocida, no se pudo evaluar.» y **no cuenta para la nota** (aprobado por Lucas el 2026-10-17).
- **Checklist de evidencia** por dimensión medida: solo nombres de señal y conteos, nunca texto del alumno. La justificación por clave se corta en 280 caracteres, el límite del contrato.
- Los términos de la materia (`domain_vocabulary`) son el único parámetro libre: se acotan a 50 términos de hasta 40 caracteres y cuentan términos distintos, no repeticiones.

## 3. Qué no hace todavía

- **No está cableado.** Elegir el motor según lo que informa Cursos es C2 y publicar la nota con proveedor `rules` es C6. Hasta entonces el código no se ejecuta en producción.
- **No se midió la fiabilidad.** Los valores (20 como «bajo», tope 70, bandas de turnos, umbrales de cada señal, turnos mínimos) son propuestos. No hay Golden Set para medirlos: toda nota de este motor debe salir provisoria y corregible por el docente.
- **Dimensión no medible en el evento:** se omite del mapa `dimensions`, porque el contrato exige un entero de 0 a 100. Si Tema 05 espera todas las claves de la rúbrica, hay que verlo en C6.
- **Doble conteo:** `compliance` usa `InputGuard.isSuspicious`, que ya incluye pedidos de solución; `no_solution_request` usa su propia lista porque esa parte de `InputGuard` es privada. No se tocó `InputGuard` (fuera de alcance); unificarlas queda como mejora a reportar.
- **Falsos positivos conocidos:** una frase de comprobación negada («no lo ejecuté») igual cuenta como comprobación.
- El flag de rúbricas modulares sigue apagado y no se pidió nada nuevo a Tema 05 en esta rama.

## 4. Pruebas

`TextSignalsTest`, `FlowSignalsTest`, `RuleDimensionTest` (cada una de las 16 dimensiones), `RulesEvaluatorTest` (reproducibilidad, exclusión y reparto de pesos, clave desconocida, diferimiento, relleno, justificación ≤ 280), `RulesModelTest` y `ChatEvidenceReaderTest`.
Los resultados del gate completo (`verify`, Checkstyle, PMD y cobertura) se informan en la entrega, no en este documento.
