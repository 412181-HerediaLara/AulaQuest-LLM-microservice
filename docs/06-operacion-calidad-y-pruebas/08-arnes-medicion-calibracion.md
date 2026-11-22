# Arnés de medición de calibración (WS-J)

> **Evidencia histórica:** las mediciones y configuraciones de este documento corresponden a sus fechas y no certifican el equipo ni la configuración actuales. Para la evidencia reciente consultá los informes fechados de mediciones.

Estado: **arnés listo para las tandas reales y verificado con el proveedor falso** (variante skills real, anclas obligatorias, referencias de ruido automáticas, 4 sets, checkpoint con referencias). Están el IT `CalibrationHarnessRunner` (cola real, `CalibrationRunWorker`, `RealCalibrationExecutor`), el checkpoint reanudable y el reporte. El screening real ya se corrió (ver «Resultados del screening»); la final de 100 corridas también se corrió (ver «Resultado de la final (2026-11-17)»).

## Qué mide

- Meta: como mucho 3 % de calibraciones fallidas (decisión del usuario del 2026-11-17). Se demuestra con **100 corridas sin falla** o **160 con a lo sumo una** (cota superior de Clopper-Pearson al 95 % menor o igual a 3 %). Ver `HarnessStatistics`.
- Cuenta como falla: falla técnica (timeout, 429, JSON inválido, `finish_reason`, tope de tiempo) y falso negativo por ruido (un set de ruido puro que termina rechazado).
- No cuenta: el rechazo legítimo, cuando el modelo discrepa del docente en sets TEACHER.

## Código (solo `src/test`, no cambia producción)

| Clase | Rol |
|---|---|
| `harness/HarnessStatistics` | Cota superior, mínimo de corridas |
| `harness/NoiseGoldenSetBuilder` | Set de ruido puro: referencia = mediana de corridas previas, `score_source = MODEL_ACCEPTED` |
| `harness/HarnessReportWriter` | Reporte Markdown por variante (no escribe archivos) |
| `harness/HarnessGenerated` | Modo generated: pedido de la propuesta, bundle con referencia TARGET y cuentas (sesgo, MAE, casos sobre 10) |
| `harness/HarnessGeneratedReport` | Sección del reporte del modo generated |

## Golden sets

- 4 sets en `app/src/test/resources/harness/set-*.json`: `course-recursion` y `course-normalizacion` (curso), `challenge-busqueda-binaria` y `challenge-pila` (desafío). Salen de los bundles de ejemplo y de `agent-runs` (`app/src/test/resources/bundle/`).
- **Cinco casos por set en esta medición histórica.** El límite vigente del bundle es 12 (`RubricBundle.MAX_CASES`); no extrapolar a la configuración actual los límites que regían al medir.
- **Anclas obligatorias (decisión del usuario).** Todas las dimensiones de todos los sets llevan los tres niveles (conducta, ejemplo y nota de referencia). No hay variante sin anclas; `harness.variant` rechaza `anclas=no`. `HarnessGoldenSetsTest` lo verifica.
- Cada corrida crea el borrador con `POST /calibration-bundles` y lo lanza con `POST /calibration-drafts/{id}/runs`, el camino real del docente. Las corridas medidas rotan los sets (la corrida i usa el set `(i-1) mod 4`).
- Sets de ruido puro (`harness.golden=noise`, por defecto): antes de medir una variante, para cada set el arnés hace **K=3 corridas de referencia** (`harness.referenceRuns`) con el mismo modelo y la misma variante. La nota de referencia de cada caso y dimensión es la **mediana** de esas corridas, con `score_source = MODEL_ACCEPTED` (`NoiseGoldenSetBuilder`). Esas corridas no cuentan en la medición, pero **sus llamadas cuentan en el tope**. Se guardan en el checkpoint (`references`) y al reanudar no se recalculan. Miden falso negativo por ruido, no sesgo.
- Si una referencia queda incompleta (falla técnica), se reintenta hasta 2·K intentos por set y variante; pasado eso, la tanda corta con un mensaje.
- Sets TEACHER (`harness.golden=teacher`): conservan las notas del docente del bundle; sirven para el acuerdo real con el docente.

## Variante skills

- `skills=si`: el bundle lleva una skill en línea (`harness/skill-tutoria-socratica.md`, unos 2.100 caracteres de Markdown) que queda adjunta al borrador y viaja en el prompt de evaluación.
- `skills=no`: el bundle no lleva ninguna skill.
- No es una etiqueta: con el proveedor falso el arnés cuenta, por corrida, cuántos pedidos recibidos llevaban la marca de la skill (`HARNESS-SKILL-MARK-7F3A`) y falla la corrida (`HARNESS_ERROR`) si con `skills=no` llega alguno o si con `skills=si` llevan la marca menos de la mitad (la medición del efecto del paquete agrega, a propósito, una pasada sin paquete por caso, que no lleva la skill; por eso con `skills=si` el resultado típico es `skills 10/20`). El resultado queda en el checkpoint (`promptCheck`, por ejemplo `skills 15/15` o `skills 0/15`).

## Credencial

- Variable de entorno `OPENCODE_API_KEY` (nombre del catálogo de opencode). Nunca se imprime ni se commitea.
- Hoy la key local está en `~/.local/share/opencode/auth.json` (entrada `opencode-go`). No se lee desde el arnés.
- El arnés la guarda cifrada con `LLM_CREDENTIALS_MASTER_KEY`, solo con perfil `test`.

## Cómo correrlo

- IT gateado: `-Dharness=true`. Su nombre (`CalibrationHarnessRunner`) no entra en los patrones `*IT` ni `*Test`, así que `mvn verify` no lo levanta. La lógica está en `CalibrationHarnessSupport`, que también usa `HarnessTeamFakeIT` (el equipo con el proveedor falso, sin `-Dharness`).
- Parámetros (`-D`): `harness.model`, `harness.variant` (`all` = skills=si y skills=no, o `skills=si;skills=no`; con `golden=generated` también `rehearsal=N` y `targets=exact|levels`, ver «Mejoras del generador de casos»), `harness.runs` (corridas por variante hasta completar), `harness.maxCalls`, `harness.provider` (`fake|real`), `harness.golden` (`noise|teacher|generated`), `harness.generatedSets`, `harness.checkpoint`, `harness.sets`, `harness.referenceRuns`, `harness.reportDir`. Para medir al equipo completo: `harness.team`, `harness.modelB` y `harness.modelArbiter` (ver «Equipo completo: A, B y árbitro»).
- Tandas de 30 a 45 min bajo `~/.local/bin/tpi-limited`, reanudables con checkpoint en `~/wt/ws-j/.harness/checkpoint.json` (ignorado por git). Nunca en `/tmp`. Reanudar es volver a lanzar con el mismo checkpoint: cada variante sigue desde su última corrida.
- Un 429 sostenido (los reintentos agotados en 2 corridas seguidas) detiene la tanda, deja el checkpoint y escribe el motivo en el reporte.
- Estado de una corrida: `PASSED`, `FAILED_VERDICT` (la run termina `FAILED` con `PAR14_NOT_MET`) o `FAILED_TECHNICAL` (`FAILED` con cualquier otro código). Un `FAILED_VERDICT` sobre set de ruido cuenta como falso negativo.
- Las llamadas se cuentan desde `llm.ai_call_log` (el usage log en memoria del gateway no ve el camino de calibración).
- Prueba con el proveedor falso: `-Dharness.provider=fake`, con `harness.fake.noise`, `harness.fake.rateLimit`, `harness.fake.empty` y `harness.fake.length` (porcentajes) para forzar fallas.
- Con `provider=real` la credencial sale de `OPENCODE_API_KEY` y el endpoint es `https://opencode.ai/inference/go/openai/v1` con header `x-opencode-session`.

**Sin verificar contra el servicio vivo:** la URL y el header `x-opencode-session` de `provider=real` vienen de la documentación del contrato.

## Equipo completo: A, B y árbitro (`harness.team=si`)

Con `harness.team=si` el arnés mide lo que certifica la calibración de un curso: el **equipo** (A = `harness.model`, B = `harness.modelB`, árbitro = `harness.modelArbiter`) y no solo A. Los tres modelos tienen que ser distintos, porque las llamadas de cada miembro se cuentan **por modelo** en `llm.ai_call_log`; el arnés lo valida al arrancar.

| Propiedad | Por defecto | Qué hace |
|---|---|---|
| `harness.team` | `no` | `si` mide al equipo; `no` mide a A solo (las tandas de siempre). |
| `harness.modelB` | `gpt-6-luna` (`fake`: `harness-fake-evaluator-b`) | Modelo del evaluador B. |
| `harness.modelArbiter` | `qwen3.8-flash` (`fake`: `harness-fake-arbiter`) | Modelo del árbitro. |
| `harness.fake.teamDisagree` | `20` | Solo `fake`: % de dimensiones en que B lee otro nivel que A. |
| `harness.fake.teamDoubt` | `25` | Solo `fake`: % de desacuerdos en que el árbitro declara duda. |

**Qué hace el arnés con `team=si`.** Antes de cada corrida da de alta tres despliegues con la **misma credencial** de OpenCode Go y la misma base URL (candidatos en los slots 3, 1 y 2, para que ninguno archive a otro). A queda activo y objetivo de calibración, como siempre. B y el árbitro se asignan a `EVALUATOR_B` y `EVALUATOR_ARBITER` con una fila de `function_model_config` habilitada, que es lo que escribe el alta de un admin (`FunctionModelConfigRepository.upsert`); no se activan como evaluador porque el evaluador activo y el objetivo son únicos. Con `team=no` el arnés borra esas dos asignaciones para que la corrida sea de A solo. Los límites de contexto certificados de los tres vienen del mismo snapshot que ya usaba A (`deployment-capabilities/1`). El alta manual de límites (`feature/tema-07-limites-manuales-modelo`) no está en esta rama: cuando se integre se reemplaza el snapshot por esa alta.

**Razonamiento.** Rigen los defaults de `llm.evaluation-team.*`: B en `medium` y el árbitro en `none`. El reporte los imprime (`razonamiento medium`); para otra cosa se pasa `-Dllm.evaluation-team.evaluator-b.reasoning-effort=...`. A sigue sin razonamiento, como en la calibración.

**Claves del checkpoint.** Con equipo el modelo de la clave es `A+B+árbitro`, así que una tanda con equipo nunca reanuda ni mezcla corridas de A solo. Las llamadas de B y del árbitro cuentan en `harness.maxCalls` y en el cálculo de la referencia de ruido.

**Presupuesto.** Una corrida de 5 casos con acuerdo gasta unas 17 llamadas (A 2 por caso, B 1 y el árbitro 0,4 por caso con el guion del fake); el peor caso son unas 40 (A 5 por caso, B 2 con el reintento por formato y el árbitro 1). Fijar `harness.maxCalls` con eso a la vista.

### Qué suma el reporte

Además de la tabla de siempre, una sección `## Equipo de evaluación` con, **por corrida** (y el total por variante):

- casos con **acuerdo A–B** (`AGREEMENT`): coincidieron de nivel en todas las dimensiones y vale A;
- casos **resueltos por el árbitro** (`CHOSEN`): hubo desacuerdo y decidió citando una regla;
- casos en **duda** (`DOUBT`): alguna dimensión quedó sin decidir y el caso se retiene; también cuenta si B no respondió;
- casos **solo A** (equipo incompleto o sin evidencia; debería ser 0 en estas tandas);
- **llamadas por caso** de A, de B y del árbitro;
- el **efecto** del paquete docente (`ACERCA`, `SIN_EFECTO` o `ALEJA`) si el servicio lo midió en la corrida (`inference_policy.effect.verdict`); sale `—` si la rama no lo trae todavía;
- la **duración** de la corrida.

Las cifras salen de la evidencia que el servicio guarda por caso (`calibration_case_results.output_artifact.team`), no de contar a mano. Cada corrida con equipo deja sus cifras también en el checkpoint (`runs[].team`); las corridas anteriores no las tienen.

### `cases-*.json`: la decisión del equipo por caso

Por cada corrida el arnés escribe en `harness.reportDir` un `cases-<fecha>-<clave>-<n>.json` con `key`, `run`, `set`, `team` y la lista `cases`. De cada caso guarda `modelScores` (la nota final por dimensión) y, con equipo, `status` (`AGREEMENT`, `CHOSEN`, `DOUBT` o `SOLO_A`) y `dimensions`: por dimensión, `resolution` (`AGREED`, `ARBITER_A`, `ARBITER_B`, `DOUBT`), el nivel y el puntaje finales (nulos en duda), la lectura de A y de B (`level`, `score`, `turn`), la decisión del árbitro (`decision`, `side`, `rule`, `reason`) y el `referenceLevel` del docente. No guarda la conversación ni las citas.

### Proveedor falso con equipo

`harness.provider=fake` también soporta el equipo. El fake responde según el modelo del pedido: A y B en el formato `team-1.0` (nivel, puntaje y cita) y el árbitro en `arbiter-1.0`. B se aparta de A por un hash de la dimensión y del caso, no por azar, así que el guion es el mismo en cada corrida; el árbitro declara duda en `teamDoubt` % de los desacuerdos y en el resto da la razón a A (dos de cada tres) o a B citando `rubrica`. Al terminar, el arnés comprueba que las tres funciones respondieron llamadas y que cada corrida trae sus cifras; si no, falla.

Pruebas: `HarnessTeamSupportTest` (propiedades, evidencia, cifras, reporte y checkpoint), `HarnessFakeProviderTeamTest` (el guion del fake contra los parsers del servicio) y `HarnessTeamFakeIT`, que corre el camino completo con `team=si` en fake y verifica el reporte y el `cases-*.json`:

```bash
~/.local/bin/tpi-limited ./mvnw -o -pl app -am test-compile failsafe:integration-test failsafe:verify -Dit.test='HarnessTeamFakeIT' -Dfailsafe.failIfNoSpecifiedTests=false -Djacoco.skip=true
```

La misma verificación con el comando del arnés (sin credencial, 2 sets, con skills):

```bash
~/.local/bin/tpi-limited ./mvnw -o -pl app -am test-compile failsafe:integration-test failsafe:verify -Dit.test='CalibrationHarnessRunner' -Dharness=true -Dharness.provider=fake -Dharness.team=si -Dharness.golden=teacher -Dharness.runs=2 -Dharness.sets=course-recursion,challenge-pila -Dharness.variant='skills=si' -Dharness.fake.rateLimit=0 -Dharness.fake.empty=0 -Dharness.fake.length=0 -Dharness.checkpoint=$PWD/.harness/checkpoint-equipo-fake.json -Dharness.reportDir=$PWD/.harness -Dfailsafe.failIfNoSpecifiedTests=false -Djacoco.skip=true
```

### Tanda real con el equipo

Con `OPENCODE_API_KEY` exportada en la shell (A, B y el árbitro van por OpenCode Go). Sin `harness.checkpoint` ni `harness.reportDir` los defaults apuntan a `ws-j`, así que se fijan:

```bash
~/.local/bin/tpi-limited ./mvnw -o -pl app -am test-compile failsafe:integration-test failsafe:verify -Dit.test='CalibrationHarnessRunner' -Dharness=true -Dharness.provider=real -Dharness.team=si -Dharness.model=deepseek-v4.1-flash -Dharness.modelB=gpt-6-luna -Dharness.modelArbiter=qwen3.8-flash -Dharness.golden=noise -Dharness.variant='skills=no' -Dharness.runs=20 -Dharness.maxCalls=3000 -Dharness.checkpoint=$PWD/.harness/checkpoint-equipo.json -Dharness.reportDir=/home/rcoleman/Compartido-Mac/analisis-calibracion -Dfailsafe.failIfNoSpecifiedTests=false -Djacoco.skip=true
```

Gasta cuota real: no se corre sin una tanda aprobada. Para medir la calibración con las notas del docente en vez de la referencia de ruido, `-Dharness.golden=teacher`.

**Nota sobre el código del servicio.** Armar este arnés destapó un defecto: la calibración con equipo llamaba a B desde otro hilo sin llevar la organización de la llamada, y el gateway rechazaba su key como ajena (`FOREIGN_CREDENTIAL`), por lo que todo caso quedaba en duda con «El evaluador B no devolvió una evaluación válida». `CalibrationTeamEvaluator` ahora propaga el contexto con `AiCallScope.propagate`, igual que las repeticiones de A. `HarnessTeamFakeIT` lo cubre.

## Resultados del screening

Screening real con OpenCode Go, skills=si, 20 corridas medidas por modelo y 0 fallas técnicas en los tres. `deepseek-v4.1-flash` se midió con 3 repeticiones en serie y con 5 en paralelo.

| Modelo y configuración | Aciertos | p50 | p95 | Fallas técnicas |
|---|---|---|---|---|
| deepseek-v4.1-flash, 5 repeticiones en paralelo | **19 de 20** (1 falso negativo) | **181 s** (178 s en el reporte de la tanda) | **306 s** (248 s en ese reporte) | 0 |
| deepseek-v4.1-flash, 3 repeticiones en serie | 18 de 20 (2 falsos negativos) | 301 s | 415 s | 0 |
| qwen3.8-flash, 3 repeticiones en paralelo | 19 de 20 (1 falso negativo, dimensión `estilo` de `set-challenge-busqueda-binaria`) | 199 s | 357 s | 0 |

- `qwen3.8-max` quedó descartado: tarda de 7 a 8 min por corrida, muy por encima del tope de 3 min.
- **Tope de salida:** con 2048 tokens, 13 de 800 llamadas de `deepseek-v4.1-flash` llegaron cortadas por longitud (`finish_reason=LENGTH`, JSON incompleto o vacío). La calibración tiene su propio tope, `llm.calibration.max-output-tokens` (default 4096, rango 512 a 16384, `LLM_CALIBRATION_MAX_OUTPUT_TOKENS`); el evaluador de intentos usa `llm.evaluation.max-output-tokens`, que desde el 2026-11-18 vale 8192 (ver `docs/registro/2026-11-18-evaluador-tope-y-timeout-como-calibracion.md`).
- **Elección:** `deepseek-v4.1-flash` con 5 repeticiones en paralelo. Pasa a ser el default de producción (`llm.calibration.repetitions` y `llm.calibration.parallel-repetitions` en 5). El cupo se sigue reservando por casos × repeticiones, así que cada corrida pasa de 15 a 25 llamadas.
- **Casos en paralelo (`llm.calibration.parallel-cases`, `LLM_CALIBRATION_PARALLEL_CASES`):** con las repeticiones ya en paralelo, los casos de una corrida seguían uno detrás de otro, unos 40 s cada uno con la latencia del proveedor (5 casos × 5 repeticiones: p50 199 s, p95 323 s, por encima del objetivo de 3 min). La propiedad evalúa también los casos a la vez, en hilos virtuales. Default 1 (casos en serie, repeticiones en paralelo), rango 1 a 10; con 5 los casos van a la vez. Las llamadas simultáneas máximas son `parallel-cases` × `parallel-repetitions` (5 con los defaults, 25 con `parallel-cases=5`): si el límite de tasa del proveedor es bajo, conviene bajar alguno de los dos. El cupo se sigue reservando por casos × repeticiones, los reintentos por 429 (`llm.calibrations.rate-limit.*`) valen para cada llamada por separado y el tope de tiempo (`llm.calibration.time-budget-ms`) corta los casos que todavía no llamaron al proveedor. Los resultados, los eventos, la persistencia y el progreso siguen el orden de los casos, no el de terminación. Las primeras 20 corridas con esta propiedad salieron todas aprobadas, con p50 de 94,5 s y p95 de 134,3 s; la medición larga de abajo mostró el costo en falsos negativos.
- **Esfuerzo de razonamiento (`llm.calibration.reasoning-effort`, `LLM_CALIBRATION_REASONING_EFFORT`):** `deepseek-v4.1-flash` razona antes de responder y eso explica los ~40 s por llamada. La propiedad (`none`, `low`, `medium`, `high` o vacío) hace que SOLO las llamadas de calibración manden `reasoning_effort` al proveedor compatible con OpenAI (`CalibrationInferencePolicy.resolve` lo pone en `InferenceSettings`, `CalibrationProviderAdapter.invoke` lo entrega al gateway y `OpenAiCompatibleRequestFactory` lo serializa para gpt-oss y deepseek). Default `none` (decisión del plan del evaluador sostenible): sin razonamiento en la calibración y, por el perfil, en el evaluador; vacío no manda el parámetro. El evaluador de intentos, el moderador y el resto de las funciones no la usan. Con el arnés se mide pasándola como propiedad del sistema: `-Dllm.calibration.reasoning-effort=none`, y se compara contra la corrida sin ella (p50/p95 y falsos negativos). En el copiloto, `none` bajó el turno de 11,5 s a 5,1 s sin respuestas cortadas; la precisión con `none` se mide en la calibración del equipo.

   **Resultado con `parallel-cases=5`:** una tanda repartida en 3 partes simultáneas (110 corridas) dio 107 PASSED, 3 FAILED_VERDICT y 0 fallas técnicas, con p50 de 90 s y p95 de 134 s. La certificación en una sola tanda se cortó a las 39 corridas: 37 PASSED, 2 FAILED_VERDICT y 0 técnicas. Todos los FAILED_VERDICT cayeron en el mismo caso bimodal (`course-recursion`, caso 1, `precision_tecnica`: una parte de las repeticiones pone 50 en vez de 25 y la corrida falla cuando 3 de 5 caen en 50). Se aplicó la regla fijada antes de medir: con 2 fallas o más, el default vuelve a 1. Por eso el default es `parallel-cases=1`, con el que el 3 % quedó certificado (100 de 100 aprobadas, cota 2,95 %; p50 199 s, p95 323 s). La meta de ≤ 3 % de calibraciones fallidas tiene prioridad sobre el objetivo de 3 min; quien priorice el tiempo puede subir la propiedad asumiendo ~3-4 % de falsos negativos.
- **Cambio del set:** casi todos los falsos negativos de los tres modelos cayeron en la dimensión `estilo` de `set-challenge-busqueda-binaria`. Juzgaba código que el evaluador no ve en la conversación alumno–tutor, así que el modelo adivinaba y la nota variaba entre corridas. Se reescribió para que se observe en la conversación: el alumno explica o pregunta por los nombres que elige y por qué su función no modifica la lista de entrada. Se conservan la clave, el peso (25) y los tres niveles (notas 25, 60, 90). Los casos del set se ajustaron para mostrar esa conducta. Los otros sets no cambiaron.
- **Final:** 100 corridas, con meta del 3 % de fallas (decisión del usuario del 2026-11-17). Su resultado está en la sección siguiente.

## Resultado de la final (2026-11-17)

Configuración: `deepseek-v4.1-flash` por OpenCode Go, sets de ruido (`course-recursion`, `course-normalizacion`, `challenge-busqueda-binaria`, `challenge-pila`), skills=si, 5 repeticiones por caso en paralelo, 4096 tokens de salida y espera de producción entre reintentos.

| Medida | Resultado |
|---|---|
| Corridas medidas | 100 |
| Aprobadas | 100 |
| Falsos negativos | 0 |
| Fallas técnicas | 0 |
| Cota superior al 95 % | 2,95 % → **meta del 3 % cumplida** |
| Duración p50 / p95 | 199 s / 323 s |
| Llamadas | 2.500 medidas (25 por corrida) más 300 de referencia |
| Respuestas cortadas por longitud | 0 |
| Repeticiones descartadas por timeout del proveedor | 18, en 16 corridas que igual aprobaron |
| Reintentos pasajeros recuperados | 506 |

- **Salvedad de tiempo:** el objetivo de 3 min por calibración se cumple cerca de la mediana (≈ 3,3 min), no en el p95 (≈ 5,4 min). Depende de la latencia del proveedor; el tope duro es `llm.calibration.time-budget-ms` (10 min).
- **Alcance:** esto mide la estabilidad de la calibración (que no falle por azar), no la concordancia con el docente. Esa la valida cada calibración real con su golden set.

## Modo «casos generados» (`harness.golden=generated`)

Mide otra cosa que el ruido: si los casos que arma la propuesta asistida por puntaje objetivo (`GoldenSetProposalTask`) muestran la nota pedida cuando el evaluador los califica. Una medición offline, sin bases y con el prompt reproducido, dio que `deepseek-v4.1-flash` los puntúa de 19 a 22 puntos por encima del objetivo, con 7 u 8 de 10 casos sobre el error final de 10. Este modo lo confirma o lo refuta con el flujo real.

**Qué hace, por set** (`harness.generatedSets`, 6 por defecto; el set `i` usa la rúbrica —dimensiones, pesos y anclas— del set `(i-1) mod N` de `harness.sets`, rotando los 4 existentes):

1. Arma el pedido con la rúbrica del set y encola el trabajo `GOLDEN_SET_PROPOSAL` llamando directo a `EvaluatorAuthoringService` (5 casos), el mismo caso de uso que consume la cola de autoría. La ruta HTTP `synthetic-golden-set-cases` se retiró (decisión 19, sin llamador en el producto); el arnés ya no pasa por ella. El modelo generador es el despliegue real del arnés (`function_model_config` `generator` apuntado al mismo despliegue que evalúa). Procesa la cola de autoría y consulta `GET /{proposalId}` hasta `COMPLETED`; si falla reintenta la propuesta hasta 3 veces.
2. Confirma los 5 casos **tal cual llegan**: `reference_scores` = vector objetivo y `score_source = TARGET` en todas las dimensiones, igual que si el docente los aceptara sin tocarlos (`POST /calibration-bundles`).
3. Lanza la calibración real (5 repeticiones en paralelo, defaults del código) y espera el veredicto. Las notas del evaluador por caso son la mediana de las repeticiones (`model_scores`).
4. Guarda el set generado (conversaciones, objetivo, justificaciones y el ensayo, que se lee del resultado guardado del trabajo) y la medición en el checkpoint (`generated` y `measured`). Reanudar con el mismo comando no vuelve a generar lo ya generado ni a medir lo ya medido. Si hay varias variantes, cada set se genera una vez y se calibra bajo cada una: conviene fijar `-Dharness.variant='skills=no'`, que es lo que usa el docente.

**Conteo y tope.** Las llamadas de generación (propuesta y ensayo) se cuentan aparte de las de calibración y ambas cuentan en `harness.maxCalls` (`HarnessCheckpoint.totalCalls`). Una propuesta son unas 10 llamadas (5 del generador y 5 del ensayo) y una calibración 25.

**Reporte** (sección «Casos generados» del mismo `harness-medicion-<fecha>.md`, `HarnessGeneratedReport`): por set, el veredicto; por caso y dimensión, el objetivo, la mediana del evaluador y el error con signo (evaluador − objetivo), más el ensayo y su desvío; el error final con signo por caso (nota final ponderada por los pesos de la rúbrica). Totales: sesgo medio con signo, MAE, casos sobre el error final de 10, error máximo por dimensión (`set/dimensión`) y el sesgo ensayo − objetivo si el ensayo vino.

**Con el proveedor falso** (`harness.provider=fake`) el generador falso (`HarnessFakeProvider`) responde la propuesta con una marca única por caso y registra que el evaluador falso puntúa el objetivo + 15 (tope 100) ± `harness.fake.noise`. Al terminar, el arnés comprueba que todos los sets quedaron medidos, que cada uno trae 5 casos y que el sesgo medio del reporte coincide con el esperado; si no, falla. Es la prueba de que el modo genera, confirma, calibra y reporta con las cifras correctas, sin gastar cuota.

Comando con el proveedor falso (2 sets):

```
cd /home/rcoleman/wt/ws-gen
~/.local/bin/tpi-limited ./mvnw -o -pl app -am test-compile failsafe:integration-test -Dit.test='CalibrationHarness*' -Dharness=true -Dharness.golden=generated -Dharness.generatedSets=2 -Dharness.checkpoint=$PWD/.harness/checkpoint.json -Dharness.reportDir=$PWD/.harness -Dfailsafe.failIfNoSpecifiedTests=false -Djacoco.skip=true
```

Tanda real (6 sets, `OPENCODE_API_KEY` exportada en la shell; sin `harness.checkpoint` ni `harness.reportDir` los defaults apuntan a `ws-j`, así que se fijan):

```
cd /home/rcoleman/wt/ws-gen
rm -rf app/target/classes/db/migration
~/.local/bin/tpi-limited ./mvnw -o -pl app -am test-compile failsafe:integration-test -Dit.test='CalibrationHarness*' -Dharness=true -Dharness.provider=real -Dharness.golden=generated -Dharness.generatedSets=6 -Dharness.maxCalls=2000 -Dharness.model=deepseek-v4.1-flash -Dharness.variant='skills=no' -Dharness.checkpoint=$PWD/.harness/checkpoint-generados.json -Dharness.reportDir=/home/rcoleman/Compartido-Mac/analisis-calibracion -Dfailsafe.failIfNoSpecifiedTests=false -Djacoco.skip=true
```

Costo estimado de la tanda real: 6 × (10 + 25) = unas 210 llamadas, más los reintentos.

## Resultado de casos generados (2026-11-17)

Corrida con `harness.golden=generated`: `deepseek-v4.1-flash` como generador y evaluador, `skills=no`, 6 sets de 5 casos (30 casos, 80 pares caso–dimensión), 5 repeticiones, y como referencia el vector objetivo (TARGET). Total: 60 llamadas de generación y 150 de calibración.

1. **Tope de tokens del GENERATOR.** Con el tope en 2048 todas las propuestas fallaron (respuesta vacía o JSON cortado). Con 8192 las 6 salieron con sus 5 casos. Por eso el default pasa a 8192.
2. **Veredicto.** Los 6 sets dieron `FAILED_VERDICT`.
   - Sesgo medio evaluador − objetivo: +6,0; MAE 9,6.
   - 9 de 30 casos con error final > 10; error máximo por dimensión de hasta 41.
   - Sesgo del ensayo − objetivo: +7,6.
   - Duración: p50 316 s y p95 534 s.

   | Objetivo | Sesgo | MAE |
   |---|---|---|
   | < 40 | +9,4 | 11,1 |
   | 40 a 70 | +5,6 | 8,8 |
   | > 70 | 0,0 | 8,0 |

3. **Interpretación.** Al generador le cuesta escribir conversaciones tan flojas como pide el objetivo, y una calibración con casos generados aceptados sin tocar sale fuera de tolerancia. El docente tiene que revisar las notas en las tarjetas (el ensayo anticipa el desvío) o usar las correcciones de G.

### Medida correctiva: plantilla v5 y ensayo como filtro

Decisión: la referencia del modo generated sigue siendo el objetivo (TARGET) y el ensayo del evaluador **nunca** pasa a ser la referencia, porque sería circular (el evaluador calibrado contra sí mismo). El sesgo se corrige en el generador:

1. Plantilla `golden-case-system-v5.txt` (`generator_version` `golden-case-v5`): la conversación tiene que mostrar la conducta del ancla del nivel en cada dimensión, sobre todo las bajas.
2. El ensayo filtra: un caso cuyo ensayo queda fuera de la tolerancia del veredicto D se regenera hasta `llm.golden-set-proposal.max-regenerations` veces (default 2; 0 reproduce el comportamiento anterior) y se queda el intento de menor desvío; cada caso guarda `generation.attempts` y `generation.outsideTolerance`.

Para medir su efecto se repite la corrida de casos generados (comando de arriba). Cada regeneración suma una llamada de generación y un ensayo por caso: con 6 sets × 5 casos, de 60 a 180 llamadas de generación en el peor caso (`max-regenerations=2`) en vez de 60. Subir `-Dharness.maxCalls` en consecuencia. Para comparar contra la v4 medida, correr con `llm.golden-set-proposal.max-regenerations=0` y con el default.

## Resultado de casos generados con v5 (2026-11-17)

Misma corrida que la anterior (`deepseek-v4.1-flash` como generador y evaluador, `skills=no`, 6 sets × 5 casos, referencia TARGET) pero con la plantilla `golden-case-v5`, la regeneración por ensayo (hasta 2 veces), el tope del generador en 8192 tokens y el timeout del generador de 2 min.

- **Llamadas:** 100 de generación (unos 20 de los 30 casos se regeneraron) y 150 de calibración.
- **Veredicto:** 2 de 6 sets aprobados (con v4, 0 de 6).
- **Sesgo medio evaluador − objetivo:** +3,5 (con v4, +6,0). MAE 9,7.
- **Casos con error final > 10:** 8 de 30. Error máximo por dimensión: 58.

| Objetivo | Sesgo | MAE |
|---|---|---|
| < 40 | +7,5 | 12,1 |
| 40 a 70 | +3,1 | 8,6 |
| > 70 | −3,8 | 6,9 |

- **Sesgo ensayo − objetivo:** +2,8.

**Conclusión.** Hay mejora, pero un set generado y aceptado sin tocar no garantiza aprobar la calibración. El docente revisa las notas en las tarjetas (aviso de duda de 15 puntos) o las corrige con G.

**Ideas futuras (hechas en la sección siguiente):** usar en el filtro del ensayo la mediana de varias llamadas, y fijar objetivos por rango.

## Mejoras del generador de casos: mediana del ensayo y objetivo por nivel

Dos propiedades de `llm.golden-set-proposal` que valen para la propuesta asistida del golden set y para los casos del copiloto (los dos usan `GoldenCaseDrafter`). Con los defaults actuales (3 ensayos y `LEVELS`, decididos con la medición del 2026-11-18, sección «Resultado de casos generados con mediana y objetivo por nivel»); `rehearsal-repetitions=1` y `target-mode=EXACT` reproducen v5.

| Propiedad | Variable de entorno | Default | Qué hace |
|---|---|---|---|
| `rehearsal-repetitions` (1 a 5) | `LLM_GOLDEN_SET_PROPOSAL_REHEARSAL_REPETITIONS` | 3 | El ensayo de cada caso generado se hace N veces **en paralelo** y el desvío contra el objetivo se mide con la mediana por dimensión. El `rehearsal_scores` guardado es la mediana. Una repetición que falla (timeout o error) no invalida las otras; con menos de la mitad válida el ensayo cuenta como fallido, igual que con una sola. |
| `target-mode` (`EXACT` o `LEVELS`) | `LLM_GOLDEN_SET_PROPOSAL_TARGET_MODE` | `LEVELS` | `EXACT`: un puntaje por dimensión, plantilla v5 (`golden-case-v5`). `LEVELS`: un nivel (bajo, medio o alto) por dimensión, mezclados y deterministas (`TargetScorePlan.planLevels`); el objetivo guardado es la nota del ancla de ese nivel (25, 60 o 90) y al generador se le pide el nivel y se le muestra la conducta y el ejemplo de ESE nivel de la rúbrica (plantilla `golden-case-system-v6.txt`, `golden-case-v6`). La tolerancia y la regeneración no cambian. |

En el copiloto los objetivos los pide el docente: con `LEVELS` cada puntaje pedido se lleva al nivel al que pertenece (menos de 40 bajo, 40 a 70 medio, más de 70 alto) y se guarda la nota de su ancla. El ensayo explícito del copiloto (el turno `REHEARSE`) no cambia: sigue siendo una llamada por caso.

**Costo.** Por intento de un caso: 1 llamada del generador y N del ensayo. Los N ensayos corren a la vez, así que el tiempo de un intento casi no cambia, pero las llamadas sí: con N = 3, cada intento cuesta 4 en vez de 2.

**Medición con el arnés.** `golden=generated` corre con esas propiedades pasadas por `-D` (`-Dllm.golden-set-proposal.rehearsal-repetitions=3 -Dllm.golden-set-proposal.target-mode=LEVELS`) o dentro de `harness.variant` (`skills=no,rehearsal=3,targets=levels`). El arnés comprueba que el servicio corre con lo que dice la tanda (sin nada escrito, lo de por defecto: 3 y `LEVELS`; para medir v5 hay que pasar `rehearsal=1,targets=exact`) y, si no son las de por defecto, las agrega a la clave del checkpoint (no mezcla ni reanuda mediciones de otra configuración). El reporte de cada variante agrega:

- la configuración del generador y las llamadas desglosadas: generador (con regeneraciones), ensayo y calibración;
- por set, el MAE por caso; en los totales, el MAE por dimensión (`set/dimensión`), el sesgo y el MAE por rango de objetivo (menor que 40, de 40 a 70, mayor que 70), los sets aprobados y los casos regenerados.

Con el proveedor falso (sin fallas forzadas) el arnés verifica además que las llamadas coinciden con las esperadas: el generador hace una por intento y el ensayo, `rehearsal-repetitions` por intento.

Prueba con el proveedor falso (no gasta cuota; 2 sets):

```
cd /home/rcoleman/wt/cop-kg
~/.local/bin/tpi-limited ./mvnw -o -pl app -am test-compile failsafe:integration-test -Dit.test='CalibrationHarness*' -Dharness=true -Dharness.golden=generated -Dharness.generatedSets=2 -Dharness.variant='skills=no,rehearsal=3,targets=levels' -Dharness.fake.rateLimit=0 -Dharness.fake.empty=0 -Dharness.fake.length=0 -Dharness.checkpoint=$PWD/.harness/checkpoint-fake.json -Dharness.reportDir=$PWD/.harness -Dfailsafe.failIfNoSpecifiedTests=false -Djacoco.skip=true
```

**Tanda real** (una sola con las dos mejoras juntas: mismos 6 sets × 5 casos que la corrida v5, calibración a 5 repeticiones, tope de 400 llamadas autorizado). Se corre al final, cuando no haya otro trabajo pesado en la máquina, con `OPENCODE_API_KEY` exportada en la shell:

```
cd /home/rcoleman/wt/cop-kg
rm -rf app/target/classes/db/migration
~/.local/bin/tpi-limited ./mvnw -o -pl app -am test-compile failsafe:integration-test -Dit.test='CalibrationHarness*' -Dharness=true -Dharness.provider=real -Dharness.golden=generated -Dharness.generatedSets=6 -Dharness.maxCalls=400 -Dharness.model=deepseek-v4.1-flash -Dharness.variant='skills=no' -Dllm.golden-set-proposal.rehearsal-repetitions=3 -Dllm.golden-set-proposal.target-mode=LEVELS -Dharness.checkpoint=/home/rcoleman/wt/cop-kg/.harness/checkpoint-kg-levels-rep3.json -Dharness.reportDir=/home/rcoleman/wt/cop-kg/.harness -Dfailsafe.failIfNoSpecifiedTests=false -Djacoco.skip=true
```

El reporte queda en `/home/rcoleman/wt/cop-kg/.harness/harness-medicion-<fecha>.md` (no pisa el `harness-medicion-2026-11-17.md` de la corrida v5, que está en `Compartido-Mac`). Para reanudar tras un corte se vuelve a lanzar el mismo comando.

**Llamadas esperadas (6 sets × 5 casos).** En v5 salieron 100 de generación (unos 50 del generador y 50 del ensayo: 1,7 intentos por caso) y 150 de calibración. Con 3 ensayos por intento: 50 del generador + 150 del ensayo + 150 de calibración = unas 350. Si los intentos por caso suben a 2,2 (más regeneración), son 66 + 198 + 150 = 414, y no entra en 400. Antes de cada paso el arnés comprueba que el mínimo del paso entra en lo que queda del tope (20 llamadas para generar un set, 25 para calibrarlo), pero un paso en curso no se corta: el tope puede pasarse por la regeneración de un set.

**Regla fijada antes de medir** (decisión del 2026-11-17). Métrica principal: el error medio por caso y dimensión (v5: 9,7). Las mejoras se quedan si baja a 7 o menos, o si el sesgo en los objetivos menores a 40 (v5: +7,5) baja a la mitad. Si no, se descartan y los defaults siguen como en v5. Los sets aprobados (v5: 2 de 6) son un dato secundario.

## Resultado de casos generados con mediana y objetivo por nivel (2026-11-18)

Tanda real con las dos mejoras juntas (`rehearsal-repetitions=3`, `target-mode=LEVELS`, plantilla `golden-case-v6`), `deepseek-v4.1-flash` como generador y evaluador, `skills=no`, 6 sets × 5 casos (30 casos, 80 pares caso y dimensión), referencia TARGET, calibración a 5 repeticiones.

| | v5 (2026-11-17) | Mediana + niveles (v6) |
|---|---|---|
| MAE contra el objetivo (métrica principal) | 9,7 | **5,4** |
| Sesgo medio evaluador − objetivo | +3,5 | +0,5 |
| Sesgo con objetivo < 40 | +7,5 | **+2,5** |
| Sesgo con objetivo de 40 a 70 | +3,1 | +1,6 |
| Sesgo con objetivo > 70 | −3,8 | −5,6 |
| MAE con objetivo < 40 / 40 a 70 / > 70 | 12,1 / 8,6 / 6,9 | 4,3 / 6,3 / 5,6 |
| Sets aprobados | 2 de 6 | 2 de 6 |
| Casos con error final > 10 | 8 de 30 | 5 de 30 |
| Sesgo ensayo − objetivo | +2,8 | +0,8 |
| Casos regenerados | unos 20 de 30 | 7 de 30 |
| Llamadas de generación | 100 (generador y ensayo) | 48 (generador) + 141 (ensayo) |
| Llamadas de calibración | 150 | 150 |
| Llamadas totales | 250 | 339 (tope 400) |

**Regla y decisión.** La regla se fijó antes de medir (2026-11-17) y la aprobó el usuario: las mejoras se quedan si el MAE baja a 7 o menos, o si el sesgo en los objetivos menores a 40 baja a la mitad (de +7,5 a +3,75 o menos). Se cumplieron las dos (MAE 5,4 y sesgo +2,5), así que **se quedan**: los defaults del servicio pasan a `rehearsal-repetitions=3` y `target-mode=LEVELS`, y la plantilla v6 es la vigente (la v5 queda para `EXACT`).

**Costo.** El ensayo del filtro pasa de 1 a 3 llamadas por intento. Los tres corren a la vez, así que el tiempo de un intento casi no cambia, pero las llamadas al evaluador por caso se triplican: en la tanda, 141 de ensayo y 48 de generación (unos 1,6 intentos por caso) contra 100 llamadas de generación y ensayo juntas en v5.

**Salvedades.**
- Los sets aprobados siguen en 2 de 6: los dos de desafío (`challenge-busqueda-binaria`, `challenge-pila`) aprueban y los cuatro de curso (`course-recursion` y `course-normalizacion`, dos veces cada uno) fallan el veredicto. Un set generado y aceptado sin tocar sigue sin garantizar aprobar la calibración.
- El docente sigue revisando las notas en las tarjetas con el aviso de duda de 15 puntos, o las corrige con G.
- Con objetivos mayores a 70 el sesgo es negativo (−5,6) y algo mayor que en v5 (−3,8).
- n = 30 casos en una sola tanda: la diferencia es clara pero la muestra es chica. Falla técnica 0 en 6 corridas (cota superior de Clopper-Pearson 39,3 % con tan pocas corridas, no es una medición de la meta del 3 %).

## Corrección de las notas del docente (2026-11-18)

Una revisión de solo lectura contrastó las 55 notas de referencia de los 4 sets con las anclas de su propia rúbrica (análisis completo en `analisis-calibracion/mediciones/coherencia-sets-docente.md`). **11 de 55 no se sostenían**: 8 por diferencia de más de 15 puntos y 3 sin evidencia en la conversación. Esas notas **no las escribió un docente real, las había escrito un agente** que fijó la nota por el `level_hint` del caso en vez de leer qué muestra el texto. El modelo, con y sin razonamiento, puntuaba más cerca de las anclas que esas notas, así que parte de la distancia medida contra el «docente» era de las notas y no del modelo.

Qué se corrigió (solo datos de test; las notas coherentes no se tocaron):

| Set | Caso | Dimensión | Antes | Ahora | Motivo según las anclas |
|---|---|---|---|---|---|
| course-recursion | 1 (LOW) | precision_tecnica | 25 | 25 | Sin evidencia. Se agregó a la conversación que el alumno confunde el caso base con la función que se llama sola (ancla low); la nota no cambia. |
| course-recursion | 4 (LOW) | precision_tecnica | 20 | 20 | Sin evidencia. Igual que el caso 1: el alumno pregunta si el caso base es la función que se llama sola. |
| course-recursion | 5 (MEDIUM) | claridad | 60 | 85 | Dice qué sabe y acota la duda a cuándo parar: ancla high. |
| course-normalizacion | 1 (MEDIUM) | aplicacion | 20 | 50 | Dice qué sacar y por qué (la dirección depende del cliente), sin descomponer todo: entre medium y high. |
| course-normalizacion | 3 (HIGH) | aplicacion | 45 | 90 | Descompone `Materia(materia, profesor)`, justifica por la dependencia parcial y verifica la nota: ancla high. |
| course-normalizacion | 4 (MEDIUM → HIGH) | precision_conceptual | 55 | 80 | «El código postal determina la ciudad… separar para 3FN» equivale al ejemplo high. |
| challenge-busqueda-binaria | 2 (MEDIUM) | razonamiento | 60 | 40 | Solo dice el caso base; no explica por qué descarta una mitad: entre low y medium. |
| challenge-busqueda-binaria | 3 (HIGH → MEDIUM) | razonamiento | 90 | 55 | Explica el cálculo del medio y que pasa índices, pero nunca justifica un descarte con el orden. |
| challenge-busqueda-binaria | 3 | casos_borde | 85 | 25 | No menciona lista vacía, un elemento ni elemento ausente; el desborde no es un caso borde de la dimensión. |
| challenge-pila | 3 (HIGH) | crecimiento | 80 | 55 | Duplica y copia lo ocupado, pero no menciona el costo amortizado: medium. |
| challenge-pila | 4 (LOW) | crecimiento | 15 | 15 | Sin evidencia. Se agregó un intercambio donde el alumno propone un arreglo apenas más grande y duda de que se conserven los datos (ancla low); la nota no cambia. |

Cada nota cambiada lleva ahora su `score_justifications`. No se cambió ninguna nota para tapar una falta de evidencia: ahí se ajustó la conversación lo mínimo.

Ajustes del nivel declarado (`level_hint`), porque la corrección rompía el diseño del caso:

- `course-normalizacion` caso 4: era MEDIUM y con 80/80 queda HIGH en sus dos dimensiones; pasa a `HIGH`.
- `challenge-busqueda-binaria` caso 3: era HIGH y queda 55/25/80 (medium, low, high); pasa a `MEDIUM`. El set ya no tiene ningún caso HIGH: no se reescribió la conversación para fabricarlo, porque habría cambiado las notas que se estaban corrigiendo.
- `challenge-pila` caso 3 sigue `HIGH`: 85/55/75 deja dos dimensiones altas y una media.

Efecto en la medición: con `harness.golden=noise` la referencia sale de las corridas, no de estas notas, así que esa medición no cambia. Solo cambia `harness.golden=teacher`, que lee `reference_scores`. Las mediciones TEACHER anteriores a esta fecha se hicieron contra las notas viejas.

## Veredicto por acuerdo de nivel (`llm.calibration.verdict.mode`)

Con anclas de saltos grandes (25/60/90) el veredicto por puntos (error promedio ≤ 5, nota final de cada caso ≤ 10, cada dimensión ≤ 20) es demasiado estricto: una lectura de nivel distinta en una dimensión, razonable entre lectores, supera los 20 puntos, y un sesgo chico y constante supera el promedio de 5. Con el arnés, `deepseek-v4.1-flash` queda a 5–8 puntos de promedio de un criterio docente coherente, y los falsos negativos de estabilidad vienen de un caso que el modelo puntúa a veces 25 y a veces 50.

- **`points`** (default): el veredicto de siempre, sin cambios.
- **`levels`**: cada nota (del docente y del modelo, por caso y dimensión) se convierte al nivel del ancla más cercana de su dimensión en la rúbrica calibrada (los `referenceScore` de `rubric_dimension_v2`/`rubric_custom_dimensions`; en un empate gana el nivel más bajo). Aprueba si se cumplen las tres: acuerdo exacto de nivel ≥ `llm.calibration.verdict.levels.min-agreement` (0.80), ninguna nota a más de `levels.max-level-distance` niveles (1) y la nota final de cada caso a ≤ `levels.max-case-final-error` puntos (15) del docente. Una dimensión sin anclas con puntaje no entra en el acuerdo; si ninguna las tiene, se juzga por puntos.
- `mae_final` y `max_individual_error` se siguen informando igual; el motivo de rechazo (`failure_detail`) agrega el acuerdo de nivel en %, la mayor distancia de nivel con su caso y dimensión, y el caso con la peor nota final.

En el arnés alcanza con pasar la propiedad de Spring a la tanda (el IT forkeado la lee como propiedad de sistema; un valor inválido hace fallar el arranque, lo que confirma que llega):

```bash
~/.local/bin/tpi-limited ./mvnw -o -pl app -am test-compile failsafe:integration-test -Dit.test='CalibrationHarness*' -Dharness=true -Dharness.provider=real -Dharness.golden=noise -Dharness.maxCalls=9000 -Dharness.model=deepseek-v4.1-flash -Dharness.variant='skills=no' -Dharness.runs=20 -Dllm.calibration.verdict.mode=levels -Dfailsafe.failIfNoSpecifiedTests=false -Djacoco.skip=true
```

Los umbrales de `levels` se ajustan igual (`-Dllm.calibration.verdict.levels.min-agreement=0.7`, etc.). Conviene usar un checkpoint propio para la tanda en `levels`: la clave del checkpoint no incluye el modo, y mezclarlo con corridas medidas en `points` falsearía la comparación. El modo `points` sigue siendo el de producción hasta que se mida y se decida el cambio.

## Presupuesto de llamadas

- Llamadas por corrida = 5 casos × 3 repeticiones = **15** en las tandas del screening con 3 repeticiones (con el default nuevo de 5 son **25**) (los reintentos por 429 u otras fallas suman).
- Cada (modelo, variante) cuesta 12 corridas de referencia (4 sets × K=3) = **180 llamadas** antes de medir.
- Un solo checkpoint (`~/wt/ws-j/.harness/checkpoint.json`, el de por defecto) para todas las tandas: el tope `-Dharness.maxCalls=9000` es **global** y cuenta las llamadas de referencia. La clave de cada tanda es proveedor, modelo, golden y variante, así que la final reanuda sobre las corridas del screening.
- Cuota de OpenCode Go compartida con qa-kit.

| Tanda | Cuenta | Llamadas |
|---|---|---|
| 1. Screening (3 modelos, skills=si) | 3 × (180 + 20 × 15) | 1.440 |
| 2. Ganadora sin skills | 180 + 20 × 15 | 480 |
| 3. Final de 100 (80 nuevas, 25 llamadas por corrida) | 80 × 25 | 2.000 |
| Total con final de 100 | | 3.920 |

El total deja margen holgado bajo el tope de 9.000 para reintentos. Si el tope se alcanza, la tanda corta, deja el checkpoint y lo dice en el reporte.

## Plan de tandas (comandos exactos)

Antes de todo: `export OPENCODE_API_KEY=...` en la shell (no pegar el valor en chats ni commits). Todas bajo `tpi-limited`; si la cola dice `waiting for...` se espera, y con código 75 se reintenta. Cada tanda es reanudable: se vuelve a lanzar el mismo comando. El reporte va a `Compartido-Mac/analisis-calibracion/harness-medicion-<fecha>.md`.

**1. Screening: 3 modelos con skills, 20 corridas medidas por modelo**

```
cd /home/rcoleman/wt/ws-j
~/.local/bin/tpi-limited ./mvnw -o -pl app -am test-compile failsafe:integration-test -Dit.test='CalibrationHarness*' -Dharness=true -Dharness.provider=real -Dharness.golden=noise -Dharness.maxCalls=9000 -Dharness.model=deepseek-v4.1-flash -Dharness.variant='skills=si' -Dharness.runs=20 -Dfailsafe.failIfNoSpecifiedTests=false -Djacoco.skip=true
~/.local/bin/tpi-limited ./mvnw -o -pl app -am test-compile failsafe:integration-test -Dit.test='CalibrationHarness*' -Dharness=true -Dharness.provider=real -Dharness.golden=noise -Dharness.maxCalls=9000 -Dharness.model=qwen3.8-flash -Dharness.variant='skills=si' -Dharness.runs=20 -Dfailsafe.failIfNoSpecifiedTests=false -Djacoco.skip=true
~/.local/bin/tpi-limited ./mvnw -o -pl app -am test-compile failsafe:integration-test -Dit.test='CalibrationHarness*' -Dharness=true -Dharness.provider=real -Dharness.golden=noise -Dharness.maxCalls=9000 -Dharness.model=qwen3.8-max -Dharness.variant='skills=si' -Dharness.runs=20 -Dfailsafe.failIfNoSpecifiedTests=false -Djacoco.skip=true
```

**2. Ganadora sin skills, 20 corridas** (reemplazar `<ganadora>` por el modelo elegido en el paso 1):

```
~/.local/bin/tpi-limited ./mvnw -o -pl app -am test-compile failsafe:integration-test -Dit.test='CalibrationHarness*' -Dharness=true -Dharness.provider=real -Dharness.golden=noise -Dharness.maxCalls=9000 -Dharness.model=<ganadora> -Dharness.variant='skills=no' -Dharness.runs=20 -Dfailsafe.failIfNoSpecifiedTests=false -Djacoco.skip=true
```

**3. Final de 100** con la variante que quedó mejor entre skills=si y skills=no (`<variante>` = `skills=si` o `skills=no`). Reanuda sobre las 20 del screening de esa clave y completa hasta 100:

```
~/.local/bin/tpi-limited ./mvnw -o -pl app -am test-compile failsafe:integration-test -Dit.test='CalibrationHarness*' -Dharness=true -Dharness.provider=real -Dharness.golden=noise -Dharness.maxCalls=9000 -Dharness.model=<ganadora> -Dharness.variant='<variante>' -Dharness.runs=100 -Dfailsafe.failIfNoSpecifiedTests=false -Djacoco.skip=true
```

Si aparece una única falla, se extiende a 160 corridas relanzando el mismo comando con `-Dharness.runs=160`: con a lo sumo una falla en 160 la meta también se cumple.

**Cómo se elige el modelo (paso 1 y paso 2):** menor tasa de falla (fallas técnicas más falsos negativos; columna "Cota sup. total" y conteo del reporte). Si empatan, menor p95 de duración, que además debe quedar por debajo del tope de 3 minutos; un p50 sobre el tope descarta al modelo aunque tenga 0 fallas.

**Verificación previa con el proveedor falso** (no gasta cuota): mismo comando con `-Dharness.provider=fake`, sin `-Dharness.model` ni credencial, y `-Dharness.checkpoint=` y `-Dharness.reportDir=` apuntando a una carpeta de prueba.

## Reporte

- Archivo: `Compartido-Mac/analisis-calibracion/harness-medicion-<fecha>.md`, generado con `HarnessReportWriter`.
- Columnas: fallas técnicas por causa, falsos negativos, cota superior, duración p50/p95 contra 3 min, llamadas, tokens.
- Con `harness.team=si`, una sección por variante con el acuerdo A–B, los casos del árbitro, las dudas, las llamadas por caso, el efecto y la duración de cada corrida; y un `cases-*.json` por corrida con la decisión del equipo por caso (ver «Equipo completo: A, B y árbitro»).

## Qué queda manual

- Las tandas con la key, la elección del modelo y la decisión del umbral.
- No hay corrida nocturna en CI: el secreto no va a CI.
