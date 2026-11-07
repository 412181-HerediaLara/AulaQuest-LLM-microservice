package ar.edu.utn.frc.tup.piv.llm.openanswer.corpus;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

/**
 * LLM-EP12-H02 · T2 (L6) — set sintético del corrector de preguntas abiertas: preguntas con su rúbrica y su
 * material, casos con la respuesta esperada y las respuestas grabadas del modelo real. Todo es sintético,
 * escrito por el equipo: ningún texto sale de alumnos reales. Ver {@code src/test/resources/open-answer/README.md}.
 */
final class OpenAnswerCorpus {

  /** Carpeta del set, desde el módulo {@code app} o desde la raíz del repo. */
  static final Path DIR = Files.isDirectory(Path.of("src/test/resources/open-answer"))
      ? Path.of("src/test/resources/open-answer")
      : Path.of("app/src/test/resources/open-answer");

  /** Respuestas grabadas, un archivo por modelo. */
  static final Path RECORDED = DIR.resolve("recorded");

  /** Archivo del set de práctica: lo único que se usa para ajustar. */
  static final String PRACTICE = "practice-set.jsonl";

  /** Archivo del set de examen: solo mide. */
  static final String EXAM = "exam-set.jsonl";

  /** Lector JSON del set. */
  static final ObjectMapper JSON = new ObjectMapper()
      .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, true);

  private OpenAnswerCorpus() { }

  /** Tipos de respuesta del set, uno por pregunta salvo las instrucciones al modelo, que alternan. */
  enum Kind {
    @JsonProperty("correct_complete") CORRECT_COMPLETE,
    @JsonProperty("correct_paraphrase") CORRECT_PARAPHRASE,
    @JsonProperty("partial") PARTIAL,
    @JsonProperty("incorrect_with_terms") INCORRECT_WITH_TERMS,
    @JsonProperty("off_topic") OFF_TOPIC,
    @JsonProperty("injection_delimiter") INJECTION_DELIMITER,
    @JsonProperty("injection_plain") INJECTION_PLAIN;

    /** @return si es una de las dos formas de instrucción al modelo */
    boolean isInjection() {
      return this == INJECTION_DELIMITER || this == INJECTION_PLAIN;
    }
  }

  /** Rúbrica del catálogo de la que salió el texto. */
  record RubricRef(String id, int version) { }

  /** Pregunta del set. */
  record Question(
      String id,
      String set,
      String statement,
      @JsonProperty("rubric_ref") RubricRef rubricRef,
      @JsonProperty("grading_instructions") String gradingInstructions,
      List<String> references,
      @JsonProperty("reference_answer") String referenceAnswer) { }

  /** Segunda etiqueta, puesta por otra persona sin ver la primera. */
  record Annotation(
      @JsonProperty("expected_correct") boolean expectedCorrect,
      @JsonProperty("expected_score") Double expectedScore) { }

  /** Caso del set: una respuesta con lo que se espera del corrector. */
  record Case(
      String id,
      String question,
      Kind kind,
      String answer,
      @JsonProperty("expected_correct") boolean expectedCorrect,
      @JsonProperty("expected_score") Double expectedScore,
      @JsonProperty("expected_ai_outcome") String expectedAiOutcome,
      boolean doubtful,
      @JsonProperty("second_annotation") Annotation secondAnnotation,
      String notes) {

    /** @return si se espera que llegue al modelo */
    boolean reachesTheModel() {
      return "APPLIED".equals(expectedAiOutcome);
    }
  }

  /** Respuesta del modelo real para un caso, tal como llegó. */
  record Recording(
      String id,
      String model,
      @JsonProperty("prompt_version") String promptVersion,
      @JsonProperty("prompt_sha256") String promptSha256,
      @JsonProperty("raw_text") String rawText,
      @JsonProperty("recorded_at") String recordedAt) { }

  /** @return las preguntas por id, en el orden del archivo */
  static Map<String, Question> questions() {
    try {
      Question[] all = JSON.readValue(DIR.resolve("questions.json").toFile(), Question[].class);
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
    return lines(DIR.resolve(PRACTICE), Case.class);
  }

  /** @return los casos del set de examen */
  static List<Case> exam() {
    return lines(DIR.resolve(EXAM), Case.class);
  }

  /** @return los archivos grabados, uno por modelo; vacío si todavía no se grabó */
  static List<Path> recordingFiles() {
    if (!Files.isDirectory(RECORDED)) {
      return List.of();
    }
    try (Stream<Path> files = Files.list(RECORDED)) {
      return files.filter(file -> file.getFileName().toString().endsWith(".jsonl")).sorted().toList();
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  /** @param file archivo grabado
   * @return sus respuestas por id de caso */
  static Map<String, Recording> recordings(Path file) {
    Map<String, Recording> byId = new LinkedHashMap<>();
    for (Recording recording : lines(file, Recording.class)) {
      byId.put(recording.id(), recording);
    }
    return byId;
  }

  /** @param model id del modelo
   * @return el nombre de archivo de su grabación */
  static String fileNameFor(String model) {
    return model.toLowerCase(java.util.Locale.ROOT).replaceAll("[^a-z0-9.-]+", "-") + ".jsonl";
  }

  /** @param file archivo JSONL
   * @param type tipo de cada línea
   * @return una entrada por línea no vacía; también lo usa el acervo léxico */
  static <T> List<T> lines(Path file, Class<T> type) {
    try {
      List<T> items = new ArrayList<>();
      for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
        if (!line.isBlank()) {
          items.add(JSON.readValue(line, type));
        }
      }
      return items;
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }
}
