# Funcionamiento de las IAs del moderador: orden, uso y configuración

> **Fecha:** 2026-10-15 · **Estado:** propuesta para discutir; nada implementado
> **Relacionado:** [`18-moderacion-capacidad-y-volumen.md`](18-moderacion-capacidad-y-volumen.md), el contrato (D-8 y D-9) y la
> propuesta del backoffice ([`17-moderacion-backoffice-configurable.md`](17-moderacion-backoffice-configurable.md)).

---

## 1. Qué queremos definir

1. **En qué orden se consultan** las IAs y las reglas determinísticas.
2. **Qué papel cumple cada una:** si filtra, si decide o si es respaldo.
3. **Si conviene sumar JEV** para ahorrar cuota.
4. **Cómo se activan, desactivan y ordenan** desde el panel del backoffice.
5. **Cuánto cuesta y cuánto aguanta** cada opción.

## 2. Qué hay hoy

| Modelo | Proveedor | Cómo decide | Estado |
|---|---|---|---|
| **gpt-oss-safeguard-20b** (en el código figura como `llama-guard`) | Groq | Lee el mensaje con su contexto y nuestra política escrita, y responde una categoría | Programado. Va **primero**. Solo se carga si hay API key |
| **omni-moderation-latest** | OpenAI | Devuelve un puntaje por categoría; nosotros fijamos los umbrales | Programado. Va **segundo**, como respaldo |
| Simulados (perfil `demo`) | — | Respuestas fijas, sin llamar a nadie | Para demos y pruebas |
| Respuestas guardadas (`Replay`) | — | Reutiliza respuestas reales ya pedidas | Para calibrar sin gastar cuota |

El orden se elige en `application.yml` (`routing.mode: PRIORITY`, `order: llama-guard, omni-moderation`). Hoy **no se
puede cambiar desde ningún panel**.

## 3. Datos de los proveedores

| | gpt-oss-safeguard (Groq) | omni-moderation (OpenAI) | JEV 1.13 (TypeSafe, vía OpenRouter) |
|---|---|---|---|
| **Precio** | Cerca de $0,075 por millón de tokens de entrada y $0,30 de salida (sitios de terceros) | **Gratis** | $0,042 por millón de tokens de entrada; la salida es gratis |
| **Costo por mensaje** (~600 tokens de entrada) | ~$0,00006 → **~$0,60 cada 10.000 mensajes** | $0 | ~$0,000025 → **~$0,25 cada 10.000** |
| **Límites del plan gratis** | Unas 2 consultas por minuto, según lo medido por el equipo. Hay sitios que dicen que el modelo no está en el plan gratis: hay que confirmarlo en la consola de Groq | 250 por minuto, **5.000 por día** (página oficial) | No informado |
| **Velocidad** | p50 ~580 ms, p95 ~1,1 s (medido por el equipo) | Entre 0,3 y 2,9 s (medido por el equipo) | Entre 70 y 500 ms (según el spike del repo) |
| **Contexto y política** | Sí: usa nuestra política escrita y el contexto de la charla | No: evalúa el texto solo, con categorías fijas | Sí: recibe un «estado» y preguntas tipadas |
| **Español rioplatense** | Calibrado por el equipo con el golden | Multilingüe, sin datos específicos de español | **No documentado** |
| **Qué devuelve** | Categoría | Puntajes por categoría | Probabilidades: elegir opción (`choice`), sí/no (`noul`) o escala (`score`) |

Los precios y límites de terceros pueden cambiar. Antes de decidir, hay que verificarlos en las consolas de cada
proveedor.

## 4. JEV: qué es y si nos conviene

### 4.1 Qué es

JEV es un modelo de **decisiones tipadas**: no escribe texto. Recibe el mensaje y una pregunta («¿este mensaje es
claramente inofensivo?») y devuelve una **probabilidad** calibrada. Es rápido y muy barato. Ya se evaluó en el
proyecto para el RAG (spike `04` y ADR-025), donde quedó como **opcional y detrás de un puerto**.

### 4.2 Cómo nos beneficiaría

La mayoría de los mensajes que el diccionario corregido va a mandar a la IA son **inocentes**: «che boludo, aprobé»,
«gracias forro, me salvaste». Gastar cuota del modelo principal en ellos es caro en volumen. JEV puede servir de
**triage**:

- Si JEV dice con **muy alta confianza** que el mensaje es inofensivo, se publica sin consultar al modelo principal.
- Si no está seguro, o le parece dudoso, sigue al modelo principal.

**Ahorro estimado:** en el corpus, cerca de la mitad de los candidatos serían inocentes. Si JEV resuelve aunque sea
una parte de esos con alta confianza, el modelo principal recibe bastantes menos consultas en un pico.

### 4.3 Riesgos

| Riesgo | Por qué importa | Cómo se mitiga |
|---|---|---|
| **Que deje pasar una amenaza** | Un error de JEV publica algo grave sin que lo vea el modelo principal | JEV **solo puede aprobar**, nunca bloquear. Umbral muy alto (por ejemplo, ≥ 0,98 de «inofensivo»). Calibrarlo con el golden: **0 amenazas aprobadas** como requisito para activarlo |
| **No está pensado para moderación ni probado en rioplatense** | Puede confundir el lunfardo | Calibración propia con el corpus antes de activarlo |
| **Suma tiempo** | El corte total es 2,1 s | Darle como máximo ~300 ms; si se pasa, se saltea y sigue al principal |
| **Otro proveedor externo más** | El texto del alumno sale a un tercero más (TypeSafe/OpenRouter) | Revisar su política de datos antes. Ya mandamos texto a OpenAI y Groq, así que es el mismo tipo de riesgo |
| **Dependencia nueva** | `AGENTS.md` exige aprobación para sumar proveedores | Pedir la aprobación y ponerlo detrás de un puerto propio (`ModerationTriagePort`), como recomendó el ADR-025 |

### 4.4 Veredicto

**Conviene probarlo como triage opcional, desactivado por defecto, nunca como juez.** Se activa solo si la calibración
demuestra 0 amenazas aprobadas en el golden y un ahorro real de cuota. Si no, se deja apagado sin tocar nada más.

*Nota de estado (2026-10-25):* Jev ya es elegible como principal o respaldo de la moderación social (`social_moderation`, `kind: decision`) a través del AI Gateway; el rol de triage sigue sin implementar. Se recomienda usarlo de respaldo hasta grabar corpus y examen (R3 de la spec).

## 5. Orden propuesto

### 5.1 Tu propuesta y el ajuste

La propuesta era: 1) IA paga, 2) IA gratuita o JEV, 3) determinístico. El ajuste es sobre **el determinístico**.

- **El determinístico no puede ir último como juez.** El contrato prohíbe aprobar sin verificar: si todas las IAs
  fallan, el determinístico no puede publicar un mensaje dudoso, porque no entiende el contexto.
- **Va primero, como filtro barato.** Ese papel ya lo cumple el diccionario de chat (y la caché): es gratis,
  instantáneo y descarta lo obvio antes de gastar cuota.
- **Lo que va último es la cola.** Si ninguna IA puede responder, el mensaje queda «en revisión» y se reintenta.

### 5.2 Orden recomendado

```
mensaje
 │
 ├─ 0. Caché de chat ............................ gratis, instantáneo
 ├─ 1. Diccionario de chat (DETERMINÍSTICO) ..... gratis, instantáneo
 │      ├─ limpio → se publica
 │      ├─ ofensivo en cualquier contexto → se bloquea
 │      └─ dudoso → pasa a llm-service
 │
 llm-service (presupuesto total 2,1 s)
 ├─ 2. Triage JEV (OPCIONAL, apagado por defecto) ... ~$0,25 / 10.000, ≤ 300 ms
 │      ├─ inofensivo con confianza ≥ umbral → ALLOW
 │      └─ cualquier otro caso → sigue
 ├─ 3. IA PRINCIPAL (paga): safeguard en Groq ....... ~$0,60 / 10.000, contexto + política propia
 │      → ALLOW / BLOCK MEDIUM / BLOCK HIGH (+ aviso)
 ├─ 4. IA DE RESPALDO (gratis): omni-moderation ..... $0, 250/min y 5.000/día
 │      solo si la principal falla, está saturada o sin cupo
 └─ 5. Ninguna disponible → PENDING + cola (se reintenta; nunca se aprueba solo)
```

### 5.3 Por qué este orden

- **La principal va paga** porque es la que mejor resultado dio en la calibración (omni solo no alcanzó las metas del
  golden) y su costo es mínimo (centavos cada 10.000 mensajes). Con la clave paga desaparece el límite de unas 2 por
  minuto, que hoy es el cuello de botella del md de volumen.
- **El respaldo es gratis** porque se usa poco: solo cuando la principal no está.
- **Ojo con el límite diario de omni:** 5.000 por día en el plan gratis. En un pico de examen (~79 candidatos por
  minuto) se agotaría en una hora. Por eso no puede ser la principal sin plan pago.

## 6. Cómo se usa

| Situación | Qué pasa |
|---|---|
| Día normal | El diccionario descarta lo obvio; JEV (si está activo) aprueba lo claramente inofensivo; la principal decide el resto |
| La principal falla o se queda sin cupo | El breaker la saca; decide omni. El panel lo muestra |
| Se agota también omni | El mensaje queda «en revisión». La cola lo retoma cuando haya cupo, primero los más viejos |
| Examen (pico) | El admin activa un perfil de examen desde el panel: más cupo para la principal y JEV encendido si está calibrado |
| Un modelo cambia o se agrega | Hay que recalibrar antes de activarlo (flujo de recalibración del documento 15, §4.3) |

**Presupuesto de tiempo (2,1 s en total):** JEV ≤ 300 ms, principal ≤ 1,5 s y lo que sobra para el respaldo. Si no
alcanza, el mensaje queda «en revisión»; nunca se espera más de 2,1 s.

**Presupuesto de dinero:** un tope mensual en dólares por proveedor. Al llegar al 80 % se avisa al admin; al 100 %,
ese proveedor se desactiva solo y sigue el siguiente.

## 7. Panel de configuración (pestaña «Proveedores» del backoffice)

### 7.1 Qué ve y qué cambia el admin

| Campo | Para qué |
|---|---|
| **Activado / desactivado** | Prender o apagar cada modelo sin tocar código |
| **Rol** | Triage (solo puede aprobar), Principal (decide) o Respaldo (decide si falla el anterior) |
| **Orden** | Arrastrar para reordenar dentro de cada rol |
| **Modelo y versión** | Por ejemplo, `jev-1.13` o `jev-1.14` |
| **Umbral** | Para triage: confianza mínima para aprobar. Para los jueces: umbrales de severidad (pestaña Política) |
| **Timeout** | Tiempo máximo por consulta |
| **Cupo** | Consultas por minuto y por día; reparto entre lo nuevo y la cola |
| **Tope de gasto** | Dólares por mes; aviso al 80 % |
| **Estado en vivo** | Funcionando, breaker abierto o sin cupo; cupo usado y gasto del mes |
| **Probar** | Corre el modelo contra el golden con respuestas guardadas y muestra el resultado |
| **Perfil de examen** | Un conjunto guardado de estos valores que se activa con un clic y vuelve solo al terminar |

Las API keys se siguen cargando en **LLM → Proveedores**; esta pestaña enlaza ahí.

### 7.2 Reglas que el panel hace cumplir

1. **Siempre tiene que haber al menos un juez activo** (Principal o Respaldo). Si el admin apaga todos, el sistema
   avisa que todo quedaría «en revisión» y pide confirmar «modo solo revisión manual».
2. **El triage nunca puede ser el único activo:** no sabe bloquear.
3. **Activar un modelo o cambiar su versión pide recalibrar** (documento 15, §4.3). El admin ve el resultado y elige
   activar la versión recalibrada o la suya con motivo.
4. **Activar JEV exige 0 amenazas aprobadas en el golden.** Si no se cumple, el sistema lo informa y el admin decide
   con motivo, que queda en el historial.
5. **La suma de los timeouts tiene que entrar en el corte total** (2,1 s), y el corte tiene que quedar por debajo del
   de chat (cadena de tiempos del documento 15, §5.3).

## 8. Qué hay que cambiar

| Dónde | Qué | Dueño |
|---|---|---|
| llm-service | Roles de proveedor (triage, principal, respaldo) en lugar de solo PRIORITY/ROUND_ROBIN | G03 |
| llm-service | Adaptador de JEV detrás de un puerto propio, apagado por defecto (necesita aprobación) | G03 |
| llm-service | Cupo por minuto y por día, tope de gasto y medición del costo por consulta | G03 |
| llm-service | Configuración de proveedores en la base, versionada (grupo 2 del documento 15) | G03 |
| Backoffice | Pestaña Proveedores con roles, orden, cupos, gasto, estado, prueba y perfil de examen | G03 (front) |
| Contrato | Aclarar que `classifier_used` puede ser cualquier proveedor activo y que un ALLOW puede venir del triage | G03 + G02 |
| Spec | Sumar roles, cupos, tope de gasto, perfil de examen y la regla del triage | G03 |
| Despliegue | Clave paga de Groq y presupuesto aprobado | Equipo / cátedra |

## 9. Decisiones a tomar

| # | Pregunta | Recomendación |
|---|---|---|
| 1 | ¿Quién paga la clave de Groq y con qué tope mensual? | Clave paga con tope bajo; el costo esperado es de centavos |
| 2 | ¿Probamos JEV? | Sí, como triage apagado, con el criterio de 0 amenazas aprobadas |
| 3 | ¿Omni queda como respaldo gratis o pasamos a un plan pago de OpenAI? | Gratis como respaldo; alcanza para caídas cortas |
| 4 | ¿Perfil de examen automático (por calendario) o manual? | Manual al principio; automático cuando haya datos |
| 5 | ¿Sumamos un modelo local (por ejemplo, embeddings con el módulo `provider-onnx-local` que ya existe) como triage sin costo? | Dejarlo para después; JEV es más rápido de probar |

## 10. Fuentes

- Repositorio: `docs/03-capacidades-de-ia/rag-e-ingesta/04-spike-automatizacion-de-rag.md` §5 y
  `docs/00-gobierno-y-evolucion/adr/ADR-025-arquitectura-doble-implementacion-rag.md`.
- Repositorio: `app/src/main/resources/application.yml` (`llm.moderation.*`) y los adaptadores de
  `moderation/infrastructure/classifier/`.
- [OpenRouter: JEV 1.13](https://openrouter.ai/models/typesafe/jev-1.13) y [guía de JEV en OpenRouter](https://openrouter.ai/docs/guides/community/jev.md).
- [OpenAI: omni-moderation-latest](https://developers.openai.com/api/docs/models/omni-moderation-latest).
- Precios de Groq, de sitios de terceros (sin verificar en la consola):
  [Maxim](https://www.getmaxim.ai/bifrost/llm-cost-calculator/provider/groq/model/gpt-oss-safeguard-20b) y
  [cloudprice.net](https://cloudprice.net/models/groq/openai/gpt-oss-safeguard-20b).
- [Comunidad de Groq: límites del plan gratis](https://community.groq.com/t/is-there-a-free-tier-and-what-are-its-limits/790).
