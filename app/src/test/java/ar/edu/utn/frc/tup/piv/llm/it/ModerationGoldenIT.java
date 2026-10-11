package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ar.edu.utn.frc.tup.piv.llm.moderation.application.ModerationGoldenService;
import ar.edu.utn.frc.tup.piv.llm.moderation.application.dto.ChangeContext;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.CorpusCase;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.CorpusDataset;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.CorpusPolicy;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.CorpusRuleViolation;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ExamResult;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.GoldenChange;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.GoldenVersion;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationSeverity;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.ModerationCorpusPort;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.ModerationGoldenPort;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** MOD-H12 (H12-T03, H12-T05, H12-T07) contra la base real: golden versionado e inmutable, alta de
 * casos con su diff y exámenes por (política, golden). Las versiones guardadas no se pueden borrar,
 * así que cada prueba mide contra la versión que encuentra y deja el golden como lo halló. */
class ModerationGoldenIT extends AbstractIntegrationIT {
  private static final String BASE = "/api/llm/admin/moderation/golden";
  private static final ChangeContext CHANGE = new ChangeContext("prueba del IT", TEACHER);

  @Autowired private ModerationGoldenService service;
  @Autowired private ModerationGoldenPort goldenPort;
  @Autowired private ModerationCorpusPort corpus;

  /** Deja el golden como lo halló: borra los casos que agregó la prueba (el resto de los IT del
   * corpus espera los 100 sembrados) y toma una foto nueva para que la última versión coincida con
   * los casos vigentes. */
  @AfterEach
  void restoreTheSeededGolden() {
    jdbc.update(
        "delete from llm.moderation_corpus_cases where dataset = 'GOLDEN'"
            + " and case_ref ~ '^g-[0-9]{3,}$' and case_ref > 'g-100'");
    service.deriveVersion(currentPolicy(), CHANGE);
  }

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

  private ResultActions addCase(Map<String, Object> body) throws Exception {
    return mvc.perform(admin(post(BASE + "/cases")).content(json.writeValueAsString(body)));
  }

  private static Map<String, Object> newCase(String text, String category, String severity) {
    return Map.of(
        "candidate", text,
        "category", category,
        "expected_severity", severity,
        "expected_block", !"LOW".equals(severity),
        "reason", "caso de prueba del IT");
  }

  private int latestVersion() {
    return goldenPort.latest().orElseThrow().version();
  }

  private CorpusPolicy currentPolicy() {
    return CorpusPolicy.derive(corpus.all(CorpusDataset.CALIBRATION));
  }

  @Test
  void theSeedLeavesVersionOneWithTheHundredSeededCases() {
    GoldenVersion first = goldenPort.versions().get(goldenPort.versions().size() - 1);

    assertThat(first.version()).isEqualTo(1);
    assertThat(first.parentVersion()).isNull();
    assertThat(first.actor()).isNull();
    assertThat(first.caseCount()).isEqualTo(100);
    assertThat(goldenPort.cases(1)).hasSize(100).allMatch(c -> c.dataset() == CorpusDataset.GOLDEN);
    assertThat(service.seedIfEmpty()).as("seeding twice is a no-op").isFalse();
  }

  @Test
  void addingACaseCreatesANewVersionWithItsDiffAndLeavesTheOldOneUntouched() throws Exception {
    int before = latestVersion();
    List<CorpusCase> oldPhoto = goldenPort.cases(before);

    JsonNode written =
        body(
            addCase(newCase("texto nuevo del examen para el IT del golden " + UUID.randomUUID(),
                    "scunthorpe", "LOW"))
                .andExpect(status().isCreated()));

    assertThat(written.path("golden_version").asInt()).isEqualTo(before + 1);
    assertThat(written.path("case").path("dataset").asText()).isEqualTo("GOLDEN");
    assertThat(goldenPort.cases(before)).isEqualTo(oldPhoto);
    assertThat(goldenPort.cases(before + 1)).hasSize(oldPhoto.size() + 1);
    GoldenVersion created = goldenPort.latest().orElseThrow();
    assertThat(created.parentVersion()).isEqualTo(before);
    assertThat(created.actor()).isEqualTo(TEACHER);
    assertThat(created.diff()).anySatisfy(c -> {
      assertThat(c.kind()).isEqualTo(GoldenChange.Kind.ADDED);
      assertThat(c.caseRef()).isEqualTo(written.path("case").path("case_ref").asText());
    });
  }

  @Test
  void theVersionsEndpointListsTheDiffWithoutMessageText() throws Exception {
    String text = "mensaje que no debe aparecer en el diff " + UUID.randomUUID();
    addCase(newCase(text, "scunthorpe", "LOW")).andExpect(status().isCreated());

    String listing =
        mvc.perform(admin(get(BASE + "/versions")))
            .andExpect(status().isOk())
            .andReturn()
            .getResponse()
            .getContentAsString();
    JsonNode items = json.readTree(listing).path("items");

    assertThat(items.get(0).path("version").asInt()).isEqualTo(latestVersion());
    assertThat(items.get(0).path("parent_version").asInt()).isEqualTo(latestVersion() - 1);
    assertThat(items.get(0).path("changes").findValuesAsText("kind")).contains("ADDED");
    assertThat(items.get(0).path("changes").findValuesAsText("to")).contains("LOW");
    assertThat(items.get(items.size() - 1).path("version").asInt()).isEqualTo(1);
    assertThat(listing).doesNotContain(text);
  }

  @Test
  void aMessageAlreadyInTheCalibrationSetIsRejectedAndNothingIsSaved() throws Exception {
    String practice =
        jdbc.queryForObject(
            "select candidate from llm.moderation_corpus_cases where dataset = 'CALIBRATION'"
                + " and category = 'scunthorpe' limit 1",
            String.class);
    int before = latestVersion();

    addCase(newCase(practice, "scunthorpe", "LOW")).andExpect(status().isUnprocessableEntity());

    assertThat(latestVersion()).isEqualTo(before);
  }

  @Test
  void aCaseWithABrokenRuleOrNoReasonIsRejected() throws Exception {
    addCase(newCase("texto con categoria inexistente 1", "nope", "LOW"))
        .andExpect(status().isUnprocessableEntity());
    addCase(newCase("insulto marcado con la severidad que no es 2", "insult", "HIGH"))
        .andExpect(status().isUnprocessableEntity());
    addCase(Map.of("candidate", "sin motivo del IT", "category", "scunthorpe",
            "expected_severity", "LOW", "expected_block", false))
        .andExpect(status().isBadRequest());
  }

  @Test
  void onlyAnAdminWithTheCorpusScopeGetsIn() throws Exception {
    mvc.perform(get(BASE + "/versions").header("X-Principal-Type", "service")
            .header("X-Service-Id", "backoffice-service")
            .header("X-Service-Scopes", "llm.moderation-corpus.manage")
            .header("X-Delegated-User", TEACHER.toString())
            .header("X-Actor-Id", TEACHER.toString())
            .header("X-User-Roles", "TEACHER"))
        .andExpect(status().isForbidden());
    mvc.perform(get(BASE + "/versions")).andExpect(status().is4xxClientError());
    mvc.perform(post(BASE + "/cases").contentType(MediaType.APPLICATION_JSON).content("{}"))
        .andExpect(status().is4xxClientError());
  }

  @Test
  void aSavedVersionCannotBeChangedOrDeleted() {
    service.saveExam(exam("b".repeat(64), 1, "omni", List.of()));
    assertThatThrownBy(() -> jdbc.update("update llm.moderation_golden_versions set reason = 'x'"))
        .isInstanceOf(Exception.class);
    assertThatThrownBy(() -> jdbc.update("delete from llm.moderation_golden_version_cases"))
        .isInstanceOf(Exception.class);
    assertThatThrownBy(() -> jdbc.update("delete from llm.moderation_exam_results"))
        .isInstanceOf(Exception.class);
  }

  @Test
  void aChangeOfTheMapRelabelsTheGoldenInANewVersionAndTheSameMapDoesNothing() {
    CorpusPolicy original = currentPolicy();
    Map<String, ModerationSeverity> changed = new java.util.HashMap<>(original.severityByCategory());
    changed.put("insult", ModerationSeverity.ALTA);
    CorpusPolicy stricter = new CorpusPolicy(changed, List.of(), List.of());
    int before = latestVersion();
    List<String> insultRefs =
        corpus.all(CorpusDataset.GOLDEN).stream()
            .filter(c -> c.label().category().equals("insult"))
            .map(CorpusCase::caseRef)
            .toList();

    GoldenVersion v2 = service.deriveVersion(stricter, CHANGE).orElseThrow();

    assertThat(v2.version()).isEqualTo(before + 1);
    List<GoldenChange> relabeled =
        v2.diff().stream().filter(c -> c.kind() == GoldenChange.Kind.RELABELED).toList();
    assertThat(relabeled).extracting(GoldenChange::caseRef).containsExactlyInAnyOrderElementsOf(insultRefs);
    assertThat(relabeled).allMatch(c -> c.from() == ModerationSeverity.MEDIA && c.to() == ModerationSeverity.ALTA);
    assertThat(corpus.golden().stream().filter(c -> c.label().category().equals("insult")))
        .allMatch(c -> c.label().severity() == ModerationSeverity.ALTA && c.label().block());
    assertThat(goldenPort.cases(before).stream().filter(c -> c.label().category().equals("insult")))
        .allMatch(c -> c.label().severity() == ModerationSeverity.MEDIA);
    assertThat(service.deriveVersion(stricter, CHANGE)).as("same map, no new version").isEmpty();

    GoldenVersion back = service.deriveVersion(original, CHANGE).orElseThrow();
    assertThat(back.version()).isEqualTo(before + 2);
    assertThat(corpus.golden().stream().filter(c -> c.label().category().equals("insult")))
        .allMatch(c -> c.label().severity() == ModerationSeverity.MEDIA);
  }

  @Test
  void aPolicyWithConflictsCannotDeriveTheGolden() {
    CorpusPolicy conflicting =
        new CorpusPolicy(Map.of(), List.of(new CorpusPolicy.Conflict("insult", Map.of())), List.of());
    int before = latestVersion();

    assertThatThrownBy(() -> service.deriveVersion(conflicting, CHANGE))
        .isInstanceOfSatisfying(
            CorpusRuleViolation.class, e -> assertThat(e.code()).isEqualTo("policy_not_unanimous"));
    assertThat(latestVersion()).isEqualTo(before);
  }

  @Test
  void anExamIsStoredPerPolicyAndGoldenAndOlderOnesStayReadable() {
    String policy = currentPolicy().hash();
    int golden = latestVersion();
    ExamResult first = exam(policy, golden, "omni", List.of("g-001"));
    ExamResult second = exam(policy, golden, "safeguard", List.of());

    service.saveExam(first);
    service.saveExam(second);

    assertThat(service.exams(policy, golden))
        .extracting(ExamResult::provider, ExamResult::falsePositives)
        .containsExactly(
            org.assertj.core.groups.Tuple.tuple("omni", List.of("g-001")),
            org.assertj.core.groups.Tuple.tuple("safeguard", List.of()));
    assertThat(service.exams(policy, 1)).isEmpty();
    assertThat(service.exams("0".repeat(64), golden)).isEmpty();
  }

  @Test
  void anExamForAGoldenVersionThatDoesNotExistIsRejected() {
    assertThatThrownBy(() -> service.saveExam(exam("a".repeat(64), 9999, "omni", List.of())))
        .isInstanceOf(IllegalArgumentException.class);
  }

  private static ExamResult exam(String policyHash, int golden, String provider, List<String> fps) {
    return new ExamResult(new ExamResult.Pairing(policyHash, golden), provider,
        new ExamResult.Tally(100, 40, 38, 36), new ExamResult.Failures(fps, List.of("g-002")), null);
  }
}
