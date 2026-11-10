package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

/** The evaluator sees how the assistant was used, and tutor-only prompts do not change. */
class EvaluatorAssistedUsageTest {
  private static final ObjectMapper JSON = new ObjectMapper();
  // The shape Tema 05 sends on ATTEMPT_CLOSED (TutorEvaluationSnapshot.Turn).
  private static final String ASSISTED = "[{\"profile\":\"ask\",\"returned_blocks\":[{},{}],"
      + "\"at\":\"2026-11-09T10:00:00Z\"},{\"profile\":\"agent\",\"actions\":[{\"tool_name\":\"apply_patch\","
      + "\"classification\":\"AGENT_APPLIED\"}],\"at\":\"2026-11-09T10:05:00Z\"}]";

  @Test
  void anAssistedTranscriptAddsTheUsageAndTheNoticeToTheUserPrompt() throws Exception {
    var admission = new AttemptEvidenceGate.Admission(JSON.readTree(ASSISTED), null);

    String prompt = EvaluatorPrompt.userPrompt(AssistedTranscriptProfile.of(admission.usable()).asContext(),
        JSON.readTree("[]"));

    assertThat(prompt).contains("\"assisted_usage\"").contains("\"highest_level\":\"AGENT\"")
        .contains("\"code_blocks_returned\":2").contains("\"tool_calls\":1").contains("\"kept_edits\":1")
        .contains("\"span_seconds\":300").contains("apply_patch").contains(EvaluatorPrompt.ASSISTED_NOTICE);
  }

  @Test
  void aTutorOnlyTranscriptKeepsTheUserPromptExactlyAsBefore() throws Exception {
    var tutorOnly = JSON.readTree("[{\"question\":\"hola\",\"answer\":\"pensá\"}]");
    var admission = new AttemptEvidenceGate.Admission(tutorOnly, null);

    String prompt = EvaluatorPrompt.userPrompt(AssistedTranscriptProfile.of(admission.usable()).asContext(),
        tutorOnly);

    assertThat(prompt).isEqualTo(EvaluatorPrompt.userPrompt(JSON.createObjectNode(), tutorOnly));
    assertThat(prompt).doesNotContain("assisted_usage").doesNotContain("USO DEL ASISTENTE");
  }
}
