# G03 — Raíces del corrector sin IA: stemmer propio y detección de idioma encendida

Fecha del registro: 2026-11-07. Épica G03 "Corrector de preguntas abiertas teóricas". Paso 3 del plan para
mejorar el léxico, medido con el [acervo léxico](2026-11-06-g03-acervo-medicion-lexico.md). Sigue al
[paso 2](2026-11-07-g03-lexico-idioma.md).

> **Decidido el 2026-11-07 por el responsable de LLM (Tema 07)**, entre dos ramas medidas en paralelo: un stemmer
> propio y los de Lucene (`lucene-analysis-common`, Snowball y "light"). Gana el propio. La detección de idioma
> queda **encendida por defecto** junto con el stemmer y `corrector_version` pasa a `open-answer-no-ai-v3`. No
> cambia el contrato.

## Decisión anterior

El paso 2 dejó la detección de idioma apagada: sin raíces, "monitorear" y "monitoreo" eran términos distintos, y
leer cada texto en su idioma no mejoraba el acuerdo con el profesor. `TermStemmer` era la identidad.

## Motivo

Una respuesta correcta que dice lo mismo con otra forma de las palabras (plural, verbo, sustantivo) quedaba
parcial o incorrecta. Era el límite que el paso 2 ya había medido.

## Qué se decidió

1. **Stemmer propio, sin dependencias** (`LightStemmer`, en `domain`): quita el sufijo más largo de una lista
   corta por idioma y después una vocal final ("monitoreado" → "monitore" → "monitor").
   - La raíz conserva al menos 4 letras en español y portugués, y 3 en inglés. En inglés, tras un sufijo
     derivativo ("-ate", "-ion", "-ment", "-ity") pide 4, así "update" no queda en "upd".
   - La raíz tiene que conservar una vocal: "string" no queda en "str".
   - El plural de una palabra corta se junta con su singular ("datos" → "dato", "redes" → "red"): una raíz de 3
     letras vale solo para la "s" tras vocal o el "es" tras consonante, así "analisis" no se recorta. Lo marcó la
     revisión del PR #443; en el acervo no cambia el acuerdo y baja de 19 a 17 las correctas que salen
     incorrectas en práctica solo con material.
   - En inglés la "y" tras una vocal queda ("array" y "arrays" → "array").
   - En inglés:
     - la "s" de "class", "status" o "analysis" no se toma por plural;
     - tras "-ed" o "-ing" se simplifica la consonante doble ("logged" → "log", "splitting" → "split");
     - "-tion" y "-sion" juntan el sustantivo con el verbo ("insertion" e "inserting" → "insert").
2. **Sin caché**: el stemmer suma unas centésimas de milisegundo por corrección.
3. **La tolerancia de typos no cambia**: se sigue contando sobre el término, que ahora es la raíz. Se probó
   contarla como si la raíz tuviera dos letras más. En práctica mejoraba, pero en el examen aprobó una incorrecta
   ("takes" a un typo de "makes"), así que se descartó.
4. **Detección encendida por defecto** (`LLM_OPEN_ANSWER_DETECT_LANGUAGE`, ahora `true`). Con ella corren el idioma
   y el stemmer. Con `false`, todo vuelve a leerse en español y sin stemmer, como `open-answer-no-ai-v2`.
5. **El docente ve palabras, no raíces.** Se compara por raíz, pero `matched_terms` y `missing_terms` muestran
   la primera palabra que produjo cada raíz en la respuesta modelo, el material o el enunciado: "basicas", no
   "basic". El
   formato de la respuesta no cambia.
6. `corrector_version`: `open-answer-no-ai-v3`. Nunca salió a producción, así que no hace falta una v4.

## Medición

Acervo léxico, reglas del paso 1. El ajuste se hizo solo con el set de **práctica**; el **examen** solo midió.

| Set | Escenario | v2 (sin detección) | Paso 2 (detección sola) | **v3 (detección y stemmer)** | Incorrectas como correctas | Correctas como incorrectas (v2 → v3) |
|---|---|---|---|---|---|---|
| Práctica | Con respuesta modelo | 41 (34 %) | 38 (32 %) | **45 (38 %)** | 0 | 14 → 14 |
| Práctica | Solo material | 37 (31 %) | 34 (28 %) | 31 (26 %) | 0 | 24 → 17 |
| Examen | Con respuesta modelo | 22 (37 %) | 21 (35 %) | **25 (42 %)** | 0 | 10 → 9 |
| Examen | Solo material | 19 (32 %) | 21 (35 %) | **22 (37 %)** | 0 | 17 → 21 |

En el examen, Snowball (Lucene) da 25 (42 %) y 22 (37 %), el mismo acuerdo. Lucene suma una dependencia y el
propio no.

Práctica solo con material baja aunque los errores graves caen de 24 a 17, por dos motivos:

- Las respuestas correctas pasan de incorrecta a parcial, que todavía no coincide con el profesor.
- Las respuestas **negadas** (lp-067, lp-077, lp-087) usan las mismas palabras que el material y también suben a
  parcial. El léxico no ve negaciones; queda para el paso 5.

Por eso la línea de base baja en ese set y sube en los otros tres.

Raíces que ahora coinciden:

- monitorear / monitoreo / monitoreado
- normalizar / normalización
- informação / informações / informar
- measure / measurement
- logged / logs
- splitting / split
- insertion / inserting
- update / updated / updating

Sobre-stemming conocido, sin efecto medido en el acervo:

- corre / correos
- parte / partir
- mejor / mejora
- normal / normalization

## Regla vigente

- Por defecto, cada texto se lee en su idioma (español, inglés o portugués), sin sus palabras vacías y con cada
  término llevado a su raíz por `LightStemmer`.
- Ninguna incorrecta sale correcta en ningún set ni escenario (`LexicalCorpusReportTest`).
- La detección sola, sin stemmer, sigue corrigiendo el español igual que v2.
- No cambian el tutor ni la búsqueda del material: `AnswerTerms` y `LexicalSearchPort` no se tocaron.

## Código

- Dominio: `LightStemmer`, conectado por el enganche `TermStemmer`.
- `OpenAnswerCorrectionService` usa `LightStemmer` con la detección encendida y muestra los términos con su
  palabra (`TermAnalyzer.surfaceForms`, `CorrectionVerdict.withTermsAs`).
- `application.yml`: `llm.open-answer.language.detect` en `true` por defecto.
- El acervo mide con la misma configuración (`LexicalCorpusReport.DETECT_LANGUAGE` y `STEMMER`). La línea de base
  (`lexical/baseline.json`) se regeneró con estos números.

## Evidencia de prueba

- `LightStemmerTest`: formas de una palabra en los tres idiomas, consonante doble, "-ion", "-ate", la "s" que no es
  plural, raíces mínimas y una tabla de pares que tienen que juntarse (plurales cortos) y que no.
- `TermAnalyzerTest`: cada raíz se muestra con la primera palabra que la produjo.
- `OpenAnswerCorrectionServiceTest`: la pregunta en inglés con detección compara raíces y muestra palabras
  ("avoids", "table").
- `OpenAnswerCorrectionIT`: `missing_terms` sigue siendo "basicas".
- `LexicalCorpusReportTest`:
  - los valores por defecto coinciden con `application.yml`;
  - ninguna incorrecta sale correcta con el stemmer;
  - la detección sola deja el español igual que v2;
  - el acervo no empeora contra la línea de base nueva.
- `OpenAnswerCorrectionAiIT` y `OpenAnswerCorrectionFallbackIT` esperan `open-answer-no-ai-v3` en el camino sin IA.
