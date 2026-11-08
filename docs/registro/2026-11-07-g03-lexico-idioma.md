
# G03 — Idioma del corrector sin IA: detección y palabras vacías por idioma

Fecha del registro: 2026-11-07. Épica G03 "Corrector de preguntas abiertas teóricas". Paso 2 del plan para
mejorar el léxico, medido con el [acervo léxico](2026-11-06-g03-acervo-medicion-lexico.md). Sigue al
[paso 1](2026-11-06-g03-lexico-terminos-clave.md).

> **Decidido el 2026-11-07 por el responsable de LLM (Tema 07).** Por defecto **no cambia** el resultado del
> camino sin IA: la detección queda apagada y `corrector_version` sigue en `open-answer-no-ai-v2`. Encendida
> (`llm.open-answer.language.detect=true`), sale `open-answer-no-ai-v3`. No cambia el contrato.

## Decisión anterior

El corrector sin IA leía todo en español: las palabras vacías eran solo las del español (`AnswerTerms`), aunque
la pregunta o la respuesta estuvieran en inglés o en portugués. La interfaz de la plataforma está en tres
idiomas, pero lo que escribe el docente o el alumno no se traduce.

## Motivo

En inglés y en portugués, palabras como "the", "and", "that" o "uma" contaban como términos clave, y la
respuesta las "cubría" casi siempre. La cobertura subía por palabras que no dicen nada del tema. Además, el
stemmer del paso 3 necesita saber el idioma de cada texto.

## Qué se decidió

1. **Detector de idioma propio, sin dependencias** (`LanguageDetector`): cuenta las palabras vacías de cada
   idioma (español, inglés, portugués) y gana el que tiene más, con al menos 2 y sin empate.
   - **La pregunta** se lee con el enunciado, la respuesta modelo y el material juntos, que son los textos más
     largos. Sin señal, español.
   - **La respuesta** se lee sola; si es corta o es una lista de términos, vale el idioma de la pregunta.
2. **Palabras vacías por idioma** (`TermLanguage`). El español usa la lista de `AnswerTerms`, así un texto en
   español se corrige **exactamente igual** que antes. El portugués incluye los pronombres enclíticos
   ("separá-las" → "las") y los auxiliares "ter" y "seja", como el español ya tiene "tiene" y "ser".
3. **Enganche del stemmer** (`TermStemmer`): `palabra + idioma → raíz`, con la identidad por ahora.
   `TermAnalyzer` junta idioma y stemmer, y lo usan `KeyTerms` y `CoverageCorrector` con métodos nuevos; las
   firmas anteriores leen en español y dan lo mismo que antes.
4. **Apagado por defecto** (`llm.open-answer.language.detect`, `LLM_OPEN_ANSWER_DETECT_LANGUAGE`, por defecto
   `false`), por la medición de abajo.
5. `corrector_version`: `open-answer-no-ai-v3` con la detección encendida y las reglas del paso 1. Con otras
   reglas, `open-answer-no-ai-v3-custom-m<N>-stmt|nostmt`. Apagada, todo sigue como en el paso 1.

## Medición

Acervo léxico, con las reglas del paso 1. Las 18 preguntas y todas las respuestas largas se detectan en su
idioma.

| Set | Escenario | Sin detección (hoy) | Con detección | Incorrectas como correctas | Correctas como incorrectas |
|---|---|---|---|---|---|
| Práctica | Con respuesta modelo | 41 (34 %) | 38 (32 %) | 0 → 0 | 14 → 15 |
| Práctica | Solo material | 37 (31 %) | 34 (28 %) | 0 → 0 | 24 → 30 |
| Examen | Con respuesta modelo | 22 (37 %) | 21 (35 %) | 0 → 0 | 10 → 10 |
| Examen | Solo material | 19 (32 %) | 21 (35 %) | 0 → 0 | 17 → 18 |

Por idioma, el español no cambia en ningún set. El inglés y el portugués pierden la cobertura que les daban
las palabras vacías ("the", "uma"): una respuesta completa en portugués queda en 0,69, bajo el 0,70 de
aceptación, porque dice lo mismo con otras formas de las palabras ("capacidade" frente a "poder"). Es el mismo
límite que el español ya tenía sin stemmer.

**Conclusión:** detectar el idioma es correcto, pero **sin stemmer no mejora el acuerdo**, así que no se
enciende ni se actualiza la línea de base. Ajustar más las listas con el set de práctica no movió los números, y
seguir afinándolas sería ajustarlas a medida del set. Las ramas del paso 3 (stemmer propio y Lucene) encienden
la detección junto con su stemmer y miden la combinación contra esta línea de base.

## Regla vigente

- Por defecto, todo se lee en español, como en el paso 1.
- Con `llm.open-answer.language.detect=true`, cada texto se lee con las palabras vacías de su idioma.
- Ninguna incorrecta sale correcta con la detección encendida, en ningún set ni escenario
  (`LexicalCorpusReportTest`).
- No cambian el tutor ni la búsqueda del material: `AnswerTerms` y `LexicalSearchPort` no se tocaron.

## Código

- Dominio: `TermLanguage`, `LanguageDetector`, `TermStemmer`, `TermAnalyzer`; `KeyTerms.of(..., TermAnalyzer)` y
  `CoverageCorrector.correct(..., TermAnalyzer)`.
- `OpenAnswerLanguageProperties` (`llm.open-answer.language.*`), opcional como las del paso 1.
- `OpenAnswerCorrectionService` detecta el idioma si está encendido y arma la versión.
- El acervo mide con la misma configuración, y un test controla que coincida con `application.yml`.

## Evidencia de prueba

- `LanguageDetectorTest`, `TermAnalyzerTest` (español idéntico a antes, palabras vacías del inglés, enganche del
  stemmer) y `OpenAnswerLanguagePropertiesTest`.
- `OpenAnswerCorrectionServiceTest`: una pregunta en inglés con y sin detección, y la versión con otras reglas.
- `LexicalCorpusReportTest`: los valores por defecto coinciden con `application.yml`, y con la detección
  encendida ninguna incorrecta sale correcta y el español da lo mismo.
- La línea de base del acervo no cambia.
