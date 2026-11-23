package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.JdbcAgentChat;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.notebook.JdbcNotebookPdfJobs;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.notebook.JdbcNotebookPdfSettings;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.notebook.JdbcSummaryPlans;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AgentChatPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.InteractionUsagePort.Lane;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.NotebookIngestionQueuePort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.NotebookInstitutionSettingsPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.NotebookPdfJobPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.NotebookPdfSettingsPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.NotebookSourcePort;
import ar.edu.utn.frc.tup.piv.llm.application.service.notebook.NotebookFileGate;
import ar.edu.utn.frc.tup.piv.llm.application.service.notebook.NotebookInstitutionDefaults;
import ar.edu.utn.frc.tup.piv.llm.application.service.notebook.NotebookSourceService;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookSourceKind;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookSourceState;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.PdfConfig;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.SummaryPlan;
import ar.edu.utn.frc.tup.piv.llm.support.TestOrganization;
import java.time.Duration;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/** Plan de los resúmenes y resumen en PDF del cuaderno (V331, SDD 22) con Postgres real. */
@DisplayName("Plan del resumen y resumen en PDF del cuaderno")
class NotebookSummaryPdfIT extends AbstractIntegrationIT {
  private static final OffsetDateTime T0 = OffsetDateTime.of(2026, 11, 22, 12, 0, 0, 0, ZoneOffset.UTC);
  private static final SummaryPlan PLAN = new SummaryPlan("Microservicios", "Parcial", SummaryPlan.Level.BASIC,
      List.of(new SummaryPlan.Section("s1", "Kafka", "Tópicos", SummaryPlan.Depth.DEEP, true, false)),
      List.of("ejemplos"), List.of("Docker"));
  private static final PdfConfig CONFIG = new PdfConfig("Microservicios", 3, PdfConfig.PageSize.LETTER,
      PdfConfig.FontSize.LARGE, true, true, false, List.of());

  @Autowired JdbcAgentChat chats;
  @Autowired JdbcSummaryPlans plans;
  @Autowired JdbcNotebookPdfJobs jobs;
  @Autowired JdbcNotebookPdfSettings pdfSettings;
  @Autowired NotebookSourcePort sources;
  @Autowired NotebookSourceService sourceService;
  @Autowired NotebookIngestionQueuePort ingestion;
  @Autowired NotebookFileGate files;
  @Autowired NotebookInstitutionSettingsPort institutionRows;
  @Autowired NotebookInstitutionDefaults institutionDefaults;
  @Autowired JdbcTemplate jdbc;

  private final UUID course = UUID.randomUUID();
  private final UUID student = UUID.randomUUID();

  @BeforeEach
  void setUp() {
    ownCourse(course);
  }

  @AfterEach
  void cleanUp() {
    sourceService.deleteCohort(course);
    jdbc.update("delete from llm.agent_chat_messages where course_cohort_id = ?", course);
    jdbc.update("delete from llm.notebook_course_settings where course_cohort_id = ?", course);
  }

  private int saved;

  private UUID summary(String kind) {
    OffsetDateTime at = T0.plusMinutes(saved++);
    return chats.save(course, student, new AgentChatPort.NewTurn(UUID.randomUUID(), "pregunta", at,
        new AgentChatPort.Answer("## Micro\nTexto", kind, List.of(), at), "req-it", null)).reply().id();
  }

  private UUID pdfSource(UUID key) {
    var source = sources.insert(new NotebookSourcePort.NewSource(course, student, NotebookSourceKind.PDF,
        "Microservicios", null, new NotebookSourcePort.Content(key.toString().replace("-", "") + "0".repeat(32),
            null, null), new NotebookSourcePort.Trace("req-it", null)));
    return source.id();
  }

  private NotebookPdfJobPort.NewJob job(UUID source, UUID message, UUID key) {
    return new NotebookPdfJobPort.NewJob(source, course, student,
        new NotebookPdfJobPort.Frozen(message, null, PLAN, CONFIG,
            new NotebookPdfJobPort.Selection(Set.of(UUID.randomUUID()), Set.of(UUID.randomUUID()))),
        Lane.COURSE, new NotebookPdfJobPort.Charge("DAILY", LocalDate.of(2026, 11, 22), 2), key,
        new NotebookSourcePort.Trace("req-it", "00-a-b-01"));
  }

  @Test
  void savesReadsAndRetouchesThePlanOfASummary() {
    UUID older = summary("summary");
    UUID latest = summary("summary");
    UUID answer = summary("material");

    plans.save(course, student, older, PLAN);
    plans.save(course, student, older, new SummaryPlan("Otro", "", null, PLAN.sections(), List.of(), List.of()));

    var stored = plans.find(course, student, older).orElseThrow();
    assertThat(stored.plan()).isEqualTo(PLAN);
    assertThat(stored.version()).isEqualTo(1);
    assertThat(plans.findAll(course, student, List.of(older, latest))).containsOnlyKeys(older);
    assertThat(plans.findAll(course, student, List.of())).isEmpty();
    assertThat(plans.find(course, UUID.randomUUID(), older)).isEmpty();

    assertThat(plans.summary(course, student, older).orElseThrow().latest()).isFalse();
    assertThat(plans.summary(course, student, latest).orElseThrow().latest()).isTrue();
    assertThat(plans.summary(course, student, answer)).isEmpty();

    assertThat(plans.update(course, student, older, PLAN, 1).orElseThrow().version()).isEqualTo(2);
    assertThat(plans.update(course, student, older, PLAN, 1)).isEmpty();

    jdbc.update("delete from llm.agent_chat_messages where id = ?", older);
    assertThat(plans.find(course, student, older)).isEmpty();
  }

  @Test
  void aPdfWaitsOutsideTheReadingQueueUntilItIsWrittenAndThenItIsReadAndDownloaded() {
    UUID message = summary("summary");
    UUID key = UUID.randomUUID();
    UUID source = pdfSource(key);
    jobs.insert(job(source, message, key));

    assertThat(jobs.sourceByKey(course, student, key)).contains(source);
    assertThat(jobs.hasActive(course, student)).isTrue();
    assertThat(sources.find(source, course, student).orElseThrow().generated()).isTrue();
    assertThat(files.limits(course).maxFiles()).isPositive();
    assertThat(ingestion.claimNext(Duration.ofMinutes(1))).isEmpty();

    var claimed = jobs.claimNext(Duration.ofMinutes(5)).orElseThrow();
    assertThat(claimed.frozen().plan()).isEqualTo(PLAN);
    assertThat(claimed.frozen().config()).isEqualTo(CONFIG);
    assertThat(claimed.charge().count()).isEqualTo(2);
    assertThat(claimed.attempts()).isEqualTo(1);
    assertThat(jobs.extend(claimed.id(), claimed.token(), Duration.ofMinutes(5))).isTrue();
    assertThat(jobs.file(source, course, student)).isEmpty();

    assertThat(jobs.complete(claimed, new byte[] {37, 80, 68, 70}, 3)).isTrue();
    assertThat(jobs.hasActive(course, student)).isFalse();
    assertThat(jobs.file(source, course, student).orElseThrow().pages()).isEqualTo(3);
    assertThat(jobs.pages(course, student, List.of(source))).containsEntry(source, 3);
    assertThat(jobs.pages(course, student, List.of())).isEmpty();
    var reading = ingestion.claimNext(Duration.ofMinutes(1)).orElseThrow();
    assertThat(reading.source().id()).isEqualTo(source);
    assertThat(reading.bytes()).containsExactly(37, 80, 68, 70);
    assertThat(jobs.complete(claimed, new byte[] {1}, 1)).isFalse();
  }

  @Test
  void aFailedPdfIsRetriedAndOnlyOneIsActiveAtATime() {
    UUID message = summary("summary");
    UUID key = UUID.randomUUID();
    UUID source = pdfSource(key);
    jobs.insert(job(source, message, key));
    assertThatThrownBy(() -> jobs.insert(job(pdfSource(UUID.randomUUID()), message, UUID.randomUUID())))
        .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);

    var claimed = jobs.claimNext(Duration.ofMinutes(5)).orElseThrow();
    assertThat(jobs.retryLater(claimed.id(), claimed.token(), Duration.ZERO)).isTrue();
    claimed = jobs.claimNext(Duration.ofMinutes(5)).orElseThrow();
    assertThat(jobs.fail(claimed, "PDF_GENERATION_FAILED", () -> { })).isTrue();
    var failedSource = sources.find(source, course, student).orElseThrow();
    assertThat(failedSource.state()).isEqualTo(NotebookSourceState.FAILED);
    assertThat(failedSource.failure().retryable()).isTrue();
    assertThat(jobs.failed(source, course, student)).contains(new NotebookPdfJobPort.Failed(Lane.COURSE, 3));

    assertThat(jobs.requeue(source, course, student, null)).isTrue();
    assertThat(jobs.requeue(source, course, student, null)).isFalse();
    assertThat(sources.find(source, course, student).orElseThrow().state()).isEqualTo(NotebookSourceState.QUEUED);
    assertThat(jobs.failed(source, course, student)).isEmpty();

    sources.delete(source, course, student);
    assertThat(jobs.claimNext(Duration.ofMinutes(5))).isEmpty();
  }

  // Un intento que se cortó sin cerrarse (el proceso cayó o tiró un Error) deja el
  // trabajo RUNNING con el reclamo vencido: con intentos disponibles se vuelve a
  // tomar; con los intentos agotados no, queda fallido junto con su fuente.
  @Test
  void aJobThatExhaustedItsAttemptsWithoutClosingIsNotClaimedAgainButFailed() {
    UUID message = summary("summary");
    UUID key = UUID.randomUUID();
    UUID source = pdfSource(key);
    jobs.insert(job(source, message, key));
    var claimed = jobs.claimNext(Duration.ofMinutes(5)).orElseThrow();
    jdbc.update("update llm.notebook_pdf_jobs set claimed_until = now() - interval '1 minute' where id = ?",
        claimed.id());
    assertThat(jobs.exhausted()).extracting(NotebookPdfJobPort.Job::sourceId).doesNotContain(source);
    claimed = jobs.claimNext(Duration.ofMinutes(5)).orElseThrow();
    assertThat(claimed.attempts()).isEqualTo(2);

    jdbc.update("update llm.notebook_pdf_jobs set attempts = ?, claimed_until = now() - interval '1 minute'"
        + " where id = ?", NotebookPdfJobPort.MAX_ATTEMPTS, claimed.id());
    assertThat(jobs.claimNext(Duration.ofMinutes(5))).isEmpty();

    var abandoned = jobs.exhausted().stream().filter(job -> job.sourceId().equals(source)).findFirst()
        .orElseThrow();
    assertThat(abandoned.charge().count()).isEqualTo(2);

    // Si la devolución falla, la transacción se revierte: sigue agotado y nada cambió.
    assertThatThrownBy(() -> jobs.fail(abandoned, "PDF_GENERATION_FAILED", () -> {
      throw new IllegalStateException("devolución");
    })).isInstanceOf(RuntimeException.class).hasMessageContaining("devolución");
    assertThat(jobs.hasActive(course, student)).isTrue();
    assertThat(sources.find(source, course, student).orElseThrow().state()).isNotEqualTo(NotebookSourceState.FAILED);

    var refunded = new java.util.concurrent.atomic.AtomicBoolean();
    assertThat(jobs.fail(abandoned, "PDF_GENERATION_FAILED", () -> refunded.set(true))).isTrue();
    assertThat(refunded).isTrue();
    assertThat(jobs.hasActive(course, student)).isFalse();
    assertThat(sources.find(source, course, student).orElseThrow().state()).isEqualTo(NotebookSourceState.FAILED);
    assertThat(jobs.failed(source, course, student)).isPresent();
    assertThat(jobs.exhausted()).extracting(NotebookPdfJobPort.Job::sourceId).doesNotContain(source);
  }

  // Un trabajo guardado que ya no se puede leer (un catálogo que cambió) se
  // reclama igual, sin lo congelado, para dejarlo fallido y seguir con la cola.
  @Test
  void aJobThatCanNoLongerBeReadIsClaimedToBeFailedInsteadOfStoppingTheQueue() {
    UUID message = summary("summary");
    UUID key = UUID.randomUUID();
    UUID source = pdfSource(key);
    jobs.insert(job(source, message, key));
    jdbc.update("update llm.notebook_pdf_jobs set plan_snapshot = '\"no es un plan\"'::jsonb where source_id = ?",
        source);

    var claimed = jobs.claimNext(Duration.ofMinutes(5)).orElseThrow();
    assertThat(claimed.sourceId()).isEqualTo(source);
    assertThat(claimed.frozen()).isNull();
    assertThat(claimed.charge().count()).isEqualTo(2);

    assertThat(jobs.fail(claimed, "PDF_UNREADABLE", () -> { })).isTrue();
    var failed = sources.find(source, course, student).orElseThrow();
    assertThat(failed.state()).isEqualTo(NotebookSourceState.FAILED);
    assertThat(failed.failure().retryable()).isFalse();
    assertThat(jobs.hasActive(course, student)).isFalse();
  }

  @Test
  void theLimitsOfACourseOfAnotherOrganizationAreNotOverwritten() {
    pdfSettings.saveCourse(course, new NotebookPdfSettingsPort.Course(false, 6, 8), UUID.randomUUID());
    jdbc.update("update llm.notebook_course_settings set organization_id = ? where course_cohort_id = ?",
        UUID.randomUUID(), course);

    assertThatThrownBy(() -> pdfSettings.saveCourse(course, new NotebookPdfSettingsPort.Course(true, 50, 40),
        UUID.randomUUID())).isInstanceOf(OrganizationScopeContext.OrganizationScopeUnavailableException.class);
    assertThat(jdbc.queryForObject("select pdf_max_pages from llm.notebook_course_settings"
        + " where course_cohort_id = ?", Integer.class, course)).isEqualTo(6);
  }

  @Test
  void storesTheLimitsOfTheTeacherAndOfTheOrganization() {
    assertThat(pdfSettings.course(course)).isEqualTo(NotebookPdfSettingsPort.Course.NONE);
    pdfSettings.saveCourse(course, new NotebookPdfSettingsPort.Course(false, 6, 8), UUID.randomUUID());
    assertThat(pdfSettings.course(course)).isEqualTo(new NotebookPdfSettingsPort.Course(false, 6, 8));
    assertThat(files.limits(course).maxFiles()).isPositive();

    UUID organization = TestOrganization.ID;
    jdbc.update("delete from llm.notebook_platform_settings where organization_id = ?", organization);
    assertThat(pdfSettings.platform(organization)).isEmpty();
    assertThat(pdfSettings.platformSaved(organization)).isEmpty();
    assertThat(pdfSettings.savePlatform(organization, new NotebookPdfSettingsPort.Platform(true, 8),
        UUID.randomUUID())).isFalse();

    institutionRows.save(organization, institutionDefaults.fallback(), UUID.randomUUID(), false);
    assertThat(pdfSettings.platform(organization)).contains(new NotebookPdfSettingsPort.Platform(false, 10));
    UUID admin = UUID.randomUUID();
    assertThat(pdfSettings.savePlatform(organization, new NotebookPdfSettingsPort.Platform(true, 8),
        admin)).isTrue();
    assertThat(pdfSettings.platformSaved(organization)).hasValueSatisfying(saved -> {
      assertThat(saved.updatedBy()).isEqualTo(admin);
      assertThat(saved.updatedAt()).isNotNull();
    });
    assertThat(pdfSettings.platformForCourse(course)).contains(new NotebookPdfSettingsPort.Platform(true, 8));
    assertThat(plans.deleteByCohort(course)).isZero();
    jdbc.update("delete from llm.notebook_platform_settings where organization_id = ?", organization);
  }

  // La ruta del ADMIN escribe solo la fila de su organización y crea la configuración si no la tenía.
  @Test
  void theAdminChangesOnlyThePdfLimitsOfTheirOrganization() throws Exception {
    UUID other = UUID.randomUUID();
    jdbc.update("delete from llm.notebook_platform_settings where organization_id = ?", TestOrganization.ID);
    institutionRows.save(other, institutionDefaults.fallback(), UUID.randomUUID(), false);
    String path = "/api/llm/admin/notebook/settings/pdf";

    var read = mvc.perform(admin(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get(path)))
        .andReturn().getResponse();
    assertThat(read.getStatus()).isEqualTo(200);
    assertThat(json.readTree(read.getContentAsString()).get("pdf_enabled").asBoolean()).isFalse();

    var saved = mvc.perform(admin(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put(path))
        .content("{\"pdf_enabled\":true,\"pdf_max_pages\":8}")).andReturn().getResponse();
    assertThat(saved.getStatus()).as(saved.getContentAsString()).isEqualTo(200);
    assertThat(pdfSettings.platform(TestOrganization.ID)).contains(new NotebookPdfSettingsPort.Platform(true, 8));
    assertThat(pdfSettings.platform(other)).contains(new NotebookPdfSettingsPort.Platform(false, 10));

    var student = mvc.perform(ar.edu.utn.frc.tup.piv.llm.support.GatewayHeaders.humanAs(UUID.randomUUID(), "STUDENT")
        .apply(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get(path))
        .header("X-Organization-Id", TestOrganization.ID.toString())).andReturn().getResponse();
    assertThat(student.getStatus()).isEqualTo(403);
    jdbc.update("delete from llm.notebook_platform_settings where organization_id in (?, ?)", TestOrganization.ID,
        other);
  }

  private static org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder admin(
      org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder request) {
    return ar.edu.utn.frc.tup.piv.llm.support.GatewayHeaders.humanAs(
            ar.edu.utn.frc.tup.piv.llm.support.GatewayHeaders.ADMIN, "ADMIN").apply(request)
        .header("X-Organization-Id", TestOrganization.ID.toString())
        .contentType(org.springframework.http.MediaType.APPLICATION_JSON);
  }
}
