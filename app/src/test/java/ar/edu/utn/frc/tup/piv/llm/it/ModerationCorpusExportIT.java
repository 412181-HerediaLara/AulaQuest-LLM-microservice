package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** MOD-H09 (H09-T08) contra la base real: exportar el corpus a {@code .jsonl} reproduce los
 * archivos que usa el CI, y cada cambio deja en la auditoría quién, cuándo, por qué, antes y
 * después. */
class ModerationCorpusExportIT extends AbstractIntegrationIT {
  private static final String BASE = "/api/llm/admin/moderation/corpus";

  private static MockHttpServletRequestBuilder admin(MockHttpServletRequestBuilder request) {
    return request
        .header("X-Principal-Type", "service")
        .header("X-Service-Id", "backoffice-service")
        .header("X-Service-Scopes", "llm.moderation-corpus.manage")
        .header("X-Delegated-User", TEACHER.toString())
        .header("X-Actor-Id", TEACHER.toString())
        .header("X-User-Roles", "ADMIN")
        .contentType(MediaType.APPLICATION_JSON);
  }

  private List<JsonNode> export(String dataset) throws Exception {
    String text =
        mvc.perform(admin(get(BASE + "/export")).param("dataset", dataset))
            .andExpect(status().isOk())
            .andExpect(header().string("Content-Type", "application/x-ndjson"))
            .andExpect(header().string("Content-Disposition", "attachment; filename=\""
                + dataset.toLowerCase() + ".jsonl\""))
            .andReturn()
            .getResponse()
            .getContentAsString(StandardCharsets.UTF_8);
    return Arrays.stream(text.split("\n")).filter(l -> !l.isBlank()).map(this::parse).toList();
  }

  private JsonNode parse(String line) {
    try {
      return json.readTree(line);
    } catch (IOException e) {
      throw new java.io.UncheckedIOException(e);
    }
  }

  private List<JsonNode> fileLines(String file) throws IOException {
    try (InputStream in = new ClassPathResource("moderation/" + file).getInputStream()) {
      return Arrays.stream(new String(in.readAllBytes(), StandardCharsets.UTF_8).split("\\R"))
          .filter(l -> !l.isBlank())
          .map(this::parse)
          .toList();
    }
  }

  private static boolean seeded(JsonNode line) {
    return line.path("id").asText().matches("[cg]-\\d{3}") && !line.path("id").asText().startsWith("c-9");
  }

  @Test
  void exportingTheGoldenSetReproducesTheCiFileCaseByCase() throws Exception {
    assertThat(export("GOLDEN")).containsExactlyElementsOf(fileLines("golden-set.jsonl"));
  }

  @Test
  void exportingTheCalibrationSetReproducesTheSeededCasesOfTheCiFile() throws Exception {
    List<JsonNode> original = fileLines("calibration-set.jsonl");

    List<JsonNode> exported =
        export("CALIBRATION").stream()
            .filter(l -> original.stream().anyMatch(o -> o.path("id").equals(l.path("id"))))
            .toList();

    assertThat(exported).containsExactlyElementsOf(original);
    assertThat(original.get(0).fieldNames().next()).isEqualTo("id");
  }

  @Test
  void anExportedCaseKeepsTheOriginalSeverityNamesAndIsGoneOnceDeleted() throws Exception {
    String text = "mensaje exportable " + UUID.randomUUID();
    JsonNode created =
        body(
            mvc.perform(
                    admin(post(BASE + "/cases"))
                        .content(
                            json.writeValueAsString(
                                Map.of(
                                    "candidate", text,
                                    "category", "insult",
                                    "expected_severity", "MEDIUM",
                                    "expected_block", true,
                                    "reason", "para exportar"))))
                .andExpect(status().isCreated()));
    UUID id = UUID.fromString(created.path("case").path("id").asText());

    JsonNode line =
        export("CALIBRATION").stream()
            .filter(l -> text.equals(l.path("candidate").asText()))
            .findFirst()
            .orElseThrow();
    assertThat(line.path("expected_severity").asText()).isEqualTo("MEDIA");
    assertThat(line.path("id").asText()).isEqualTo(created.path("case").path("case_ref").asText());
    assertThat(line.has("notes")).isFalse();

    mvc.perform(admin(delete(BASE + "/cases/" + id)).content("{\"reason\":\"limpieza\"}"))
        .andExpect(status().isOk());
    assertThat(export("CALIBRATION")).noneMatch(l -> text.equals(l.path("candidate").asText()));
  }

  @Test
  void needsADatasetAndTheAdminRole() throws Exception {
    mvc.perform(admin(get(BASE + "/export"))).andExpect(status().isBadRequest());
    mvc.perform(admin(get(BASE + "/export")).param("dataset", "OTHER"))
        .andExpect(status().isBadRequest());
    mvc.perform(
            get(BASE + "/export")
                .param("dataset", "GOLDEN")
                .header("X-Principal-Type", "service")
                .header("X-Service-Id", "backoffice-service")
                .header("X-Service-Scopes", "llm.moderation-corpus.manage")
                .header("X-Delegated-User", TEACHER.toString())
                .header("X-User-Roles", "TEACHER"))
        .andExpect(status().isForbidden());
  }

  @Test
  void theAuditKeepsTheCaseBeforeAndAfterEachChangeWithoutLoggingItsText() throws Exception {
    Map<String, Object> body = new HashMap<>();
    body.put("candidate", "mensaje auditado " + UUID.randomUUID());
    body.put("category", "self_directed");
    body.put("expected_severity", "LOW");
    body.put("expected_block", false);
    body.put("notes", "nota original");
    body.put("reason", "alta auditada");
    UUID id =
        UUID.fromString(
            body(
                    mvc.perform(admin(post(BASE + "/cases")).content(json.writeValueAsString(body)))
                        .andExpect(status().isCreated()))
                .path("case")
                .path("id")
                .asText());
    mvc.perform(
            admin(patch(BASE + "/cases/" + id))
                .content("{\"notes\":\"nota nueva\",\"reason\":\"edicion auditada\"}"))
        .andExpect(status().isOk());

    List<Map<String, Object>> rows =
        jdbc.queryForList(
            "select action, reason, before_data::text as before_data, after_data::text as after_data"
                + " from llm.moderation_corpus_audit where case_id = ? order by corpus_version",
            id);

    assertThat(rows).hasSize(2);
    assertThat(rows.get(0).get("before_data")).isNull();
    JsonNode created = json.readTree((String) rows.get(0).get("after_data"));
    assertThat(created.path("notes").asText()).isEqualTo("nota original");
    assertThat(created.path("expected_severity").asText()).isEqualTo("BAJA");
    JsonNode before = json.readTree((String) rows.get(1).get("before_data"));
    JsonNode after = json.readTree((String) rows.get(1).get("after_data"));
    assertThat(before.path("notes").asText()).isEqualTo("nota original");
    assertThat(after.path("notes").asText()).isEqualTo("nota nueva");
    assertThat(after.path("candidate")).isEqualTo(before.path("candidate"));
    assertThat(rows.get(1).get("reason")).isEqualTo("edicion auditada");

    mvc.perform(admin(delete(BASE + "/cases/" + id)).content("{\"reason\":\"limpieza\"}"))
        .andExpect(status().isOk());
  }
}
