package ar.edu.utn.frc.tup.piv.llm.moderation.api.mapper;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.moderation.api.dto.ModerationPolicyCalibrationResponse;
import ar.edu.utn.frc.tup.piv.llm.moderation.api.dto.ModerationPolicyPreviewResponse;
import ar.edu.utn.frc.tup.piv.llm.moderation.api.dto.ModerationPolicyResponsesResponse;
import ar.edu.utn.frc.tup.piv.llm.moderation.application.dto.PolicyCalibration;
import ar.edu.utn.frc.tup.piv.llm.moderation.application.dto.PolicyPreview;
import ar.edu.utn.frc.tup.piv.llm.moderation.application.dto.ResponsesStatus;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ExamResult;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationSeverity;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.PolicyDiff;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.SeverityThresholds;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** MOD-H10b: lo que viaja en el cable (nombres en snake_case, severidad LOW/MEDIUM/HIGH, sin textos). */
class ModerationPolicyCalibrationApiMapperTest {

  /** Como el de la aplicación: fechas en ISO-8601 y no como números. */
  private static final ObjectMapper JSON = new ObjectMapper().registerModule(new JavaTimeModule())
      .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);

  private static JsonNode wire(Object response) {
    return JSON.valueToTree(response);
  }

  @Test
  void theStatusFlattensEachProviderAndOmitsWhatIsNotKnown() {
    var running = new ResponsesStatus.ProviderStatus("llama-guard", "gpt-oss-safeguard", 40,
        new ResponsesStatus.Missing(120, 20, 100, Instant.parse("2026-10-11T12:00:00Z")),
        new ResponsesStatus.Pace(2.0, 60.0), new ResponsesStatus.Run(true, "RATE_LIMITED"));
    var bare = new ResponsesStatus.ProviderStatus("omni-moderation", "omni-latest", 0,
        new ResponsesStatus.Missing(0, 0, 0, null), new ResponsesStatus.Pace(null, null),
        new ResponsesStatus.Run(false, null));

    JsonNode json = wire(ModerationPolicyCalibrationApiMapper.toResponses(
        new ResponsesStatus(List.of(running, bare))));

    JsonNode first = json.path("providers").get(0);
    assertThat(first.path("provider").asText()).isEqualTo("llama-guard");
    assertThat(first.path("missing_calls").asInt()).isEqualTo(120);
    assertThat(first.path("missing_by_dataset").path("GOLDEN").asInt()).isEqualTo(100);
    assertThat(first.path("oldest_response_at").asText()).startsWith("2026-10-11");
    assertThat(first.path("calls_per_minute").asDouble()).isEqualTo(2.0);
    assertThat(first.path("estimated_minutes").asDouble()).isEqualTo(60.0);
    assertThat(first.path("running").asBoolean()).isTrue();
    assertThat(first.path("stopped_reason").asText()).isEqualTo("RATE_LIMITED");
    JsonNode second = json.path("providers").get(1);
    assertThat(second.has("calls_per_minute")).isFalse();
    assertThat(second.has("oldest_response_at")).isFalse();
    assertThat(second.has("stopped_reason")).isFalse();
  }

  @Test
  void theCalibrationSaysHowEachProviderDecidesAndShowsTheCategoryMapOnlyWhenItDecidesByCategory() {
    var byScore = new PolicyCalibration.Provider("omni-moderation",
        new PolicyCalibration.Recommended(false, new SeverityThresholds(0.8, 0.9), Map.of()),
        new PolicyCalibration.Tally(9, 10, 0), false);
    var byCategory = new PolicyCalibration.Provider("llama-guard",
        new PolicyCalibration.Recommended(true, new SeverityThresholds(0.5, 0.85),
            Map.of("THREAT", ModerationSeverity.ALTA, "INSULT", ModerationSeverity.MEDIA)),
        new PolicyCalibration.Tally(10, 10, 1), true);

    JsonNode json = wire(ModerationPolicyCalibrationApiMapper.toCalibration(
        new PolicyCalibration(List.of(byScore, byCategory))));

    JsonNode score = json.path("providers").get(0);
    assertThat(score.path("decides_by").asText()).isEqualTo("SCORE");
    assertThat(score.path("thresholds").path("media").asDouble()).isEqualTo(0.8);
    assertThat(score.has("provider_categories")).isFalse();
    assertThat(score.path("tally").path("blocked").asInt()).isEqualTo(9);
    assertThat(score.path("matches_active").asBoolean()).isFalse();
    JsonNode category = json.path("providers").get(1);
    assertThat(category.path("decides_by").asText()).isEqualTo("CATEGORY");
    assertThat(category.path("provider_categories").path("THREAT").asText()).isEqualTo("HIGH");
    assertThat(category.path("provider_categories").path("INSULT").asText()).isEqualTo("MEDIUM");
    assertThat(category.path("tally").path("false_positives").asInt()).isEqualTo(1);
    assertThat(category.path("matches_active").asBoolean()).isTrue();
  }

  @Test
  void thePreviewNamesCasesByReferenceAndMarksWhichProvidersDecide() {
    var exam = new ExamResult(new ExamResult.Pairing("a".repeat(64), 3), "llama-guard",
        new ExamResult.Tally(100, 40, 38, 30),
        new ExamResult.Failures(List.of("g-007"), List.of("g-012", "g-031")), null);
    var informative = new ExamResult(new ExamResult.Pairing("a".repeat(64), 3), "omni-moderation",
        new ExamResult.Tally(100, 40, 20, 10), new ExamResult.Failures(List.of(), List.of()), null);
    var preview = new PolicyPreview(5, 3, 4,
        List.of(new PolicyDiff.Change(PolicyDiff.Kind.THRESHOLD, "omni-moderation.media", "0.86", "0.8"),
            new PolicyDiff.Change(PolicyDiff.Kind.PROVIDER_CATEGORY, "llama-guard.THREAT", null, "HIGH")),
        List.of(new PolicyPreview.ProviderExam(true, exam), new PolicyPreview.ProviderExam(false, informative)),
        false);

    JsonNode json = wire(ModerationPolicyCalibrationApiMapper.toPreview(preview));

    assertThat(json.path("version").asInt()).isEqualTo(5);
    assertThat(json.path("golden_version").asInt()).isEqualTo(3);
    assertThat(json.path("active_version").asInt()).isEqualTo(4);
    assertThat(json.path("meets_target").asBoolean()).isFalse();
    assertThat(json.path("diff").get(0).path("from").asText()).isEqualTo("0.86");
    assertThat(json.path("diff").get(1).has("from")).isFalse();
    JsonNode decides = json.path("exams").get(0);
    assertThat(decides.path("decides").asBoolean()).isTrue();
    assertThat(decides.path("severity_hits").asInt()).isEqualTo(30);
    assertThat(decides.path("false_positives").get(0).asText()).isEqualTo("g-007");
    assertThat(decides.path("missed_blocks")).hasSize(2);
    assertThat(json.path("exams").get(1).path("decides").asBoolean()).isFalse();
  }

  @Test
  void thePreviewOmitsTheActiveVersionWhenTheYmlRules() {
    var preview = new PolicyPreview(1, 1, null, List.of(), List.of(), true);

    assertThat(wire(ModerationPolicyCalibrationApiMapper.toPreview(preview)).has("active_version"))
        .isFalse();
  }
}
