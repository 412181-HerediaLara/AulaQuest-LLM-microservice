package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import ar.edu.utn.frc.tup.piv.llm.domain.generator.QuestionAnswer;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.QuestionType;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Convierte la respuesta de cada tipo de pregunta al JSON de la columna
 * {@code answer} de {@code generation_draft_questions} y de vuelta. Los
 * tipos originales aceptan las formas viejas; los nuevos fallan si falta
 * un campo.
 */
final class DraftAnswerJson {

  /** Clave JSON para la respuesta correcta. */
  static final String CORRECT_ANSWER = "correct_answer";
  /** Clave de la forma vieja de verdadero o falso. */
  private static final String CORRECT_LEGACY = "correct";
  /** Clave de la forma vieja de una sola palabra. */
  private static final String KEY_LEGACY = "key";
  /** Respuesta esperada en el JSON de desarrollo. */
  private static final String EXPECTED_ANSWER = "expected_answer";
  /** Clave de la forma vieja de la respuesta guía. */
  private static final String EXPECTED_ANSWER_LEGACY = "expectedAnswer";
  /** Índice de la opción correcta en el JSON de opción múltiple. */
  static final String CORRECT_OPTION_INDEX = "correct_option_index";
  /** Clave de la forma vieja del índice correcto. */
  private static final String CORRECT_OPTION_INDEX_LEGACY = "correctIndex";
  /** Correctas de una pregunta con varias; con una sola, el índice. */
  private static final String CORRECT_OPTION_INDEXES = "correct_option_indexes";
  /** Pares de emparejar en el JSON de la respuesta. */
  private static final String PAIRS = "pairs";
  /** Elemento izquierdo de un par. */
  private static final String LEFT = "left";
  /** Elemento derecho de un par. */
  private static final String RIGHT = "right";
  /** Elementos de ordenar, en el orden correcto. */
  private static final String ORDERED_ITEMS = "ordered_items";
  /** Texto de completar, con un marcador por hueco. */
  static final String TEXT = "text";
  /** Huecos de completar. */
  private static final String GAPS = "gaps";
  /** Opciones de un hueco. */
  static final String OPTIONS = "options";
  /** Opción correcta de un hueco. */
  private static final String CORRECT_INDEX = "correct_index";

  /** Serializador JSON. */
  private final ObjectMapper mapper;

  /** @param mapperParam serializador Jackson */
  DraftAnswerJson(ObjectMapper mapperParam) {
    this.mapper = mapperParam;
  }

  /** @param answer respuesta de la pregunta, o null si falló
   * @return el JSON de la columna answer, o null */
  String write(QuestionAnswer answer) {
    if (answer == null) {
      return null;
    }
    try {
      if (answer instanceof QuestionAnswer.Choice c) {
        return mapper.writeValueAsString(
            c.hasSeveralCorrect()
                ? Map.of(OPTIONS, c.options(), CORRECT_OPTION_INDEXES, c.correctIndexes())
                : Map.of(OPTIONS, c.options(), CORRECT_OPTION_INDEX, c.correctIndex()));
      }
      if (answer instanceof QuestionAnswer.TrueFalse tf) {
        return mapper.writeValueAsString(Map.of(CORRECT_ANSWER, tf.correct()));
      }
      if (answer instanceof QuestionAnswer.SingleWord sw) {
        return mapper.writeValueAsString(Map.of(CORRECT_ANSWER, sw.key()));
      }
      if (answer instanceof QuestionAnswer.Essay essay) {
        return mapper.writeValueAsString(Map.of(EXPECTED_ANSWER, essay.expectedAnswer()));
      }
      if (answer instanceof QuestionAnswer.Matching matching) {
        return mapper.writeValueAsString(Map.of(PAIRS, matching.pairs().stream()
            .map(pair -> Map.of(LEFT, pair.left(), RIGHT, pair.right())).toList()));
      }
      if (answer instanceof QuestionAnswer.Ordering ordering) {
        return mapper.writeValueAsString(Map.of(ORDERED_ITEMS, ordering.orderedItems()));
      }
      if (answer instanceof QuestionAnswer.MissingWord missing) {
        return mapper.writeValueAsString(Map.of(TEXT, missing.text(), GAPS, missing.gaps().stream()
            .map(gap -> Map.of(OPTIONS, gap.options(), CORRECT_INDEX, gap.correctIndex())).toList()));
      }
      if (answer instanceof QuestionAnswer.Numeric numeric) {
        return mapper.writeValueAsString(ClozeAnswerJson.numericModel(numeric));
      }
      if (answer instanceof QuestionAnswer.Cloze cloze) {
        return mapper.writeValueAsString(ClozeAnswerJson.clozeModel(cloze));
      }
      throw new IllegalArgumentException("Respuesta desconocida: " + answer.getClass());
    } catch (JsonProcessingException e) {
      throw new IllegalStateException("Error al serializar answer", e);
    }
  }

  /** @param type tipo guardado de la pregunta
   * @param json JSON de la columna answer
   * @return la respuesta, o null si no hay */
  QuestionAnswer read(QuestionType type, String json) {
    if (json == null || json.isBlank()) {
      return null;
    }
    try {
      JsonNode node = mapper.readTree(json);
      return switch (type) {
        case MULTIPLE_CHOICE -> {
          List<String> options = new ArrayList<>();
          if (node.has(OPTIONS)) {
            node.get(OPTIONS).forEach(opt -> options.add(opt.asText()));
          }
          if (node.has(CORRECT_OPTION_INDEXES)) {
            List<Integer> correct = new ArrayList<>();
            node.get(CORRECT_OPTION_INDEXES).forEach(index -> correct.add(index.asInt()));
            yield new QuestionAnswer.Choice(options, correct);
          }
          int correctIndex =
              node.has(CORRECT_OPTION_INDEX)
                  ? node.get(CORRECT_OPTION_INDEX).asInt()
                  : node.path(CORRECT_OPTION_INDEX_LEGACY).asInt(0);
          yield new QuestionAnswer.Choice(options, correctIndex);
        }
        case TRUE_FALSE -> {
          boolean val =
              node.has(CORRECT_ANSWER)
                  ? node.get(CORRECT_ANSWER).asBoolean()
                  : node.path(CORRECT_LEGACY).asBoolean();
          yield new QuestionAnswer.TrueFalse(val);
        }
        case SHORT_ANSWER -> {
          String val =
              node.has(CORRECT_ANSWER)
                  ? node.get(CORRECT_ANSWER).asText()
                  : node.path(KEY_LEGACY).asText("");
          yield new QuestionAnswer.SingleWord(val);
        }
        case OPEN_ANSWER -> {
          String val =
              node.has(EXPECTED_ANSWER)
                  ? node.get(EXPECTED_ANSWER).asText()
                  : node.path(EXPECTED_ANSWER_LEGACY).asText("");
          yield new QuestionAnswer.Essay(val);
        }
        case MATCHING -> {
          List<QuestionAnswer.Pair> pairs = new ArrayList<>();
          requiredArray(node, PAIRS).forEach(
              pair -> pairs.add(new QuestionAnswer.Pair(requiredText(pair, LEFT), requiredText(pair, RIGHT))));
          yield new QuestionAnswer.Matching(pairs);
        }
        case ORDERING -> new QuestionAnswer.Ordering(requiredTexts(node, ORDERED_ITEMS));
        case MISSING_WORD -> {
          List<QuestionAnswer.Gap> gaps = new ArrayList<>();
          requiredArray(node, GAPS).forEach(
              gap -> gaps.add(new QuestionAnswer.Gap(requiredTexts(gap, OPTIONS), requiredInt(gap, CORRECT_INDEX))));
          yield new QuestionAnswer.MissingWord(requiredText(node, TEXT), gaps);
        }
        case NUMERIC -> ClozeAnswerJson.readNumeric(node);
        case CLOZE -> ClozeAnswerJson.readCloze(node);
      };
    } catch (JsonProcessingException e) {
      throw new IllegalStateException("Error al leer respuesta JSON", e);
    }
  }

  // Los tipos nuevos no tienen formas viejas: un campo que falta es un dato
  // roto.
  // Detecta ausencia o tipo incorrecto; lo vacío lo frena la escritura.
  static JsonNode requiredArray(JsonNode node, String field) {
    JsonNode value = node.path(field);
    if (!value.isArray()) {
      throw new IllegalStateException("La respuesta guardada no tiene la lista " + field);
    }
    return value;
  }

  static String requiredText(JsonNode node, String field) {
    JsonNode value = node.path(field);
    if (!value.isTextual()) {
      throw new IllegalStateException("La respuesta guardada no tiene el texto " + field);
    }
    return value.asText();
  }

  static int requiredInt(JsonNode node, String field) {
    JsonNode value = node.path(field);
    if (!value.isIntegralNumber()) {
      throw new IllegalStateException("La respuesta guardada no tiene el número " + field);
    }
    return value.asInt();
  }

  static List<String> requiredTexts(JsonNode node, String field) {
    List<String> values = new ArrayList<>();
    requiredArray(node, field).forEach(value -> {
      if (!value.isTextual()) {
        throw new IllegalStateException("La respuesta guardada tiene un elemento no textual en " + field);
      }
      values.add(value.asText());
    });
    return values;
  }
}
