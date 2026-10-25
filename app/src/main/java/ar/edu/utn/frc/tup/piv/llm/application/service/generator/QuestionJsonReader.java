package ar.edu.utn.frc.tup.piv.llm.application.service.generator;

import ar.edu.utn.frc.tup.piv.llm.domain.ai.JsonObjectExtractor;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.GeneratedQuestion;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.GeneratorLimits;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.InvalidQuestionException;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.PlanSlot;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.QuestionAnswer;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.SourceFragment;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Lee y valida el JSON de una pregunta devuelto por el modelo. El esquema de
 * cada tipo está en docs/03-capacidades-de-ia/04-esquema-preguntas-teoricas.md
 * y los límites salen de {@link GeneratorLimits.QuestionLimits}.
 */
public final class QuestionJsonReader {

  /** Cerco de código que algunos modelos agregan alrededor del JSON. */
  private static final Pattern CODE_FENCE =
      Pattern.compile("^```(?:json)?\\s*(.*?)\\s*```$", Pattern.DOTALL | Pattern.CASE_INSENSITIVE);

  /** Lector JSON. */
  private final ObjectMapper mapper;
  /** Límites de cada pregunta. */
  private final GeneratorLimits.QuestionLimits limits;
  /** Lector de emparejar, ordenar y completar. */
  private final StructuredAnswerReader structured;
  /** Lector de Cloze. */
  private final ClozeAnswerReader cloze;

  /**
   * Crea el lector.
   *
   * @param mapperParam lector JSON
   * @param limitsParam límites configurados del generador
   */
  public QuestionJsonReader(ObjectMapper mapperParam, GeneratorLimits limitsParam) {
    this.mapper = mapperParam;
    this.limits = limitsParam.question();
    this.structured = new StructuredAnswerReader(this.limits);
    this.cloze = new ClozeAnswerReader(this.limits, this::readChoice, this::readSingleWord);
  }

  /** @return cantidad exacta de opciones que exige una pregunta de opción múltiple */
  public int choiceOptions() {
    return limits.choiceOptions();
  }

  /** Lee la pregunta del modelo; si incumple el esquema falla con todos los
   * errores juntos en una InvalidQuestionException.
   * @param json respuesta del modelo
   * @param slot lugar del plan que debía cubrir
   * @param source fragmento del que salió la pregunta
   * @return pregunta validada con la dificultad del plan y su fuente */
  public GeneratedQuestion read(String json, PlanSlot slot, SourceFragment source) {
    return readQuestion(json, slot, source, false);
  }

  /** Lee la pregunta editada por el docente con las mismas reglas; solo acá
   * se respetan los puntos de cada hueco de Cloze.
   * @param json pregunta editada
   * @param slot tipo y dificultad de la pregunta
   * @param source fragmento del que salió la pregunta
   * @return pregunta validada con los puntos del docente */
  public GeneratedQuestion readEdition(String json, PlanSlot slot, SourceFragment source) {
    return readQuestion(json, slot, source, true);
  }

  private GeneratedQuestion readQuestion(
      String json, PlanSlot slot, SourceFragment source, boolean teacherPoints) {
    JsonNode root = parse(json);
    List<String> errors = new ArrayList<>();
    if (!slot.type().name().equals(text(root, "type"))) {
      errors.add("type debe ser " + slot.type().name());
    }
    String statement = text(root, "statement");
    checkLength(statement, "statement", limits.statement(), errors);
    QuestionAnswer answer =
        switch (slot.type()) {
          case MULTIPLE_CHOICE -> readChoice(root, errors);
          case TRUE_FALSE -> readTrueFalse(root, errors);
          case SHORT_ANSWER -> readSingleWord(root, errors);
          case OPEN_ANSWER -> readEssay(root, errors);
          case MATCHING -> structured.readMatching(root, errors);
          case ORDERING -> structured.readOrdering(root, errors);
          case MISSING_WORD -> structured.readMissingWord(root, errors);
          case NUMERIC -> ClozeAnswerReader.readNumeric(root, errors);
          case CLOZE -> cloze.readCloze(root, errors, teacherPoints);
        };
    if (!errors.isEmpty()) {
      throw new InvalidQuestionException(errors);
    }
    return new GeneratedQuestion(statement.trim(), answer, slot.difficulty(), source);
  }

  private JsonNode parse(String json) {
    String body = json == null ? "" : json.trim();
    var fenced = CODE_FENCE.matcher(body);
    if (fenced.matches()) {
      body = fenced.group(1);
    }
    body = JsonObjectExtractor.extract(body);
    try {
      JsonNode root = mapper.readTree(body);
      if (root == null || !root.isObject()) {
        throw new InvalidQuestionException(List.of("la respuesta debe ser un objeto JSON"));
      }
      return root;
    } catch (JsonProcessingException e) {
      throw new InvalidQuestionException(List.of("la respuesta no es JSON válido"), e);
    }
  }

  private QuestionAnswer readChoice(JsonNode root, List<String> errors) {
    JsonNode optionsNode = root.path("options");
    List<String> options = new ArrayList<>();
    if (optionsNode.isArray()) {
      optionsNode.forEach(option -> options.add(option.isTextual() ? option.asText().trim() : ""));
    }
    if (options.size() != limits.choiceOptions()) {
      errors.add("options debe tener exactamente " + limits.choiceOptions() + " opciones");
    }
    Set<String> distinct = new HashSet<>();
    boolean repeated = false;
    GeneratorLimits.LengthRange optionLength =
        new GeneratorLimits.LengthRange(1, limits.optionMaxChars());
    for (String option : options) {
      checkLength(option, "cada opción", optionLength, errors);
      repeated |= !distinct.add(option.toLowerCase(Locale.ROOT));
    }
    if (repeated) {
      errors.add("las opciones deben ser distintas entre sí");
    }
    JsonNode index = root.path("correctOptionIndex");
    if (!index.canConvertToInt() || !index.isIntegralNumber()
        || index.asInt() < 0 || index.asInt() >= options.size()) {
      errors.add("correctOptionIndex debe indicar una sola opción existente");
    }
    return new QuestionAnswer.Choice(options, index.canConvertToInt() ? index.asInt(-1) : -1);
  }

  private static QuestionAnswer readTrueFalse(JsonNode root, List<String> errors) {
    JsonNode answer = root.path("correctAnswer");
    if (!answer.isBoolean()) {
      errors.add("correctAnswer debe ser true o false");
    }
    return new QuestionAnswer.TrueFalse(answer.asBoolean());
  }

  private QuestionAnswer readSingleWord(JsonNode root, List<String> errors) {
    String key = text(root, "correctAnswer").trim();
    checkLength(
        key, "correctAnswer", new GeneratorLimits.LengthRange(1, limits.singleWordMaxChars()), errors);
    if (key.chars().anyMatch(Character::isWhitespace)) {
      errors.add("correctAnswer debe ser una sola palabra");
    }
    return new QuestionAnswer.SingleWord(key);
  }

  private QuestionAnswer readEssay(JsonNode root, List<String> errors) {
    String expected = text(root, "expectedAnswer").trim();
    checkLength(expected, "expectedAnswer", limits.essayAnswer(), errors);
    return new QuestionAnswer.Essay(expected);
  }

  private static String text(JsonNode root, String field) {
    JsonNode node = root.path(field);
    return node.isTextual() ? node.asText() : "";
  }

  private static void checkLength(
      String value, String field, GeneratorLimits.LengthRange range, List<String> errors) {
    int length = value.trim().length();
    if (length < range.min() || length > range.max()) {
      errors.add(field + " debe tener entre " + range.min() + " y " + range.max() + " caracteres");
    }
  }
}
