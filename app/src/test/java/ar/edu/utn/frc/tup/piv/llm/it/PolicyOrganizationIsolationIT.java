package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.DeferredEvaluationRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.JdbcAgentChat;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AgentChatPort;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** Las políticas son de cada organización: ninguna lee ni cambia las de la otra, y la que no
 * guardó las suyas usa el valor por defecto del código (M5). */
class PolicyOrganizationIsolationIT extends AbstractIntegrationIT {
  private static final String SUPPORT_POLICY = "/api/llm/admin/rag/support-policy";
  private static final String CORPUS = "/api/llm/admin/moderation/corpus";

  @Autowired OrganizationScopeContext organizations;
  @Autowired DeferredEvaluationRepository deferred;
  @Autowired JdbcAgentChat agentChat;

  private final UUID orgA = UUID.randomUUID();
  private final UUID orgB = UUID.randomUUID();

  @org.junit.jupiter.api.AfterEach
  void cleanUp() {
    jdbc.update("delete from llm.moderation_corpus_cases where organization_id in (?, ?)", orgA, orgB);
    jdbc.update("delete from llm.deferred_evaluation_policies where organization_id in (?, ?)", orgA, orgB);
  }

  private UUID corpusCaseOf(UUID org) {
    UUID id = UUID.randomUUID();
    jdbc.update("insert into llm.moderation_corpus_cases (id, organization_id, case_ref, dataset, candidate,"
        + " candidate_normalized, category, expected_severity, expected_block)"
        + " values (?, ?, 'c-900', 'CALIBRATION', 'texto', 'texto', 'insult', 'BAJA', false)", id, org);
    return id;
  }

  @Test
  void eachOrganizationHasItsOwnRagSupportPolicy() throws Exception {
    mvc.perform(asHumanAdminOf(orgA, put(SUPPORT_POLICY))
            .content("{\"min_score\":0.4,\"top_k\":6,\"min_chunks\":3}"))
        .andExpect(status().isOk());

    mvc.perform(asHumanAdminOf(orgA, get(SUPPORT_POLICY)))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.min_chunks").value(3));
    mvc.perform(asHumanAdminOf(orgB, get(SUPPORT_POLICY)))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.min_chunks").value(2));

    mvc.perform(asHumanAdminOf(orgB, put(SUPPORT_POLICY))
            .content("{\"min_score\":0.9,\"top_k\":8,\"min_chunks\":1}"))
        .andExpect(status().isOk());
    mvc.perform(asHumanAdminOf(orgA, get(SUPPORT_POLICY)))
        .andExpect(jsonPath("$.min_chunks").value(3));
  }

  @Test
  void anotherOrganizationsCorpusIsInvisibleAndImmutable() throws Exception {
    UUID foreign = corpusCaseOf(orgA);

    mvc.perform(asHumanAdminOf(orgA, get(CORPUS + "/cases")))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.total").value(1));
    mvc.perform(asHumanAdminOf(orgB, get(CORPUS + "/cases")))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.total").value(0));
    mvc.perform(asHumanAdminOf(orgB, patch(CORPUS + "/cases/" + foreign))
            .content("{\"candidate\":\"otro\",\"reason\":\"intento\"}"))
        .andExpect(status().isNotFound());
    mvc.perform(asHumanAdminOf(orgB, delete(CORPUS + "/cases/" + foreign))
            .content("{\"reason\":\"intento\"}"))
        .andExpect(status().isNotFound());

    assertThat(jdbc.queryForObject("select count(*) from llm.moderation_corpus_cases where id = ?",
        Integer.class, foreign)).isEqualTo(1);
  }

  @Test
  void anotherOrganizationsGoldenAndPolicyVersionsAreInvisible() throws Exception {
    jdbc.update("insert into llm.moderation_golden_versions (organization_id, version, labels_hash, reason,"
        + " case_count) values (?, 1, repeat('g', 64), 'it', 0)", orgA);
    jdbc.update("insert into llm.moderation_policy_versions (organization_id, version, policy_hash,"
        + " corpus_policy, provider_thresholds, provider_categories, category_map, golden_version, reason, actor)"
        + " values (?, 1, repeat('a', 64), '{}'::jsonb, '{}'::jsonb, '{}'::jsonb, '{}'::jsonb, 1, 'it', ?)",
        orgA, UUID.randomUUID());
    jdbc.update("insert into llm.moderation_policy_activations (organization_id, policy_version, action, actor,"
        + " reason) values (?, 1, 'ACTIVATE', ?, 'it')", orgA, UUID.randomUUID());

    mvc.perform(asHumanAdminOf(orgA, get("/api/llm/admin/moderation/golden/versions")))
        .andExpect(jsonPath("$.items.length()").value(1));
    mvc.perform(asHumanAdminOf(orgB, get("/api/llm/admin/moderation/golden/versions")))
        .andExpect(jsonPath("$.items.length()").value(0));
    mvc.perform(asHumanAdminOf(orgB, get("/api/llm/admin/moderation/policy/versions")))
        .andExpect(jsonPath("$.items.length()").value(0));
    mvc.perform(asHumanAdminOf(orgB, get("/api/llm/admin/moderation/policy/activations")))
        .andExpect(jsonPath("$.items.length()").value(0));
    mvc.perform(asHumanAdminOf(orgB, get("/api/llm/admin/moderation/policy/versions/1/preview")))
        .andExpect(status().isNotFound());
  }

  @Test
  void anotherOrganizationsCourseBudgetAnswersLikeOneThatDoesNotExist() throws Exception {
    UUID course = UUID.randomUUID();
    jdbc.update("insert into llm.course_organizations (course_id, organization_id) values (?, ?)", course, orgA);

    mvc.perform(asHumanAdminOf(orgB, get("/api/llm/courses/" + course + "/ai-budget")))
        .andExpect(status().isNotFound());
    for (UUID id : List.of(course, UUID.randomUUID())) {
      mvc.perform(asHumanAdminOf(orgB, put("/api/llm/admin/courses/" + id + "/ai-budget"))
              .content("{\"total_usd\":\"1\",\"reason\":\"audit\"}"))
          .andExpect(status().isNotFound());
    }
  }

  @Test
  void anotherOrganizationsBenchmarkRunAnswersLikeOneThatDoesNotExist() throws Exception {
    UUID course = UUID.randomUUID();
    UUID run = UUID.randomUUID();
    jdbc.update("insert into llm.course_organizations (course_id, organization_id) values (?, ?)", course, orgA);
    jdbc.update("insert into llm.rag_benchmark_runs (id, course_cohort_id, executed_at, total_cases,"
        + " successful_cases, recall_at_3, citation_rate, abstention_rate, cross_cohort_violations, kpi_achieved)"
        + " values (?, ?, now(), 0, 0, 0, 0, 0, 0, false)", run, course);

    mvc.perform(asHumanAdminOf(orgA, get("/api/llm/admin/rag/benchmark/runs/" + run)))
        .andExpect(status().isOk());
    mvc.perform(asHumanAdminOf(orgB, get("/api/llm/admin/rag/benchmark/runs/" + run)))
        .andExpect(status().isNotFound());
  }

  @Test
  void eachOrganizationRetriesWithItsOwnDeferredPolicy() {
    jdbc.update("insert into llm.deferred_evaluation_policies (organization_id, evaluation_kind, max_retries,"
        + " reason) values (?, 'AI_USAGE', 9, 'it')", orgA);

    try (var ignored = organizations.bindOrganization(orgA)) {
      assertThat(deferred.currentPolicy().maxRetries()).isEqualTo(9);
    }
    try (var ignored = organizations.bindOrganization(orgB)) {
      assertThat(deferred.currentPolicy().maxRetries()).isEqualTo(5);
    }
  }

  @Test
  void anotherOrganizationsAgentChatIsInvisible() {
    UUID course = UUID.randomUUID();
    UUID learner = UUID.randomUUID();
    var turn = new AgentChatPort.NewTurn(UUID.randomUUID(), "pregunta", OffsetDateTime.now(),
        new AgentChatPort.Answer("respuesta", "material", List.of(), OffsetDateTime.now()), "req", null);

    try (var ignored = organizations.bindOrganization(orgA)) {
      agentChat.save(course, learner, turn);
      assertThat(agentChat.recent(course, learner, 10)).hasSize(2);
    }
    try (var ignored = organizations.bindOrganization(orgB)) {
      assertThat(agentChat.recent(course, learner, 10)).isEmpty();
      assertThat(agentChat.turn(course, learner, turn.requestKey())).isEmpty();
    }
  }
}
