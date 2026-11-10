package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.AiConsumptionRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.CalibrationDraftRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.RagDocumentRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.RagIngestionJobRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.credits.JdbcCreditCallQueryAdapter;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.ConsumptionFilter;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.CreditCallQuery;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.InvalidConsumptionParameterException;
import ar.edu.utn.frc.tup.piv.llm.support.GatewayHeaders;
import java.time.LocalDate;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;

/** Real PostgreSQL regressions for administrative and ID-only tenant boundaries. */
class AdministrativeOrganizationIsolationIT extends AbstractIntegrationIT {
  @Autowired OrganizationScopeContext scope;
  @Autowired JdbcCreditCallQueryAdapter calls;
  @Autowired CalibrationDraftRepository drafts;
  @Autowired AiConsumptionRepository consumption;
  @Autowired RagDocumentRepository documents;
  @Autowired RagIngestionJobRepository jobs;

  private final UUID organizationA = UUID.randomUUID();
  private final UUID organizationB = UUID.randomUUID();
  private final UUID courseA = UUID.randomUUID();
  private final UUID courseB = UUID.randomUUID();
  private final UUID draftA = UUID.randomUUID();
  private final UUID draftB = UUID.randomUUID();
  private final UUID documentA = UUID.randomUUID();
  private final UUID documentB = UUID.randomUUID();
  private final UUID jobB = UUID.randomUUID();
  private final String provider = "org-audit-" + UUID.randomUUID();

  @BeforeEach
  void seedOrganizations() {
    for (UUID[] pair : new UUID[][] {{courseA, organizationA}, {courseB, organizationB}}) {
      jdbc.update("insert into llm.course_organizations(course_id,organization_id) values (?,?)", pair[0], pair[1]);
    }
    insertCall(courseA, 1);
    insertCall(courseA, 2);
    insertCall(courseB, 100);
    insertDraft(draftA, courseA);
    insertDraft(draftB, courseB);
    insertDocument(documentA, courseA);
    insertDocument(documentB, courseB);
    jdbc.update("insert into llm.rag_ingestion_jobs(id,course_cohort_id,content_id,source_type,url,version,state)"
        + " values (?,?,'audit','LINK','https://example.invalid/material',1,'FAILED')", jobB, courseB);
  }

  @AfterEach
  void restoreMode() {
  }

  @Test
  void callsAndCursorRemainInsideTheSelectedOrganization() {
    String cursor;
    try (var ignored = scope.bindOrganization(organizationA)) {
      var first = calls.calls(query(null, 1));
      assertThat(first.items()).hasSize(1);
      assertThat(first.items().getFirst().course()).isEqualTo(courseA);
      cursor = first.nextCursor();
      assertThat(cursor).isNotNull();
      assertThat(calls.calls(query(cursor, 10)).items()).hasSize(1);
      assertThat(calls.calls(query(null, 10)).items()).hasSize(2);
      assertThat(calls.calls(new CreditCallQuery(period(), Map.of("provider", provider,
          "course_cohort_id", courseB.toString()), null, 10)).items()).isEmpty();
    }
    try (var ignored = scope.bindOrganization(organizationB)) {
      assertThat(calls.calls(query(null, 10)).items()).hasSize(1);
      assertThatThrownBy(() -> calls.calls(query(cursor, 10)))
          .isInstanceOf(InvalidConsumptionParameterException.class);
    }
  }

  @Test
  void draftDetailsPagesAndCountsDoNotExposeOtherOrganizations() {
    try (var ignored = scope.bindOrganization(organizationA)) {
      assertThat(drafts.findById(draftA)).isPresent();
      assertThat(drafts.findById(draftB)).isEmpty();
      assertThat(drafts.countAll()).isEqualTo(1);
      assertThat(drafts.findPage(0, 1)).extracting(value -> value.draftId()).containsExactly(draftA);
      assertThat(drafts.findPage(1, 1)).isEmpty();
    }
  }

  @Test
  void foreignDraftAnswersLikeMissingDraft() throws Exception {
    for (UUID id : java.util.List.of(draftB, UUID.randomUUID())) {
      mvc.perform(GatewayHeaders.humanAs(GatewayHeaders.ADMIN, "ADMIN")
              .apply(get("/api/llm/admin/calibration-drafts/" + id).param("reason", "audit"))
              .header("X-Organization-Id", organizationA).header("X-Request-Id", "organization-regression"))
          .andExpect(status().isNotFound());
    }
  }

  @Test
  void administrativeAggregatesExcludeForeignCallsBeforeSumming() {
    try (var ignored = scope.bindOrganization(organizationA)) {
      assertThat(consumption.totals(period()).calls()).isEqualTo(2);
      assertThat(consumption.totals(period()).costUsd()).isEqualByComparingTo("3");
      assertThat(consumption.byDomain(period())).hasSize(1);
    }
  }

  @Test
  void documentsAndJobsAreHiddenBeforeAdministrativeAuthorization() {
    try (var ignored = scope.bindOrganization(organizationA)) {
      assertThat(documents.findById(documentA)).isPresent();
      assertThat(documents.findById(documentB)).isEmpty();
      assertThat(documents.getPdfBytes(documentB)).isNull();
      assertThat(jobs.findById(jobB)).isEmpty();
    }
  }

  @ParameterizedTest
  @ValueSource(strings = {"quality-report", "activate", "delete"})
  void foreignDocumentOperationsReturnNotFoundToOrganizationAdmin(String operation) throws Exception {
    String path = "/api/llm/rag/documents/" + documentB;
    var request = switch (operation) {
      case "delete" -> delete(path);
      case "activate" -> post(path + "/activate");
      default -> get(path + "/quality-report");
    };
    mvc.perform(GatewayHeaders.humanAs(GatewayHeaders.ADMIN, "ADMIN").apply(request)
            .header("X-Organization-Id", organizationA).header("X-Request-Id", "organization-regression"))
        .andExpect(status().isNotFound());
    assertThat(jdbc.queryForObject("select active from llm.rag_documents where id=?", Boolean.class, documentB))
        .isTrue();
  }

  @Test
  void foreignJobCannotBeRetriedByOrganizationAdmin() throws Exception {
    mvc.perform(GatewayHeaders.humanAs(GatewayHeaders.ADMIN, "ADMIN")
            .apply(post("/api/llm/rag/jobs/" + jobB + "/retry"))
            .header("X-Organization-Id", organizationA).header("X-Request-Id", "organization-regression"))
        .andExpect(status().isNotFound());
    assertThat(jdbc.queryForObject("select state from llm.rag_ingestion_jobs where id=?", String.class, jobB))
        .isEqualTo("FAILED");
  }

  @Test
  void organizationAdminCanStillActivateAndRetireOwnDocument() throws Exception {
    String path = "/api/llm/rag/documents/" + documentA;
    mvc.perform(GatewayHeaders.humanAs(GatewayHeaders.ADMIN, "ADMIN").apply(post(path + "/activate"))
        .header("X-Organization-Id", organizationA).header("X-Request-Id", "organization-own-regression"))
        .andExpect(status().isOk());
    mvc.perform(GatewayHeaders.humanAs(GatewayHeaders.ADMIN, "ADMIN").apply(delete(path))
        .header("X-Organization-Id", organizationA).header("X-Request-Id", "organization-own-regression"))
        .andExpect(status().isNoContent());
    assertThat(jdbc.queryForObject("select active from llm.rag_documents where id=?", Boolean.class, documentA))
        .isFalse();
  }

  private CreditCallQuery query(String cursor, int limit) {
    return new CreditCallQuery(period(), Map.of("provider", provider), cursor, limit);
  }

  private static ConsumptionFilter period() {
    return new ConsumptionFilter(LocalDate.of(2026, 6, 1), LocalDate.of(2026, 6, 2), true);
  }

  private void insertCall(UUID course, int cost) {
    jdbc.update("insert into llm.ai_call_log(occurred_at,function_key,provider,model,domain,course_cohort_id,"
        + "input_tokens,output_tokens,cost_usd,latency_ms,outcome,attempts)"
        + " values ('2026-06-01T12:00:00Z','TUTOR',?,'audit','tutor',?,1,1,?,1,'OK',1)", provider, course, cost);
  }

  private void insertDraft(UUID id, UUID course) {
    jdbc.update("insert into llm.calibration_drafts(draft_id,course_id,target_type,created_by_user_id)"
        + " values (?,?,'COURSE',?)", id, course, TEACHER);
  }

  private void insertDocument(UUID id, UUID course) {
    jdbc.update("insert into llm.rag_documents(id,course_cohort_id,file_name,file_size_bytes,page_count,"
        + "chunk_count,uploaded_at,pdf_bytes,active) values (?,?,'audit.pdf',1,1,1,now(),?,true)",
        id, course, new byte[] {1});
  }
}
