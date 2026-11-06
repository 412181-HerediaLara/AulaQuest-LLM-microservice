package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.p4.authz.AuthzProperties;
import ar.edu.utn.frc.tup.p4.authz.DecisionLogger;
import ar.edu.utn.frc.tup.p4.authz.LegacyAuthorization;
import ar.edu.utn.frc.tup.p4.authz.PermissionAdvisor;
import ar.edu.utn.frc.tup.p4.authz.PermissionCache;
import ar.edu.utn.frc.tup.p4.authz.PermissionDeniedException;
import ar.edu.utn.frc.tup.p4.authz.PermissionEvaluator;
import ar.edu.utn.frc.tup.p4.authz.PermissionSnapshot;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GoldenSetAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.ai.ProviderInvocationGateway;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.ai.ProviderRegistry;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ProviderCredentialRepository;
import ar.edu.utn.frc.tup.piv.llm.application.calibration.CalibrationDraftService;
import ar.edu.utn.frc.tup.piv.llm.application.service.AiCredentialFundsService;
import ar.edu.utn.frc.tup.piv.llm.application.service.PlatformGoldenSetService;
import ar.edu.utn.frc.tup.piv.llm.application.service.RubricTemplateService;
import ar.edu.utn.frc.tup.piv.llm.application.service.ProviderCredentialAdminService;
import ar.edu.utn.frc.tup.piv.llm.application.service.ProviderCredentialService;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayExecutor;
import ar.edu.utn.frc.tup.piv.llm.configuration.GatewayCallerDetails;
import ar.edu.utn.frc.tup.piv.llm.configuration.ProviderRuntimeProperties;
import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

/** Permission matrix of the backoffice calibration pages (institutional golden set and the
 * calibration target): the starter's real advisor evaluates the permission code and the real
 * guard runs after it, for human callers whose pack session carries no legacy role header. */
class CalibrationPagesPermissionMatrixTest {
  private final UUID professor = UUID.randomUUID();
  private final UUID manager = UUID.randomUUID();
  private final UUID student = UUID.randomUUID();
  private final UUID catalogReader = UUID.randomUUID();
  private final UUID templateAdmin = UUID.randomUUID();
  private final UUID calibrationAdmin = UUID.randomUUID();
  private final UUID organization = UUID.randomUUID();

  private AdminGoldenSetController goldenSets;
  private ProviderCredentialController providers;
  private RubricTemplateCatalogController templateCatalog;
  private RubricTemplateController adminTemplates;
  private AdminCalibrationDraftController adminDrafts;

  @BeforeEach
  void setUp() {
    AuthzProperties properties = new AuthzProperties();
    properties.setMode(AuthzProperties.Mode.ON);
    Map<UUID, Set<String>> held = Map.of(
        professor, Set.of("llm.rubric.read", "llm.calibrations.read", "llm.golden-set.read", "llm.golden-set.write"),
        manager, Set.of("llm.rubric.read", "llm.calibrations.read", "llm.golden-set.read"),
        student, Set.of("llm.rag.read", "llm.evaluation.read"),
        catalogReader, Set.of("llm.catalog.read"),
        templateAdmin, Set.of("llm.rubric-template.read"),
        calibrationAdmin, Set.of("llm.calibration-admin.read"));
    PermissionCache cache = new PermissionCache(
        user -> new PermissionSnapshot(user, organization, 1L, held.get(user)),
        Clock.systemUTC(), properties.getCache());
    var evaluator = new PermissionEvaluator(
        properties, cache, LegacyAuthorization.headerRoles(), new DecisionLogger());
    var advisor = new PermissionAdvisor(evaluator, properties.getHeaders());
    var authorization = new GoldenSetAuthorization();

    var service = mock(PlatformGoldenSetService.class);
    when(service.list()).thenReturn(List.of());
    goldenSets = proxy(new AdminGoldenSetController(service, authorization), advisor);

    var templates = mock(RubricTemplateService.class);
    when(templates.list()).thenReturn(List.of());
    templateCatalog = proxy(new RubricTemplateCatalogController(templates, authorization), advisor);
    adminTemplates = proxy(new RubricTemplateController(templates, authorization), advisor);

    var draftService = mock(CalibrationDraftService.class);
    when(draftService.listAdmin(anyInt(), anyInt(), anyString(), any()))
        .thenReturn(new CalibrationDraftService.AdminDraftPage(List.of(), 0, 20, 0));
    adminDrafts = proxy(new AdminCalibrationDraftController(draftService), advisor);

    var repository = mock(ProviderCredentialRepository.class);
    when(repository.calibrationTarget()).thenReturn(Optional.empty());
    providers = proxy(
        new ProviderCredentialController(
            new ProviderCredentialController.ProviderStack(
                repository,
                mock(ProviderCredentialService.class),
                mock(ProviderRegistry.class),
                mock(ProviderInvocationGateway.class),
                mock(ProviderCredentialAdminService.class)),
            new ProviderRuntimeProperties(512),
            authorization,
            mock(EvaluatorModelEvents.class),
            GatewayExecutor.disabled(),
            mock(AiCredentialFundsService.class)),
        advisor);
  }

  @AfterEach
  void clearContext() {
    RequestContextHolder.resetRequestAttributes();
    SecurityContextHolder.clearContext();
  }

  @Test
  void goldenSetReadHoldersListWithoutTheLegacyAdminRole() {
    callAs(professor);
    assertThat(goldenSets.list().items()).isEmpty();

    callAs(manager);
    assertThat(goldenSets.list().items()).isEmpty();
  }

  @Test
  void goldenSetWritesFollowTheWriteCode() {
    UUID draft = UUID.randomUUID();

    callAs(professor);
    assertThat(goldenSets.deleteDraft(draft).getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);

    callAs(manager);
    assertThatThrownBy(() -> goldenSets.deleteDraft(draft))
        .isInstanceOf(PermissionDeniedException.class);
  }

  @Test
  void aStudentCannotReachTheInstitutionalGoldenSet() {
    callAs(student);

    assertThatThrownBy(() -> goldenSets.list()).isInstanceOf(PermissionDeniedException.class);
    assertThatThrownBy(() -> goldenSets.get(UUID.randomUUID()))
        .isInstanceOf(PermissionDeniedException.class);
  }

  @Test
  void calibrationReadHoldersReadTheCalibrationTarget() {
    callAs(professor);
    assertThatCode(() -> providers.calibrationTarget()).doesNotThrowAnyException();

    callAs(manager);
    assertThat(providers.calibrationTarget().getStatusCode()).isEqualTo(HttpStatus.OK);
  }

  @Test
  void theCalibrationTargetIsClosedToCallersWithoutTheCalibrationCode() {
    callAs(student);
    assertThatThrownBy(() -> providers.calibrationTarget())
        .isInstanceOf(PermissionDeniedException.class);

    callAs(catalogReader);
    assertThatThrownBy(() -> providers.calibrationTarget())
        .isInstanceOf(PermissionDeniedException.class);
  }

  @Test
  void catalogReadHoldersListTheEvaluatorModelsAndReadTheActiveOne() {
    callAs(catalogReader);
    assertThat(providers.deployments().items()).isEmpty();
    assertThat(providers.active().getStatusCode()).isEqualTo(HttpStatus.OK);
  }

  @Test
  void theEvaluatorModelListIsClosedToCallersWithoutTheCatalogCode() {
    for (UUID caller : List.of(student, professor, manager)) {
      callAs(caller);
      assertThatThrownBy(() -> providers.deployments()).isInstanceOf(PermissionDeniedException.class);
      assertThatThrownBy(() -> providers.active()).isInstanceOf(PermissionDeniedException.class);
    }
  }

  @Test
  void theTemplateAdministratorReadsTheAdminTemplatesWithoutTheLegacyAdminRole() {
    callAs(templateAdmin);
    assertThat(adminTemplates.list().items()).isEmpty();
  }

  @Test
  void rubricReadHoldersCannotReadTheAdminTemplates() {
    for (UUID caller : List.of(professor, manager, student)) {
      callAs(caller);
      assertThatThrownBy(() -> adminTemplates.list()).isInstanceOf(PermissionDeniedException.class);
    }
  }

  @Test
  void theCalibrationAdministratorListsTheDraftsAndTeachersCannot() {
    callAs(calibrationAdmin);
    assertThat(adminDrafts.listDrafts("audit reason", 0, 20, "req-1", null).items()).isEmpty();

    for (UUID caller : List.of(professor, manager, student)) {
      callAs(caller);
      assertThatThrownBy(() -> adminDrafts.listDrafts("audit reason", 0, 20, "req-1", null))
          .isInstanceOf(PermissionDeniedException.class);
    }
  }

  @Test
  void rubricReadHoldersListTheTemplateCatalogWithoutTheLegacyTeacherRole() {
    callAs(professor);
    assertThat(templateCatalog.list().items()).isEmpty();

    callAs(manager);
    assertThat(templateCatalog.list().items()).isEmpty();
  }

  @Test
  void theTemplateCatalogIsClosedToCallersWithoutTheRubricCode() {
    callAs(catalogReader);
    assertThatThrownBy(() -> templateCatalog.list()).isInstanceOf(PermissionDeniedException.class);
  }

  /** Mirrors the gateway headers and the security context the identity filter leaves, with no
   * {@code X-User-Roles}: the session was authorized by its permission pack. */
  private void callAs(UUID user) {
    var request = new MockHttpServletRequest();
    request.addHeader("X-User-Id", user.toString());
    request.addHeader("X-Principal-Type", "user");
    request.addHeader("X-Request-Id", "req-1");
    request.addHeader("X-Organization-Id", organization.toString());
    RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
    var token = UsernamePasswordAuthenticationToken.authenticated(user.toString(), null, List.of());
    token.setDetails(new GatewayCallerDetails(user.toString(), "req-1", null, Set.of()));
    SecurityContextHolder.getContext().setAuthentication(token);
  }

  @SuppressWarnings("unchecked")
  private static <T> T proxy(T target, PermissionAdvisor advisor) {
    var factory = new ProxyFactory(target);
    factory.setProxyTargetClass(true);
    factory.addAdvisor(advisor);
    return (T) factory.getProxy();
  }
}
