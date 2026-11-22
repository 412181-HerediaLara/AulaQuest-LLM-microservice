package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.CalibrationRunRepository;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationRunExecutionPort.TeamPrompts;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** Lo que leyeron A, B y el árbitro queda como artefacto de la corrida, contra PostgreSQL. */
class CalibrationTeamPromptsIT extends AbstractIntegrationIT {
  @Autowired
  private CalibrationRunRepository runs;

  @Test
  void eachCaseLeavesItsPromptsInOneArtifactAndTheFirstBecomesTheEffectivePrompt() throws Exception {
    UUID run = run();
    UUID first = UUID.randomUUID();
    UUID second = UUID.randomUUID();

    runs.saveTeamPrompts(run, second, new TeamPrompts("hash-2", "prompt del caso 2", "arbiter-2", "prompt del árbitro 2"), false);
    runs.saveTeamPrompts(run, first, new TeamPrompts("hash-1", "prompt del caso 1", null, null), true);

    assertThat(jdbc.queryForObject("select count(*) from llm.calibration_run_artifacts"
        + " where calibration_run_id=? and artifact_type='TEAM_PROMPTS'", Integer.class, run)).isEqualTo(1);
    String stored = jdbc.queryForObject("select content::text from llm.calibration_run_artifacts"
        + " where calibration_run_id=? and artifact_type='TEAM_PROMPTS'", String.class, run);
    JsonNode content = new ObjectMapper().readTree(stored);
    assertThat(content.path(first.toString()).path("abPrompt").asText()).isEqualTo("prompt del caso 1");
    assertThat(content.path(first.toString()).path("abPromptSha256").asText()).isEqualTo("hash-1");
    assertThat(content.path(first.toString()).has("arbiterPromptSha256")).isFalse();
    assertThat(content.path(first.toString()).has("arbiterPrompt")).isFalse();
    assertThat(content.path(second.toString()).path("arbiterPromptSha256").asText()).isEqualTo("arbiter-2");
    // El texto del árbitro queda guardado para poder revisarlo a mano, no solo su hash.
    assertThat(content.path(second.toString()).path("arbiterPrompt").asText()).isEqualTo("prompt del árbitro 2");
    assertThat(jdbc.queryForObject("select content_sha256 from llm.calibration_run_artifacts"
        + " where calibration_run_id=? and artifact_type='TEAM_PROMPTS'", String.class, run))
        .isEqualTo(sha256(jdbc.queryForObject("select content::text from llm.calibration_run_artifacts"
            + " where calibration_run_id=? and artifact_type='TEAM_PROMPTS'", String.class, run)));
    assertThat(jdbc.queryForObject("select effective_prompt from llm.calibration_runs where id=?",
        String.class, run)).isEqualTo("prompt del caso 1");
  }

  private UUID run() {
    UUID adapter = UUID.randomUUID();
    UUID deployment = UUID.randomUUID();
    jdbc.update("insert into llm.model_adapters (id,provider,created_by_user_id) values (?,?,?)",
        adapter, "team-prompts-" + adapter, TEACHER);
    jdbc.update("insert into llm.model_deployments (id,adapter_id,model_id,model_version,provider_key)"
        + " values (?,?,'team-prompts-model','v1','fake')", deployment, adapter);
    return CalibrationRunFixture.insert(jdbc, UUID.randomUUID(), "PASSED", deployment, TEACHER);
  }

  private static String sha256(String text) throws Exception {
    return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8)));
  }
}
