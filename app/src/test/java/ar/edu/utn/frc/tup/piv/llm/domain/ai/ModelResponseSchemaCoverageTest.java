package ar.edu.utn.frc.tup.piv.llm.domain.ai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

class ModelResponseSchemaCoverageTest {
  private final ModelResponseSchema schema = new ModelResponseSchema();

  @Test
  void acceptsAShortSocraticTutorAnswer() {
    assertThatCode(() -> schema.validate(ModelFunction.TUTOR, "pensá en el caso de la lista vacía"))
        .doesNotThrowAnyException();
  }

  @Test
  void authoringOnlyRejectsAnEmptyResponseBeforeTheStrictReader() {
    assertThatCode(() -> schema.validate(ModelFunction.AUTHORING, "{}"))
        .doesNotThrowAnyException();
    assertThatThrownBy(() -> schema.validate(ModelFunction.AUTHORING, "   "))
        .isInstanceOf(InvalidModelResponseException.class);
  }

  @Test
  void rejectsFunctionsWithoutASchemaYet() {
    assertThatThrownBy(() -> schema.validate(ModelFunction.GENERATOR, "ok"))
        .isInstanceOf(UnsupportedOperationException.class)
        .hasMessageContaining("GENERATOR");
  }

  @Test
  void acceptsTheShortTextOfTheIntentClassifierAndRejectsAnEmptyOne() {
    assertThatCode(() -> schema.validate(ModelFunction.MODERATOR, "{\"intent\":\"legitimate\"}"))
        .doesNotThrowAnyException();
    assertThat(schema.normalize(ModelFunction.MODERATOR, " {\"intent\":\"off_topic\"} "))
        .isEqualTo(" {\"intent\":\"off_topic\"} ");
    assertThatThrownBy(() -> schema.validate(ModelFunction.MODERATOR, " "))
        .isInstanceOf(InvalidModelResponseException.class);
  }

  @Test
  void rejectsBlankOrNullText() {
    assertThatThrownBy(() -> schema.validate(ModelFunction.TUTOR, " "))
        .isInstanceOf(InvalidModelResponseException.class)
        .hasMessageContaining("vacía");
    assertThatThrownBy(() -> schema.validate(ModelFunction.TUTOR, null))
        .isInstanceOf(InvalidModelResponseException.class);
  }

  @Test
  void rejectsAnOversizedAnswer() {
    assertThatThrownBy(() -> schema.validate(ModelFunction.TUTOR, "x".repeat(4001)))
        .isInstanceOf(InvalidModelResponseException.class)
        .hasMessageContaining("límite");
  }

  @Test
  void keepsOnlyTheJsonObjectOfAnEvaluatorAnswer() {
    String scores =
        "{\"autonomy\":70,\"clarity\":65,\"progression\":80,\"compliance\":90,\"efficiency\":60}";

    String fenced = schema.normalize(ModelFunction.EVALUATOR, "```json\n" + scores + "\n```");

    assertThat(fenced).isEqualTo(scores);
    assertThatCode(() -> schema.validate(ModelFunction.EVALUATOR, fenced))
        .doesNotThrowAnyException();
  }

  @Test
  void leavesTutorAnswersAndTextWithoutAnObjectUntouched() {
    assertThat(schema.normalize(ModelFunction.TUTOR, "usá {llaves} con cuidado"))
        .isEqualTo("usá {llaves} con cuidado");
    assertThat(schema.normalize(ModelFunction.EVALUATOR, "no soy json")).isEqualTo("no soy json");
    assertThat(schema.normalize(ModelFunction.EVALUATOR, "} al revés {"))
        .isEqualTo("} al revés {");
    assertThat(schema.normalize(ModelFunction.EVALUATOR, null)).isNull();
  }
}
