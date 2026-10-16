# Moderación: cómo cada IA se traduce a una severidad (`ProviderVerdict`)

Esta guía explica cómo la respuesta de cada IA del rotativo (omni, safeguard o una futura) termina
siendo el mismo objeto, `ProviderVerdict`, y qué hay que hacer para sumar un proveedor nuevo
(MOD-H11).

## En una frase

Cada adapter traduce lo que dice **su** proveedor a un `ClassificationResult` común; el router lo
pasa **una sola vez** por la política vigente (`SeverityClassifier.assess`) y entrega un
`ProviderVerdict` con la severidad (BAJA, MEDIA o ALTA) ya puesta.

## El recorrido

1. El adapter llama a su proveedor y arma un `ClassificationResult` (score, flagged, categoría,
   proveedor). No decide severidad.
2. `RoundRobinModerationRouter` elige proveedor (turno o prioridad, breakers, failover) y pasa la
   respuesta por `SeverityClassifier.assess`.
3. `ModerationCandidateDecisionService` y `ModerationRemoderationWorker` reciben un
   `ProviderVerdict` y lo guardan como decisión. Ninguno de los dos conoce la política.
4. El calibrador y el reporte del corpus reproducen **respuestas grabadas** (`ClassificationResult`)
   con ese mismo `assess`. Lo que se graba o se calibra es la respuesta cruda, nunca el veredicto,
   porque la severidad depende de la política y la política puede cambiar.

## Qué traduce cada adapter

| Proveedor | Id (`providerId`) | Score | Categoría | Cómo se vuelve severidad |
|---|---|---|---|---|
| omni-moderation (OpenAI) | `omni-moderation` | el mayor de acoso, acoso/amenaza, odio, odio/amenaza y violencia; si omni marca otra categoría con más score, manda esa | la del mayor score, en mayúsculas y con `/` cambiado por `_` | umbrales por proveedor (MEDIA y ALTA) de `llm.moderation.severity.providers` |
| gpt-oss-safeguard (Groq) | `llama-guard` | binario: 1.0 si marcó, 0.0 si no | la que devuelve el modelo, normalizada (`hate speech` pasa a `HATE`); sin categoría reconocible, `OTHER` | mapa categoría a severidad de `llm.moderation.severity.categories`; una categoría fuera del mapa es MEDIA |

Las dos IAs **pueden discrepar** sobre un mismo texto (omni da un score continuo, safeguard da sí o
no con categoría). La paridad que se garantiza es de contrato, no de resultado: ambas pasan por el
mismo código y cumplen las mismas reglas.

## Reglas que cumple todo adapter

- `provider` de la respuesta es igual a `providerId()`: es la clave de la severidad y del breaker.
- Sin violación: `flagged = false`, categoría `CLEAN`, y el veredicto es BAJA.
- Con violación: categoría no vacía y distinta de `CLEAN`, score entre 0 y 1.
- Un fallo del proveedor se relanza como excepción: el router prueba el siguiente (nunca se
  inventa un resultado limpio).
- El adapter no importa `SeverityClassifier`, `SeverityThresholds`, `ModerationSeverity` ni
  `ProviderVerdict` (lo verifica `ModerationSeverityOnePlaceTest`).

## Cómo sumar un proveedor nuevo

1. Implementar `ModerationClassifierPort` en `moderation/infrastructure/classifier` y sobrescribir
   `providerId()`.
2. Registrarlo como bean (el `ModerationRoundRobinConfig` lo toma solo, con su breaker) y agregar su
   política en `application.yml`: umbrales en `llm.moderation.severity.providers.<id>` o mapa en
   `llm.moderation.severity.categories.<id>`.
3. Escribir un test que extienda `ModerationClassifierContract` (la plantilla), devolviendo un
   adapter que conteste cada escenario contra un proveedor simulado y la política del proveedor. Los
   dos ejemplos son `OpenAiModerationAdapterContractTest` y `GroqSafeguardAdapterContractTest`.
4. Si el proveedor entra al rotativo, grabar sus respuestas y calibrar con el corpus (MOD-H05).

## Qué no cambia

El cable con chat (HTTP y eventos) no se toca: la severidad y los umbrales no son parte del
contrato (`ModerationContractHashTest` lo vigila).

## Riesgo conocido y su mitigación (H04-07 / H05-05)

Con `llm.moderation.classifiers.llama-guard.enabled=false` el router (Round Robin/PRIORITY)
tenía un solo proveedor (omni); si su breaker se abría no había failover, el router devolvía
vacío y el caso de uso lo dejaba en `PENDING` (nunca `ALLOW`). Queda mitigado cuando el
safeguard está registrado (con API key): H04-07 (#84) reemplazó Llama Guard 4 por
`gpt-oss-safeguard-20b` y H05-05 (#108) lo dejó encendido y con prioridad (omni pasa a
respaldo). Sin API key de Groq el servicio arranca igual, con un aviso en el log, y decide
solo omni: en ese caso persiste el riesgo de un único proveedor.
