package ar.edu.utn.frc.tup.piv.llm.openanswer.corpus;

import ar.edu.utn.frc.tup.piv.llm.domain.openanswer.TeacherKeyTerm;
import ar.edu.utn.frc.tup.piv.llm.openanswer.corpus.LexicalCorpus.Language;
import ar.edu.utn.frc.tup.piv.llm.openanswer.corpus.LexicalCorpus.Level;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Acervo de respuestas modelo largas del camino sin IA (registro 2026-11-19): preguntas cuya respuesta modelo tiene
 * más términos que el tope de antes, con los términos que dejaría el docente al corregir. Mide sacar el tope, el
 * umbral según el largo y los términos del docente. Cuatro preguntas salen de las pruebas del 18/11 en el servidor
 * de desarrollo; el resto es sintético. Ver {@code src/test/resources/open-answer/lexical/long/README.md}.
 */
final class LongAnswerCorpus {

  /** Carpeta del acervo de respuestas largas. */
  static final Path DIR = LexicalCorpus.DIR.resolve("long");

  /** Archivo de los casos. */
  static final String CASES = "long-set.jsonl";

  /** Línea de base de cada escenario. */
  static final String BASELINE = "long-baseline.json";

  private LongAnswerCorpus() { }

  /** Tipos de respuesta: uno de cada uno por pregunta, con su nivel esperado. */
  enum Kind {
    @JsonProperty("correct_complete") CORRECT_COMPLETE(Level.CORRECT),
    @JsonProperty("correct_condensed") CORRECT_CONDENSED(Level.CORRECT),
    @JsonProperty("correct_synonyms") CORRECT_SYNONYMS(Level.CORRECT),
    @JsonProperty("partial") PARTIAL(Level.PARTIAL),
    @JsonProperty("incorrect_negated") INCORRECT_NEGATED(Level.INCORRECT),
    @JsonProperty("incorrect_with_terms") INCORRECT_WITH_TERMS(Level.INCORRECT),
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

  /** Pregunta con respuesta modelo larga y los términos que dejaría el docente. */
  record Question(
      String id,
      String topic,
      Language language,
      String statement,
      List<String> references,
      @JsonProperty("reference_answer") String referenceAnswer,
      @JsonProperty("key_terms") List<KeyTerm> keyTerms) {

    /** @return la pregunta como la mide {@link LexicalCorpusReport} */
    LexicalCorpus.Question asLexical() {
      return new LexicalCorpus.Question(id, "long", topic, language, statement, references, referenceAnswer);
    }

    /** @return los términos del docente como los recibe el corrector */
    List<TeacherKeyTerm> teacherTerms() {
      return keyTerms.stream().map(term -> new TeacherKeyTerm(term.term(), term.synonyms())).toList();
    }
  }

  /** Término del docente, con sus sinónimos. */
  record KeyTerm(String term, List<String> synonyms) { }

  /** Caso: una respuesta con el nivel esperado. */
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

  /** @return los casos */
  static List<Case> cases() {
    return OpenAnswerCorpus.lines(DIR.resolve(CASES), Case.class);
  }
}
