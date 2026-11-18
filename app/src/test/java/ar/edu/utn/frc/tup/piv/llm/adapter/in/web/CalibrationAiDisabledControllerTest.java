package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.CalibrationVerificationDtos;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.CalibrationStatusAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.CalibrationVerificationAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.CourseAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GoldenSetAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ProviderCredentialRepository;
import ar.edu.utn.frc.tup.piv.llm.application.calibration.CalibrationDraftService;
import ar.edu.utn.frc.tup.piv.llm.application.calibration.CalibrationResourceAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.service.CalibrationRunService;
import ar.edu.utn.frc.tup.piv.llm.application.service.CalibrationVerificationIdempotency;
import ar.edu.utn.frc.tup.piv.llm.application.service.CalibrationVerificationQueryService;
import ar.edu.utn.frc.tup.piv.llm.application.service.ChallengeSubcalibrationService;
import ar.edu.utn.frc.tup.piv.llm.application.service.CourseAiGuard;
import ar.edu.utn.frc.tup.piv.llm.application.service.CourseEvaluatorCalibrationService;
import ar.edu.utn.frc.tup.piv.llm.application.service.HistoricalCalibrationActivationService;
import ar.edu.utn.frc.tup.piv.llm.application.service.ManualVerificationRequestService;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CalibrationPermission;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CourseAiDisabledException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CourseAiMode;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/**
 * AC-13: Verificación de rechazo con 409 AI_DISABLED en los 4 POST de calibración
 * para cursos sin IA (NO_AI y UNKNOWN), cualquiera sea el estado de calibración.
 */
class CalibrationAiDisabledControllerTest {

  private static final UUID COURSE_ID = UUID.fromString("0776184b-0000-0000-0000-000000000001");
  private static final UUID DRAFT_ID = UUID.randomUUID();
  private static final UUID CHALLENGE_ID = UUID.randomUUID();
  private static final UUID KEY = UUID.randomUUID();

  // --- 1. CalibrationRunController.create ---

  @ParameterizedTest
  @EnumSource(value = CourseAiMode.class, names = {"NO_AI", "UNKNOWN"})
  @DisplayName("CalibrationRunController.create lanza CourseAiDisabledException si curso no tiene IA")
  void calibrationRunControllerLanzaSiCursoSinIa(CourseAiMode mode) {
    CourseAiGuard guard = new CourseAiGuard(id -> mode);
    var controller = new CalibrationRunController(
        mock(CalibrationRunService.class),
        mock(GoldenSetAuthorization.class),
        mock(CourseAuthorization.class),
        mock(ProviderCredentialRepository.class),
        mock(CalibrationResourceAuthorization.class),
        mock(CourseEvaluatorCalibrationService.class),
        mock(CalibrationStatusAuthorization.class));
    controller.setCourseAiGuard(guard);

    assertThatThrownBy(() -> controller.create(
        COURSE_ID,
        new CalibrationRunController.Request(UUID.randomUUID(), UUID.randomUUID()),
        KEY))
        .isInstanceOf(CourseAiDisabledException.class)
        .satisfies(ex -> {
          CourseAiDisabledException e = (CourseAiDisabledException) ex;
          assertThat(e.courseCohortId()).isEqualTo(COURSE_ID);
          assertThat(e.domain()).isEqualTo(AiCallDomain.PLATFORM);
        });
  }

  private static MockHttpServletRequest headers() {
    MockHttpServletRequest headers = new MockHttpServletRequest();
    headers.addHeader("Idempotency-Key", KEY.toString());
    headers.addHeader("X-Request-Id", "req-1");
    return headers;
  }
  @Test
  @DisplayName("CalibrationRunController.create no lanza si curso tiene AI_ENABLED")
  void calibrationRunControllerPermiteConAiEnabled() {
    CourseAiGuard guard = new CourseAiGuard(
        id -> CourseAiMode.AI_ENABLED, id -> CalibrationPermission.ALLOWED);
    var auth = mock(GoldenSetAuthorization.class);
    when(auth.requirePermittedUserOrService())
        .thenReturn(new CallerIdentity("workbench", UUID.randomUUID(), null, null));
    var deployments = mock(ProviderCredentialRepository.class);
    when(deployments.calibrationTarget()).thenReturn(Optional.empty());

    var controller = new CalibrationRunController(
        mock(CalibrationRunService.class),
        auth,
        mock(CourseAuthorization.class),
        deployments,
        mock(CalibrationResourceAuthorization.class),
        mock(CourseEvaluatorCalibrationService.class),
        mock(CalibrationStatusAuthorization.class));
    controller.setCourseAiGuard(guard);

    // No lanza CourseAiDisabledException (avanza hasta la validación de modelo)
    assertThatThrownBy(() -> controller.create(
        COURSE_ID,
        new CalibrationRunController.Request(UUID.randomUUID(), UUID.randomUUID()),
        KEY))
        .isNotInstanceOf(CourseAiDisabledException.class);
  }

  @Test
  @DisplayName("CalibrationRunController invoca courseAuthorization cuando IA está habilitada")
  void calibrationRunControllerInvocaCourseAuthorizationConAiEnabled() {
    CourseAiGuard guard = new CourseAiGuard(
        id -> CourseAiMode.AI_ENABLED, id -> CalibrationPermission.ALLOWED);
    var auth = mock(GoldenSetAuthorization.class);
    CallerIdentity actor = new CallerIdentity("workbench", UUID.randomUUID(), null, null);
    when(auth.requirePermittedUserOrService()).thenReturn(actor);

    var courseAuth = mock(CourseAuthorization.class);
    var deployments = mock(ProviderCredentialRepository.class);
    when(deployments.calibrationTarget()).thenReturn(Optional.empty());

    var controller = new CalibrationRunController(
        mock(CalibrationRunService.class),
        auth,
        courseAuth,
        deployments,
        null,
        mock(CourseEvaluatorCalibrationService.class),
        mock(CalibrationStatusAuthorization.class));
    controller.setCourseAiGuard(guard);

    assertThatThrownBy(() -> controller.create(
        COURSE_ID,
        new CalibrationRunController.Request(UUID.randomUUID(), UUID.randomUUID()),
        KEY))
        .isNotInstanceOf(CourseAiDisabledException.class);

    org.mockito.Mockito.verify(courseAuth).requireCourseMutation(COURSE_ID, actor);
  }

  // --- 2. CalibrationVerificationController.triggerManualVerification ---

  @ParameterizedTest
  @EnumSource(value = CourseAiMode.class, names = {"NO_AI", "UNKNOWN"})
  @DisplayName("CalibrationVerificationController.triggerManualVerification lanza CourseAiDisabledException si curso no tiene IA")
  void calibrationVerificationControllerLanzaSiCursoSinIa(CourseAiMode mode) {
    CourseAiGuard guard = new CourseAiGuard(id -> mode);
    var controller = new CalibrationVerificationController(
        mock(ManualVerificationRequestService.class),
        mock(HistoricalCalibrationActivationService.class),
        mock(CalibrationVerificationQueryService.class),
        mock(CalibrationVerificationAuthorization.class),
        mock(CalibrationVerificationIdempotency.class),
        guard);

    var body = new CalibrationVerificationDtos.TriggerManualVerificationRequest(
        "Razón de calibración de prueba");

    assertThatThrownBy(() -> controller.triggerManualVerification(
        COURSE_ID, body, KEY, "req-1", null))
        .isInstanceOf(CourseAiDisabledException.class)
        .satisfies(ex -> {
          CourseAiDisabledException e = (CourseAiDisabledException) ex;
          assertThat(e.courseCohortId()).isEqualTo(COURSE_ID);
          assertThat(e.domain()).isEqualTo(AiCallDomain.PLATFORM);
        });
  }

  @Test
  @DisplayName("CalibrationVerificationController.triggerManualVerification no lanza CourseAiDisabledException si curso tiene AI_ENABLED")
  void calibrationVerificationControllerPermiteConAiEnabled() {
    CourseAiGuard guard = new CourseAiGuard(
        id -> CourseAiMode.AI_ENABLED, id -> CalibrationPermission.ALLOWED);
    var identity = mock(CalibrationVerificationAuthorization.class);
    when(identity.requireCourseMutation(COURSE_ID))
        .thenReturn(new CallerIdentity("workbench", UUID.randomUUID(), null, null));
    var idempotency = mock(CalibrationVerificationIdempotency.class);
    when(idempotency.replay(any(), any(), any(), any())).thenReturn(Optional.empty());

    var controller = new CalibrationVerificationController(
        mock(ManualVerificationRequestService.class),
        mock(HistoricalCalibrationActivationService.class),
        mock(CalibrationVerificationQueryService.class),
        identity,
        idempotency,
        guard);

    var body = new CalibrationVerificationDtos.TriggerManualVerificationRequest(
        "Razón de calibración de prueba");

    // No lanza CourseAiDisabledException
    assertThatThrownBy(() -> controller.triggerManualVerification(
        COURSE_ID, body, KEY, "req-1", null))
        .isNotInstanceOf(CourseAiDisabledException.class);
  }

  // --- 3. ChallengeSubcalibrationController.run ---

  @ParameterizedTest
  @EnumSource(value = CourseAiMode.class, names = {"NO_AI", "UNKNOWN"})
  @DisplayName("ChallengeSubcalibrationController.run lanza CourseAiDisabledException si curso no tiene IA")
  void challengeSubcalibrationControllerLanzaSiCursoSinIa(CourseAiMode mode) {
    CourseAiGuard guard = new CourseAiGuard(id -> mode);
    var controller = new ChallengeSubcalibrationController(
        mock(ChallengeSubcalibrationService.class),
        mock(GoldenSetAuthorization.class),
        mock(CourseAuthorization.class),
        guard);

    assertThatThrownBy(() -> controller.run(COURSE_ID, CHALLENGE_ID, KEY))
        .isInstanceOf(CourseAiDisabledException.class)
        .satisfies(ex -> {
          CourseAiDisabledException e = (CourseAiDisabledException) ex;
          assertThat(e.courseCohortId()).isEqualTo(COURSE_ID);
          assertThat(e.domain()).isEqualTo(AiCallDomain.PLATFORM);
        });
  }

  @Test
  @DisplayName("ChallengeSubcalibrationController.run no lanza CourseAiDisabledException si curso tiene AI_ENABLED")
  void challengeSubcalibrationControllerPermiteConAiEnabled() {
    CourseAiGuard guard = new CourseAiGuard(
        id -> CourseAiMode.AI_ENABLED, id -> CalibrationPermission.ALLOWED);
    var identity = mock(GoldenSetAuthorization.class);
    when(identity.requirePermittedUser())
        .thenReturn(new CallerIdentity("workbench", UUID.randomUUID(), null, null));

    var controller = new ChallengeSubcalibrationController(
        mock(ChallengeSubcalibrationService.class),
        identity,
        mock(CourseAuthorization.class),
        guard);

    // No lanza CourseAiDisabledException
    assertThatThrownBy(() -> controller.run(COURSE_ID, CHALLENGE_ID, KEY))
        .isNotInstanceOf(CourseAiDisabledException.class);
  }

  // --- 4. CalibrationDraftController.startRun ---

  @ParameterizedTest
  @EnumSource(value = CourseAiMode.class, names = {"NO_AI", "UNKNOWN"})
  @DisplayName("CalibrationDraftController.startRun lanza CourseAiDisabledException si curso no tiene IA")
  void calibrationDraftControllerLanzaSiCursoSinIa(CourseAiMode mode) {
    CourseAiGuard guard = new CourseAiGuard(id -> mode);
    var controller = new CalibrationDraftController(
        mock(CalibrationDraftService.class),
        teacher(),
        mock(CalibrationResourceAuthorization.class),
        guard);

    assertThatThrownBy(() -> controller.startRun(COURSE_ID, DRAFT_ID, headers()))
        .isInstanceOf(CourseAiDisabledException.class)
        .satisfies(ex -> {
          CourseAiDisabledException e = (CourseAiDisabledException) ex;
          assertThat(e.courseCohortId()).isEqualTo(COURSE_ID);
          assertThat(e.domain()).isEqualTo(AiCallDomain.PLATFORM);
        });
  }

  @Test
  @DisplayName("CalibrationDraftController.startRun no lanza CourseAiDisabledException si curso tiene AI_ENABLED")
  void calibrationDraftControllerPermiteConAiEnabled() {
    CourseAiGuard guard = new CourseAiGuard(
        id -> CourseAiMode.AI_ENABLED, id -> CalibrationPermission.ALLOWED);
    var identity = mock(GoldenSetAuthorization.class);
    when(identity.requirePermittedUser())
        .thenReturn(new CallerIdentity("workbench", UUID.randomUUID(), null, null));

    var controller = new CalibrationDraftController(
        mock(CalibrationDraftService.class),
        identity,
        mock(CalibrationResourceAuthorization.class),
        guard);

    // No lanza CourseAiDisabledException
    assertThatThrownBy(() -> controller.startRun(COURSE_ID, DRAFT_ID, headers()))
        .isNotInstanceOf(CourseAiDisabledException.class);
  }

  /** El borrador autoriza al docente antes de consultar el modo de IA. */
  private static GoldenSetAuthorization teacher() {
    var identity = mock(GoldenSetAuthorization.class);
    when(identity.requirePermittedUser())
        .thenReturn(new CallerIdentity("workbench", UUID.randomUUID(), null, null));
    return identity;
  }

  // --- 4b. Cohorte sin IA con pedido vigente (PENDING + ai_requested_at) ---

  /** Cohorte con ai_enabled=false a la que Cursos le registró el pedido de IA. */
  private static CourseAiGuard pendingRequestGuard() {
    return new CourseAiGuard(id -> CourseAiMode.NO_AI, id -> CalibrationPermission.ALLOWED);
  }

  @Test
  @DisplayName("CalibrationVerificationController acepta una cohorte con pedido de IA vigente")
  void calibrationVerificationControllerPermiteConPedidoDeIa() {
    var identity = mock(CalibrationVerificationAuthorization.class);
    when(identity.requireCourseMutation(COURSE_ID))
        .thenReturn(new CallerIdentity("workbench", UUID.randomUUID(), null, null));
    var idempotency = mock(CalibrationVerificationIdempotency.class);
    when(idempotency.replay(any(), any(), any(), any())).thenReturn(Optional.empty());
    var controller = new CalibrationVerificationController(
        mock(ManualVerificationRequestService.class),
        mock(HistoricalCalibrationActivationService.class),
        mock(CalibrationVerificationQueryService.class),
        identity,
        idempotency,
        pendingRequestGuard());

    var body = new CalibrationVerificationDtos.TriggerManualVerificationRequest(
        "Razón de calibración de prueba");

    assertThatThrownBy(() -> controller.triggerManualVerification(
        COURSE_ID, body, KEY, "req-1", null))
        .isNotInstanceOf(CourseAiDisabledException.class);
  }

  @Test
  @DisplayName("ChallengeSubcalibrationController acepta una cohorte con pedido de IA vigente")
  void challengeSubcalibrationControllerPermiteConPedidoDeIa() {
    var identity = mock(GoldenSetAuthorization.class);
    when(identity.requirePermittedUser())
        .thenReturn(new CallerIdentity("workbench", UUID.randomUUID(), null, null));
    var controller = new ChallengeSubcalibrationController(
        mock(ChallengeSubcalibrationService.class),
        identity,
        mock(CourseAuthorization.class),
        pendingRequestGuard());

    assertThatThrownBy(() -> controller.run(COURSE_ID, CHALLENGE_ID, KEY))
        .isNotInstanceOf(CourseAiDisabledException.class);
  }

  @Test
  @DisplayName("CalibrationDraftController.startRun acepta una cohorte con pedido de IA vigente")
  void calibrationDraftControllerPermiteConPedidoDeIa() {
    var identity = mock(GoldenSetAuthorization.class);
    when(identity.requirePermittedUser())
        .thenReturn(new CallerIdentity("workbench", UUID.randomUUID(), null, null));
    var controller = new CalibrationDraftController(
        mock(CalibrationDraftService.class),
        identity,
        mock(CalibrationResourceAuthorization.class),
        pendingRequestGuard());

    assertThatThrownBy(() -> controller.startRun(COURSE_ID, DRAFT_ID, headers()))
        .isNotInstanceOf(CourseAiDisabledException.class);
  }

  // --- 5. MockMvc: Verifica 409 ProblemDetail en el cable HTTP ---

  @Test
  @DisplayName("POST /courses/{courseId}/calibrations responde 409 AI_DISABLED con ProblemDetail")
  void postCalibrationResponde409ProblemDetail() throws Exception {
    CourseAiGuard guard = new CourseAiGuard(id -> CourseAiMode.NO_AI);
    var controller = new CalibrationRunController(
        mock(CalibrationRunService.class),
        mock(GoldenSetAuthorization.class),
        mock(CourseAuthorization.class),
        mock(ProviderCredentialRepository.class),
        mock(CalibrationResourceAuthorization.class),
        mock(CourseEvaluatorCalibrationService.class),
        mock(CalibrationStatusAuthorization.class));
    controller.setCourseAiGuard(guard);

    MockMvc mvc = MockMvcBuilders.standaloneSetup(controller)
        .setControllerAdvice(new ApiExceptionHandler())
        .addPlaceholderValue("app.api.private-path", "/api/llm")
        .build();

    mvc.perform(post("/api/llm/courses/" + COURSE_ID + "/calibrations")
            .header("Idempotency-Key", KEY.toString())
            .header("X-Request-Id", "req-123")
            .header("traceparent", "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01")
            .contentType(MediaType.APPLICATION_JSON)
            .content("{\"rubric_version_id\":\"" + UUID.randomUUID()
                + "\",\"golden_set_version_id\":\"" + UUID.randomUUID() + "\"}"))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.status").value(409))
        .andExpect(jsonPath("$.type").value("urn:tpi:llm:problem:ai-disabled"))
        .andExpect(jsonPath("$.title").value("AI disabled"))
        .andExpect(jsonPath("$.detail").value("Este curso no usa IA."))
        .andExpect(jsonPath("$.code").value("AI_DISABLED"))
        .andExpect(jsonPath("$.error").value("ai_disabled"))
        .andExpect(jsonPath("$.course_cohort_id").value(COURSE_ID.toString()))
        .andExpect(jsonPath("$.request_id").value("req-123"))
        .andExpect(jsonPath("$.traceparent")
            .value("00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01"));
  }

  @Test
  @DisplayName("POST /courses/{courseId}/calibration-verifications responde 409 AI_DISABLED con ProblemDetail")
  void postCalibrationVerificationResponde409ProblemDetail() throws Exception {
    CourseAiGuard guard = new CourseAiGuard(id -> CourseAiMode.UNKNOWN);
    var controller = new CalibrationVerificationController(
        mock(ManualVerificationRequestService.class),
        mock(HistoricalCalibrationActivationService.class),
        mock(CalibrationVerificationQueryService.class),
        mock(CalibrationVerificationAuthorization.class),
        mock(CalibrationVerificationIdempotency.class),
        guard);

    MockMvc mvc = MockMvcBuilders.standaloneSetup(controller)
        .setControllerAdvice(new ApiExceptionHandler())
        .addPlaceholderValue("app.api.private-path", "/api/llm")
        .build();

    mvc.perform(post("/api/llm/courses/" + COURSE_ID + "/calibration-verifications")
            .header("Idempotency-Key", KEY.toString())
            .header("X-Request-Id", "req-456")
            .contentType(MediaType.APPLICATION_JSON)
            .content("{\"reason\":\"Verificación manual requerida\"}"))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.status").value(409))
        .andExpect(jsonPath("$.code").value("AI_DISABLED"))
        .andExpect(jsonPath("$.error").value("ai_disabled"))
        .andExpect(jsonPath("$.course_cohort_id").value(COURSE_ID.toString()));
  }

  @Test
  @DisplayName("POST challenge calibrations runs responde 409 AI_DISABLED con ProblemDetail")
  void postChallengeSubcalibrationResponde409ProblemDetail() throws Exception {
    CourseAiGuard guard = new CourseAiGuard(id -> CourseAiMode.NO_AI);
    var controller = new ChallengeSubcalibrationController(
        mock(ChallengeSubcalibrationService.class),
        mock(GoldenSetAuthorization.class),
        mock(CourseAuthorization.class),
        guard);

    MockMvc mvc = MockMvcBuilders.standaloneSetup(controller)
        .setControllerAdvice(new ApiExceptionHandler())
        .addPlaceholderValue("app.api.private-path", "/api/llm")
        .build();

    mvc.perform(post("/api/llm/courses/" + COURSE_ID + "/challenge-calibrations/"
            + CHALLENGE_ID + "/runs")
            .header("Idempotency-Key", KEY.toString()))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.status").value(409))
        .andExpect(jsonPath("$.code").value("AI_DISABLED"))
        .andExpect(jsonPath("$.error").value("ai_disabled"))
        .andExpect(jsonPath("$.course_cohort_id").value(COURSE_ID.toString()));
  }

  @Test
  @DisplayName("POST calibration drafts runs responde 409 AI_DISABLED con ProblemDetail")
  void postCalibrationDraftRunResponde409ProblemDetail() throws Exception {
    CourseAiGuard guard = new CourseAiGuard(id -> CourseAiMode.NO_AI);
    var controller = new CalibrationDraftController(
        mock(CalibrationDraftService.class),
        teacher(),
        mock(CalibrationResourceAuthorization.class),
        guard);

    MockMvc mvc = MockMvcBuilders.standaloneSetup(controller)
        .setControllerAdvice(new ApiExceptionHandler())
        .addPlaceholderValue("app.api.private-path", "/api/llm")
        .build();

    mvc.perform(post("/api/llm/courses/" + COURSE_ID + "/calibration-drafts/"
            + DRAFT_ID + "/runs")
            .header("Idempotency-Key", KEY.toString())
            .header("X-Request-Id", "req-789"))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.status").value(409))
        .andExpect(jsonPath("$.code").value("AI_DISABLED"))
        .andExpect(jsonPath("$.error").value("ai_disabled"))
        .andExpect(jsonPath("$.course_cohort_id").value(COURSE_ID.toString()));
  }
}
