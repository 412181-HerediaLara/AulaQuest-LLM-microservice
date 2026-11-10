package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.openanswer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.application.service.openanswer.OpenAnswerCorrectionResult;
import ar.edu.utn.frc.tup.piv.llm.domain.openanswer.AiOutcome;
import ar.edu.utn.frc.tup.piv.llm.domain.openanswer.CorrectionPath;
import ar.edu.utn.frc.tup.piv.llm.domain.openanswer.CorrectionVerdict;
import ar.edu.utn.frc.tup.piv.llm.domain.openanswer.ReferenceKind;
import ar.edu.utn.frc.tup.piv.llm.domain.openanswer.ReviewReason;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import org.junit.jupiter.api.Test;

/** {@code unavailable_reason} (4.70.0) viaja solo con {@code ai_outcome: UNAVAILABLE} y motivo; sin motivo o con
 * otro {@code ai_outcome} el campo no aparece. */
class OpenAnswerCorrectionResponseUnavailableReasonTest {
  private final ObjectMapper mapper = new ObjectMapper();

  private static CorrectionVerdict verdict() {
    return new CorrectionVerdict(false, true, ReviewReason.NO_SUPPORT, null, List.of(), List.of());
  }

  private JsonNode json(AiOutcome outcome, String reason) throws Exception {
    var result = new OpenAnswerCorrectionResult(verdict(), CorrectionPath.NO_AI, ReferenceKind.NONE, false, "v1",
        outcome, null, reason);
    return mapper.readTree(mapper.writeValueAsString(OpenAnswerCorrectionResponse.from(result)));
  }

  @Test
  void unavailableWithAReasonCarriesIt() throws Exception {
    var body = json(AiOutcome.UNAVAILABLE, "KEY_NO_BALANCE");

    assertThat(body.get("ai_outcome").asText()).isEqualTo("UNAVAILABLE");
    assertThat(body.get("unavailable_reason").asText()).isEqualTo("KEY_NO_BALANCE");
  }

  @Test
  void unavailableWithoutAReasonOmitsTheField() throws Exception {
    var body = json(AiOutcome.UNAVAILABLE, null);

    assertThat(body.get("ai_outcome").asText()).isEqualTo("UNAVAILABLE");
    assertThat(body.has("unavailable_reason")).isFalse();
  }

  @Test
  void anyOtherOutcomeOmitsTheField() throws Exception {
    assertThat(json(AiOutcome.NOT_APPLIED, null).has("unavailable_reason")).isFalse();
    assertThat(json(null, null).has("unavailable_reason")).isFalse();
  }

  @Test
  void aReasonWithAnotherOutcomeIsRejected() {
    assertThatThrownBy(() -> json(AiOutcome.NOT_APPLIED, "FUNCTION_OFF")).isInstanceOf(IllegalArgumentException.class);
  }
}
