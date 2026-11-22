package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.agent;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.ActiveStudentAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AgentEnablementPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.NotebookPdfJobPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.SummaryPlanPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.CourseAiGuard;
import ar.edu.utn.frc.tup.piv.llm.application.service.agent.AgentEnablementService;
import ar.edu.utn.frc.tup.piv.llm.application.service.agent.NotebookSettings;
import ar.edu.utn.frc.tup.piv.llm.application.service.notebook.NotebookPdfService;
import ar.edu.utn.frc.tup.piv.llm.application.service.notebook.SummaryPlanService;
import ar.edu.utn.frc.tup.piv.llm.configuration.GatewayCallerDetails;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookSource;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookSourceKind;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookSourceState;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.PdfConfig;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.SummaryPlan;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

/** Plan del resumen, pedido y descarga del PDF: solo el alumno activo y donde el cuaderno responde. */
class NotebookPdfControllersTest {
  private static final UUID COURSE = UUID.randomUUID();
  private static final UUID STUDENT = UUID.randomUUID();
  private static final UUID MESSAGE = UUID.randomUUID();
  private static final OffsetDateTime AT = OffsetDateTime.parse("2026-11-22T10:00:00Z");
  private static final SummaryPlan PLAN = new SummaryPlan("Microservicios", "", null,
      List.of(new SummaryPlan.Section("s1", "Kafka", "", SummaryPlan.Depth.DEEP, true, false)), List.of(),
      List.of());

  private final ActiveStudentAuthorization courses = mock(ActiveStudentAuthorization.class);
  private final AgentEnablementPort enablementPort = mock(AgentEnablementPort.class);
  private final CourseAiGuard guard = mock(CourseAiGuard.class);
  private final SummaryPlanService plans = mock(SummaryPlanService.class);
  private final NotebookPdfService pdfs = mock(NotebookPdfService.class);
  private NotebookAccess access;

  @BeforeEach
  void setUp() {
    when(courses.require(eq(COURSE), any())).thenAnswer(call -> call.getArgument(1));
    when(enablementPort.isEnabled(COURSE)).thenReturn(true);
    when(guard.allows(COURSE)).thenReturn(true);
    var token = UsernamePasswordAuthenticationToken.authenticated(STUDENT.toString(), null, List.of());
    token.setDetails(new GatewayCallerDetails(STUDENT.toString(), "req-1", null, Set.of(), Set.of("STUDENT")));
    SecurityContextHolder.getContext().setAuthentication(token);
    access = new NotebookAccess(courses, new AgentEnablementService(enablementPort, "all"), guard,
        new NotebookSettings(true, true, 10, 1000));
  }

  @AfterEach
  void clearSecurity() {
    SecurityContextHolder.clearContext();
  }

  @Test
  void readsAndRetouchesThePlan() {
    var stored = new SummaryPlanPort.Stored(MESSAGE, PLAN, 2, AT);
    when(plans.get(eq(COURSE), any(), eq(MESSAGE))).thenReturn(stored);
    when(plans.update(eq(COURSE), any(), eq(MESSAGE), any(), eq(2))).thenReturn(stored);
    var controller = new NotebookSummaryPlanController(access, plans);

    var view = controller.get(COURSE, MESSAGE);
    assertThat(view.sections().get(0).depth()).isEqualTo("deep");
    assertThat(view.level()).isEqualTo("intermediate");
    assertThat(view.version()).isEqualTo(2);

    var input = new NotebookSummaryPlanController.PlanInput("Microservicios", null, "basic",
        List.of(new NotebookSummaryPlanController.SectionInput("s1", "Kafka", null, "brief", true)), null, null, 2);
    controller.update(COURSE, MESSAGE, input);
    var sent = ArgumentCaptor.forClass(SummaryPlan.class);
    verify(plans).update(eq(COURSE), any(), eq(MESSAGE), sent.capture(), eq(2));
    assertThat(sent.getValue().level()).isEqualTo(SummaryPlan.Level.BASIC);
    assertThat(sent.getValue().sections().get(0).depth()).isEqualTo(SummaryPlan.Depth.BRIEF);
    assertThat(sent.getValue().sections().get(0).examples()).isTrue();
  }

  @Test
  void rejectsOptionsOutOfTheCatalog() {
    var controller = new NotebookSummaryPlanController(access, plans);
    var badLevel = new NotebookSummaryPlanController.PlanInput("Micro", null, "experto",
        List.of(new NotebookSummaryPlanController.SectionInput(null, "A", null, null, null)), null, null, 1);
    var badDepth = new NotebookSummaryPlanController.PlanInput("Micro", null, null,
        List.of(new NotebookSummaryPlanController.SectionInput(null, "A", null, "x", null)), null, null, 1);
    var badTitle = new NotebookSummaryPlanController.PlanInput("ab", null, null,
        List.of(new NotebookSummaryPlanController.SectionInput(null, "A", null, null, null)), null, null, 1);
    var blankSection = new NotebookSummaryPlanController.PlanInput("Micro", null, null,
        List.of(new NotebookSummaryPlanController.SectionInput(null, " ", null, null, null)), null, null, 1);

    for (var input : List.of(badLevel, badDepth, badTitle, blankSection)) {
      assertThatThrownBy(() -> controller.update(COURSE, MESSAGE, input)).isInstanceOf(CodedException.class);
    }
  }

  @Test
  void createsThePdfWith202AndTheDefaults() {
    var source = new NotebookSource(UUID.randomUUID(), COURSE, STUDENT, NotebookSourceKind.PDF, "Micro", null,
        NotebookSourceState.QUEUED, null, AT, true);
    UUID key = UUID.randomUUID();
    when(pdfs.request(eq(COURSE), any(), eq(MESSAGE), any(), eq(key))).thenReturn(source);
    var controller = new NotebookPdfController(access, pdfs);

    var response = controller.create(COURSE, MESSAGE, key,
        new NotebookPdfController.PdfRequest("Micro", 3, null, null, null, false, null, null));

    assertThat(response.getStatusCode()).isEqualTo(HttpStatus.ACCEPTED);
    assertThat(response.getBody().kind()).isEqualTo("pdf");
    assertThat(response.getBody().generated()).isTrue();
    var config = ArgumentCaptor.forClass(PdfConfig.class);
    verify(pdfs).request(eq(COURSE), any(), eq(MESSAGE), config.capture(), eq(key));
    assertThat(config.getValue().pageSize()).isEqualTo(PdfConfig.PageSize.A4);
    assertThat(config.getValue().cover()).isTrue();
    assertThat(config.getValue().toc()).isFalse();
    assertThat(config.getValue().sourcesList()).isTrue();
  }

  @Test
  void rejectsABadDocumentConfiguration() {
    var controller = new NotebookPdfController(access, pdfs);
    for (var request : List.of(
        new NotebookPdfController.PdfRequest("Micro", 3, "a3", null, null, null, null, null),
        new NotebookPdfController.PdfRequest("Micro", 3, "letter", "huge", null, null, null, null),
        new NotebookPdfController.PdfRequest("  a ", 3, null, null, null, null, null, null))) {
      assertThatThrownBy(() -> controller.create(COURSE, MESSAGE, null, request)).isInstanceOf(CodedException.class);
    }
  }

  @Test
  void downloadsThePdfAsAnAttachmentThatIsNotCached() {
    UUID source = UUID.randomUUID();
    when(pdfs.download(eq(COURSE), any(CallerIdentity.class), eq(source)))
        .thenReturn(new NotebookPdfJobPort.StoredFile("Micro: Kafka", new byte[] {37, 80}, 2));

    var response = new NotebookPdfController(access, pdfs).download(COURSE, source);

    assertThat(response.getHeaders().getContentType()).isEqualTo(MediaType.APPLICATION_PDF);
    assertThat(response.getHeaders().getFirst(HttpHeaders.CONTENT_DISPOSITION))
        .startsWith("attachment").contains("filename*=UTF-8''Micro-%20Kafka.pdf");
    assertThat(response.getHeaders().getCacheControl()).contains("no-store");
    assertThat(response.getHeaders().getFirst("X-Content-Type-Options")).isEqualTo("nosniff");
    assertThat(response.getBody()).containsExactly(37, 80);
  }

  @Test
  void aStudentWithoutAccessGetsNothing() {
    when(enablementPort.isEnabled(COURSE)).thenReturn(false);
    var controller = new NotebookPdfController(access, pdfs);

    assertThatThrownBy(() -> controller.download(COURSE, UUID.randomUUID())).isInstanceOf(RuntimeException.class);
  }
}
