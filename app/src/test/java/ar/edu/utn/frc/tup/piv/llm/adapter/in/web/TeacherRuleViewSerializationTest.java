package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** El aviso de una regla que no cambió las notas en casos nuevos solo aparece cuando es verdadero. */
class TeacherRuleViewSerializationTest {
  private final ObjectMapper mapper = new ObjectMapper();

  private JsonNode json(boolean withoutEffect) {
    return mapper.valueToTree(new TeacherRuleController.RuleView(UUID.randomUUID(), UUID.randomUUID(), "criterio",
        "clarity", "APPROVED", "SYSTEM", UUID.randomUUID(), 3L, List.of(), withoutEffect));
  }

  @Test
  void theWarningIsOmittedWhenFalseAndNamedInSnakeCaseWhenTrue() {
    assertThat(json(false).has("without_effect_on_new_cases")).isFalse();
    assertThat(json(true).get("without_effect_on_new_cases").asBoolean()).isTrue();
  }
}
