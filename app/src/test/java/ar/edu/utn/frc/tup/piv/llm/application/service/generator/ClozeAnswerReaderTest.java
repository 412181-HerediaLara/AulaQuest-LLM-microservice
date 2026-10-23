package ar.edu.utn.frc.tup.piv.llm.application.service.generator;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;

import ar.edu.utn.frc.tup.piv.llm.domain.generator.Difficulty;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.GeneratorFixtures;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.GeneratorLimits;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.InvalidQuestionException;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.PlanSlot;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.QuestionAnswer;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.QuestionType;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.SourceFragment;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class ClozeAnswerReaderTest {

  private static final String STATEMENT = "¿Cuántas posiciones tiene la tabla del ejemplo?";
  private static final String CLOZE_TEXT = "Una tabla hash se ___ cuando su carga supera ___.";
  private static final String WORD_BLANK = "{\"type\":\"SHORT_ANSWER\",\"correctAnswer\":\"redimensiona\"}";
  private static final String NUMERIC_BLANK = "{\"type\":\"NUMERIC\",\"expectedValue\":0.75,\"tolerance\":0}";
  private static final String CHOICE_BLANK =
      "{\"type\":\"MULTIPLE_CHOICE\",\"options\":[\"a\",\"b\",\"c\",\"d\"],\"correctOptionIndex\":2}";

  private final QuestionJsonReader reader =
      new QuestionJsonReader(new ObjectMapper(), GeneratorLimits.defaults());
  private final SourceFragment source = GeneratorFixtures.fragment(UUID.randomUUID(), "a.pdf", 4, 2);

  private static String numeric(String fields) {
    return "{\"type\":\"NUMERIC\",\"statement\":\"" + STATEMENT + "\"" + fields + "}";
  }

  private static String cloze(String text, String blanks) {
    return "{\"type\":\"CLOZE\",\"statement\":\"" + STATEMENT + "\",\"text\":\"" + text
        + "\",\"blanks\":[" + blanks + "]}";
  }

  private QuestionAnswer read(String json, QuestionType type) {
    return reader.read(json, new PlanSlot(type, Difficulty.MEDIUM), source).answer();
  }

  private List<String> errorsOf(String json, QuestionType type) {
    return assertThrows(
            InvalidQuestionException.class,
            () -> reader.read(json, new PlanSlot(type, Difficulty.MEDIUM), source))
        .errors();
  }

  private List<String> editionErrorsOf(String json) {
    return assertThrows(
            InvalidQuestionException.class,
            () -> reader.readEdition(json, new PlanSlot(QuestionType.CLOZE, Difficulty.MEDIUM), source))
        .errors();
  }

  @Test
  void readsANumericQuestionWithItsValueAndTolerance() {
    assertThat(read(numeric(",\"expectedValue\":3.5,\"tolerance\":0.1"), QuestionType.NUMERIC))
        .isEqualTo(new QuestionAnswer.Numeric(new BigDecimal("3.5"), new BigDecimal("0.1")));
    assertThat(read(numeric(",\"expectedValue\":-8,\"tolerance\":0"), QuestionType.NUMERIC))
        .isEqualTo(new QuestionAnswer.Numeric(new BigDecimal("-8"), BigDecimal.ZERO));
  }

  @Test
  void numericNeedsANumberAndANonNegativeTolerance() {
    assertThat(errorsOf(numeric(",\"expectedValue\":\"3\",\"tolerance\":0"), QuestionType.NUMERIC))
        .containsExactly("expectedValue debe ser un número");
    assertThat(errorsOf(numeric(",\"expectedValue\":3,\"tolerance\":-1"), QuestionType.NUMERIC))
        .containsExactly("tolerance debe ser un número mayor o igual a 0");
    assertThat(errorsOf(numeric(""), QuestionType.NUMERIC))
        .containsExactly(
            "expectedValue debe ser un número", "tolerance debe ser un número mayor o igual a 0");
  }

  @Test
  void readsAClozeQuestionWithOnePointPerBlankWhenTheModelProposesNone() {
    var answer =
        read(cloze("Se ___ al superar ___; usa ___.", WORD_BLANK + "," + NUMERIC_BLANK + "," + CHOICE_BLANK),
            QuestionType.CLOZE);

    assertThat(answer)
        .isEqualTo(
            new QuestionAnswer.Cloze(
                "Se ___ al superar ___; usa ___.",
                List.of(
                    new QuestionAnswer.Blank(BigDecimal.ONE, new QuestionAnswer.SingleWord("redimensiona")),
                    new QuestionAnswer.Blank(
                        BigDecimal.ONE, new QuestionAnswer.Numeric(new BigDecimal("0.75"), BigDecimal.ZERO)),
                    new QuestionAnswer.Blank(
                        BigDecimal.ONE, new QuestionAnswer.Choice(List.of("a", "b", "c", "d"), 2)))));
    assertThat(((QuestionAnswer.Cloze) answer).blanks())
        .extracting(QuestionAnswer.Blank::type)
        .containsExactly(QuestionType.SHORT_ANSWER, QuestionType.NUMERIC, QuestionType.MULTIPLE_CHOICE);
  }

  @Test
  void anEditionKeepsTheTeacherPoints() {
    var answer =
        (QuestionAnswer.Cloze)
            reader
                .readEdition(
                    cloze(CLOZE_TEXT, WORD_BLANK.replace("}", ",\"points\":2.5}") + "," + NUMERIC_BLANK),
                    new PlanSlot(QuestionType.CLOZE, Difficulty.MEDIUM),
                    source)
                .answer();

    assertThat(answer.blanks().get(0).points()).isEqualByComparingTo("2.5");
    assertThat(answer.blanks().get(1).points()).isEqualByComparingTo("1");
  }

  @Test
  void theModelDoesNotSetThePoints() {
    var answer =
        (QuestionAnswer.Cloze)
            read(
                cloze(
                    CLOZE_TEXT,
                    WORD_BLANK.replace("}", ",\"points\":0.5}") + ","
                        + NUMERIC_BLANK.replace("}", ",\"points\":\"diez\"}")),
                QuestionType.CLOZE);

    assertThat(answer.blanks())
        .extracting(QuestionAnswer.Blank::points)
        .containsExactly(BigDecimal.ONE, BigDecimal.ONE);
  }

  @Test
  void clozeNeedsBetweenTwoAndFiveBlanksAndOneMarkerPerBlank() {
    assertThat(errorsOf(cloze("Solo un hueco ___ en este texto.", WORD_BLANK), QuestionType.CLOZE))
        .containsExactly("blanks debe tener entre 2 y 5 huecos");
    assertThat(errorsOf(cloze("Un hueco ___ y nada más acá.", WORD_BLANK + "," + NUMERIC_BLANK), QuestionType.CLOZE))
        .containsExactly("text debe tener un ___ por cada hueco de blanks");
    int tooMany = ClozeAnswerReader.MAX_BLANKS + 1;
    String markers = "Texto con huecos: " + "___ ".repeat(tooMany).trim();
    assertThat(errorsOf(cloze(markers, String.join(",", Collections.nCopies(tooMany, WORD_BLANK))), QuestionType.CLOZE))
        .containsExactly("blanks debe tener entre 2 y 5 huecos");
    assertThat(errorsOf(cloze("", WORD_BLANK + "," + NUMERIC_BLANK), QuestionType.CLOZE))
        .contains("text debe tener entre 10 y 500 caracteres");
  }

  @Test
  void eachBlankFollowsTheRulesOfItsTypeAndReportsItsNumber() {
    assertThat(
            errorsOf(
                cloze(CLOZE_TEXT, WORD_BLANK + ",{\"type\":\"OPEN_ANSWER\",\"expectedAnswer\":\"x\"}"),
                QuestionType.CLOZE))
        .containsExactly("hueco 2: type debe ser MULTIPLE_CHOICE, SHORT_ANSWER o NUMERIC");
    assertThat(
            errorsOf(
                cloze(CLOZE_TEXT, "{\"type\":\"SHORT_ANSWER\",\"correctAnswer\":\"dos palabras\"}," + NUMERIC_BLANK),
                QuestionType.CLOZE))
        .containsExactly("hueco 1: correctAnswer debe ser una sola palabra");
    assertThat(
            errorsOf(
                cloze(CLOZE_TEXT, WORD_BLANK + ",{\"type\":\"MULTIPLE_CHOICE\",\"options\":[\"a\",\"b\"],"
                    + "\"correctOptionIndex\":0}"),
                QuestionType.CLOZE))
        .containsExactly("hueco 2: options debe tener exactamente 4 opciones");
    assertThat(
            errorsOf(
                cloze(CLOZE_TEXT, WORD_BLANK + ",{\"type\":\"NUMERIC\",\"expectedValue\":1,\"tolerance\":-2}"),
                QuestionType.CLOZE))
        .containsExactly("hueco 2: tolerance debe ser un número mayor o igual a 0");
    assertThat(errorsOf(cloze(CLOZE_TEXT, "{}," + NUMERIC_BLANK), QuestionType.CLOZE))
        .containsExactly("hueco 1: type debe ser MULTIPLE_CHOICE, SHORT_ANSWER o NUMERIC");
  }

  @Test
  void theTeacherPointsMustBePositiveNumbers() {
    assertThat(
            editionErrorsOf(cloze(CLOZE_TEXT, WORD_BLANK.replace("}", ",\"points\":0}") + "," + NUMERIC_BLANK)))
        .containsExactly("hueco 1: points debe ser un número mayor que 0");
    assertThat(
            editionErrorsOf(cloze(CLOZE_TEXT, WORD_BLANK + "," + NUMERIC_BLANK.replace("}", ",\"points\":null}"))))
        .containsExactly("hueco 2: points debe ser un número mayor que 0");
  }
}
