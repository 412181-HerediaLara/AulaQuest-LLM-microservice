package ar.edu.utn.frc.tup.piv.llm.domain.ai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Verifica el contrato del record DecisionQuestion. */
class DecisionQuestionTest {

  private static Map<String, String> validCriteria() {
    LinkedHashMap<String, String> map = new LinkedHashMap<>();
    map.put("yes", "Si corresponde");
    map.put("no", "No corresponde");
    return map;
  }

  @Test
  void validQuestionIsBuilt() {
    var question = new DecisionQuestion("intent", "Clasifica la intencion", validCriteria(), "mensaje del alumno");

    assertThat(question.key()).isEqualTo("intent");
    assertThat(question.instructions()).isEqualTo("Clasifica la intencion");
    assertThat(question.criteria()).containsKey("yes").containsKey("no");
    assertThat(question.state()).isEqualTo("mensaje del alumno");
  }

  @Test
  void criteriaIsImmutable() {
    var criteria = new HashMap<>(validCriteria());
    var question = new DecisionQuestion("intent", "instruccion", criteria, "estado");

    assertThatThrownBy(() -> question.criteria().put("extra", "valor"))
        .isInstanceOf(UnsupportedOperationException.class);
  }

  @Test
  void criteriaPreservesInsertionOrder() {
    var criteria = new LinkedHashMap<String, String>();
    criteria.put("a", "primero");
    criteria.put("b", "segundo");
    criteria.put("c", "tercero");

    var question = new DecisionQuestion("intent", "instruccion", criteria, "estado");

    assertThat(question.criteria().keySet()).containsExactly("a", "b", "c");
  }

  @Test
  void rejectsNullKey() {
    assertThatThrownBy(() -> new DecisionQuestion(null, "instruccion", validCriteria(), "estado"))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("key");
  }

  @Test
  void rejectsInvalidKeyPattern() {
    assertThatThrownBy(() -> new DecisionQuestion("INVALID_KEY", "instruccion", validCriteria(), "estado"))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("key");
    assertThatThrownBy(() -> new DecisionQuestion("key with space", "instruccion", validCriteria(), "estado"))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new DecisionQuestion("123key", "instruccion", validCriteria(), "estado"))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void acceptsKeyWithUnderscores() {
    var question = new DecisionQuestion("my_key", "instruccion", validCriteria(), "estado");
    assertThat(question.key()).isEqualTo("my_key");
  }

  @Test
  void rejectsBlankInstructions() {
    assertThatThrownBy(() -> new DecisionQuestion("intent", "  ", validCriteria(), "estado"))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("instructions");
    assertThatThrownBy(() -> new DecisionQuestion("intent", null, validCriteria(), "estado"))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("instructions");
  }

  @Test
  void rejectsNullCriteria() {
    assertThatThrownBy(() -> new DecisionQuestion("intent", "instruccion", null, "estado"))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("criteria");
  }

  @Test
  void rejectsFewerThanTwoCriteria() {
    assertThatThrownBy(
        () -> new DecisionQuestion("intent", "instruccion", Map.of("solo", "uno"), "estado"))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("criteria");
  }

  @Test
  void rejectsBlankCriteriaKey() {
    var criteria = new HashMap<String, String>();
    criteria.put("", "valor");
    criteria.put("ok", "otro valor");

    assertThatThrownBy(() -> new DecisionQuestion("intent", "instruccion", criteria, "estado"))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("criteria");
  }

  @Test
  void rejectsBlankState() {
    assertThatThrownBy(() -> new DecisionQuestion("intent", "instruccion", validCriteria(), "  "))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("state");
    assertThatThrownBy(() -> new DecisionQuestion("intent", "instruccion", validCriteria(), null))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("state");
  }

  @Test
  void recordSemanticsWork() {
    var a = new DecisionQuestion("intent", "instruccion", validCriteria(), "estado");
    var b = new DecisionQuestion("intent", "instruccion", validCriteria(), "estado");

    assertThat(a).isEqualTo(b).hasSameHashCodeAs(b);
  }
}
