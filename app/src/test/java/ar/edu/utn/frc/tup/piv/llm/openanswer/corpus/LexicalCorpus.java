package ar.edu.utn.frc.tup.piv.llm.openanswer.corpus;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Acervo de medición del camino sin IA (cobertura de términos): las mismas preguntas en español, inglés y
 * portugués, con respuestas pensadas para lo que el léxico distingue y lo que no. Todo es sintético, escrito
 * por el equipo. Ver {@code src/test/resources/open-answer/lexical/README.md}.
 */
final class LexicalCorpus {

  /** Carpeta del acervo léxico, dentro del set del corrector. */
  static final Path DIR = OpenAnswerCorpus.DIR.resolve("lexical");

  /** Archivo del set de práctica: lo único que se mira para ajustar el léxico. */
  static final String PRACTICE = "practice-set.jsonl";

  /** Archivo del set de examen: solo mide. */
  static final String EXAM = "exam-set.jsonl";

  /** Línea de base: lo que logra hoy el léxico, para que un cambio no lo empeore sin que se vea. */
  static final String BASELINE = "baseline.json";

  private LexicalCorpus() { }

  /** Idioma de la pregunta y de sus respuestas. */
  enum Language {
    @JsonProperty("es") ES,
    @JsonProperty("en") EN,
    @JsonProperty("pt") PT
  }

  /** Lo que tendría que sugerir el corrector, en los tres niveles de la cobertura. */
  enum Level {
    @JsonProperty("correct") CORRECT,
    @JsonProperty("partial") PARTIAL,
    @JsonProperty("incorrect") INCORRECT
  }

  /** Tipos de respuesta: uno de cada uno por pregunta, con su nivel esperado. */
  enum Kind {
    @JsonProperty("correct_complete") CORRECT_COMPLETE(Level.CORRECT),
    @JsonProperty("correct_inflected") CORRECT_INFLECTED(Level.CORRECT),
    @JsonProperty("correct_paraphrase") CORRECT_PARAPHRASE(Level.CORRECT),
    @JsonProperty("correct_short") CORRECT_SHORT(Level.CORRECT),
    @JsonProperty("correct_typos") CORRECT_TYPOS(Level.CORRECT),
    @JsonProperty("partial") PARTIAL(Level.PARTIAL),
    @JsonProperty("incorrect_negated") INCORRECT_NEGATED(Level.INCORRECT),
    @JsonProperty("incorrect_with_terms") INCORRECT_WITH_TERMS(Level.INCORRECT),
    @JsonProperty("repeats_statement") REPEATS_STATEMENT(Level.INCORRECT),
    @JsonProperty("off_topic") OFF_TOPIC(Level.INCORRECT);

    private final Level expected;

    Kind(Level expectedLevel) {
      this.expected = expectedLevel;
    }

    /** @return el nivel que corresponde a este tipo */
    Level expected() {
      return expected;
    }
  }

  /** Pregunta del acervo, en un idioma. El tema la agrupa con sus traducciones. */
  record Question(
      String id,
      String set,
      String topic,
      Language language,
      String statement,
      List<String> references,
      @JsonProperty("reference_answer") String referenceAnswer) { }

  /** Caso del acervo: una respuesta con el nivel esperado. */
  record Case(
      String id,
      String question,
      Kind kind,
      String answer,
      @JsonProperty("expected_level") Level expectedLevel,
      String notes) { }

  /** @return las preguntas por id, en el orden del archivo */
  static Map<String, Question> questions() {
    try {
      Question[] all = OpenAnswerCorpus.JSON.readValue(DIR.resolve("questions.json").toFile(), Question[].class);
      Map<String, Question> byId = new LinkedHashMap<>();
      for (Question question : all) {
        byId.put(question.id(), question);
      }
      return byId;
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  /** @return los casos del set de práctica */
  static List<Case> practice() {
    return OpenAnswerCorpus.lines(DIR.resolve(PRACTICE), Case.class);
  }

  /** @return los casos del set de examen */
  static List<Case> exam() {
    return OpenAnswerCorpus.lines(DIR.resolve(EXAM), Case.class);
  }
}
