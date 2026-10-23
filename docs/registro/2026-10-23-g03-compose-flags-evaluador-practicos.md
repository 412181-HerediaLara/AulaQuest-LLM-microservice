# Despliegue: los flags del prompt detallado y de la inferencia de prácticos llegan al contenedor

Fecha: 2026-10-23. Épica «#345 · G03 Evaluador». Responsable: Lucas Quevedo Jaime.
Rama: `feature/compose-flags-evaluador-practicos` (desde `develop` d4e4f192e).

## Decisión anterior

`compose.server.yaml` pasa al servicio `llm-service` solo las variables que lista en su `environment:`, y no
listaba `LLM_EVALUATION_DETAILED_PROMPT_ENABLED` ni `LLM_INFERENCE_PRACTICAL_ENABLED`. Cargarlas en el `.env` del
servidor no tenía efecto: el contenedor no las recibía y los dos flujos quedaban con el default `false` de
`application.yml`. Para probar la inferencia de prácticos el 2026-10-23 se encendió el flag con un archivo
override local en el servidor (`compose.practical-test.override.yaml`), que un deploy normal no incluye.

## Motivo

- Encender o apagar un flujo tiene que ser editar el `.env` y recrear el contenedor, como con el resto de los flags.
- Un override local se pierde en el próximo deploy, y nadie del equipo lo ve.

## Regla vigente

1. `compose.server.yaml` pasa los dos flags junto a los demás del evaluador, con default apagado:
   `LLM_EVALUATION_DETAILED_PROMPT_ENABLED: "${LLM_EVALUATION_DETAILED_PROMPT_ENABLED:-false}"` y
   `LLM_INFERENCE_PRACTICAL_ENABLED: "${LLM_INFERENCE_PRACTICAL_ENABLED:-false}"`. Sin la variable en el `.env`,
   el comportamiento es el de hoy.
2. No se cablean las otras `LLM_INFERENCE_PRACTICAL_*` (plazos, topes, retención, bolsa): sus defaults de
   `application.yml` son los acordados. Si hay que cambiar uno, se agrega su línea en ese momento.
3. `.env.example` documenta los dos flags en `false`.
4. `compose.yaml` (local) no cambia: no pasa ningún flag del evaluador y usa los defaults del servicio.

## Qué hace cada flag al encenderlo

- **`LLM_EVALUATION_DETAILED_PROMPT_ENABLED`**: habilita las rutas `evaluation-prompt-drafts`,
  `synthetic-golden-set-cases` y `rubrics/{id}/detailed-prompt` (apagado responden 404). Los borradores usan el
  modelo asignado a `GENERATOR`. **Además cambia la nota real:** la evaluación de intentos suma el prompt aprobado
  de la versión de rúbrica aplicada (registro
  [g03-evaluador-usa-prompt-detallado](2026-10-22-g03-evaluador-usa-prompt-detallado.md)). Las versiones sin
  prompt aprobado evalúan igual que hoy.
- **`LLM_INFERENCE_PRACTICAL_ENABLED`**: habilita `POST|GET /api/llm/v1/courses/{course_cohort_id}/inferences` y
  `.../cancellation`, y el worker (apagado responden 404). Necesita un modelo asignado a `practical_grader` y que el
  API Gateway le dé a `practical-challenge-service` el scope `llm.inference.invoke`.

## Cómo encenderlo en el servidor (paso manual)

1. Desplegar una imagen de `develop` que incluya este cambio, con el `compose.server.yaml` nuevo.
2. En `~/llm-service/.env`, poner `LLM_INFERENCE_PRACTICAL_ENABLED=true` y/o
   `LLM_EVALUATION_DETAILED_PROMPT_ENABLED=true`.
3. Recrear solo el servicio:
   `docker compose -p llm-service -f compose.server.yaml up -d --no-deps llm-service`.
4. **Borrar `~/llm-service/compose.practical-test.override.yaml`** una vez desplegado: el flag ya sale del `.env` y
   el override solo confunde. Si se quiere mantener la inferencia encendida, hacer el paso 2 antes de borrarlo.
5. Comprobar que llegaron, sin imprimir el resto del entorno:
   `docker exec llm-service printenv LLM_INFERENCE_PRACTICAL_ENABLED LLM_EVALUATION_DETAILED_PROMPT_ENABLED`.

## Contratos y base de datos

Sin cambios en OpenAPI, AsyncAPI, `pom.xml` ni migraciones. No toca Java.

## Evidencia de prueba

- `git diff --check`: sin errores.
- `docker compose --env-file <valores ficticios> -f compose.server.yaml config --quiet`: válido. Sin la variable,
  los dos flags resuelven a `false`; con `LLM_INFERENCE_PRACTICAL_ENABLED=true` en el env file, resuelve a `true`.
- `./mvnw clean compile`: BUILD SUCCESS.
