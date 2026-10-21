package ar.edu.utn.frc.tup.piv.llm.application.calibration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.LlmErrorCode;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.exception.ResourceNotFoundException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.in.SkillManagementUseCase;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationAuditPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationDraftPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationDraftPort.ResourceSelection;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationLimitPolicyPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.GatewayBudgetPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCapabilityPort;
import ar.edu.utn.frc.tup.piv.llm.application.skill.SkillManagementService;
import ar.edu.utn.frc.tup.piv.llm.domain.calibration.CalibrationDraft;
import ar.edu.utn.frc.tup.piv.llm.domain.calibration.CalibrationDraft.DraftIdentity;
import ar.edu.utn.frc.tup.piv.llm.domain.calibration.CalibrationDraft.DraftProgress;
import ar.edu.utn.frc.tup.piv.llm.domain.calibration.CalibrationDraft.DraftScope;
import ar.edu.utn.frc.tup.piv.llm.domain.calibration.CalibrationDraft.DraftTimestamps;
import ar.edu.utn.frc.tup.piv.llm.domain.calibration.CalibrationDraft.TargetType;
import ar.edu.utn.frc.tup.piv.llm.domain.calibration.CalibrationDraftState;
import ar.edu.utn.frc.tup.piv.llm.domain.gateway.BudgetReservation;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

class CalibrationBudgetServiceTest {

  private CalibrationDraftPort drafts;
  private CalibrationLimitPolicyPort limits;
  private ProviderCapabilityPort capabilities;
  private GatewayBudgetPort gatewayBudget;
  private CalibrationAuditPort audit;
  private SkillManagementUseCase skills;
  private Clock clock;

  private CalibrationBudgetService service;

  private final UUID courseId = UUID.randomUUID();
  private final UUID draftId = UUID.randomUUID();
  private final UUID deploymentId = UUID.randomUUID();
  private final UUID runId = UUID.randomUUID();
  private final UUID actorUserId = UUID.randomUUID();
  private final CallerIdentity actor = new CallerIdentity("gateway", actorUserId, "req-1", "trace-1");
  private final Instant fixedNow = Instant.parse("2026-10-08T00:00:00Z");

  @BeforeEach
  void setUp() {
    drafts = mock(CalibrationDraftPort.class);
    limits = mock(CalibrationLimitPolicyPort.class);
    capabilities = mock(ProviderCapabilityPort.class);
    gatewayBudget = mock(GatewayBudgetPort.class);
    audit = mock(CalibrationAuditPort.class);
    skills = mock(SkillManagementUseCase.class);
    clock = Clock.fixed(fixedNow, ZoneId.of("UTC"));

    service = new CalibrationBudgetService(
        drafts, limits, capabilities, gatewayBudget, audit, skills);
  }

  private CalibrationDraft createDraft() {
    return new CalibrationDraft(
        new DraftIdentity(draftId, new DraftScope(courseId, null), TargetType.COURSE, actorUserId),
        new DraftProgress(0, CalibrationDraftState.DRAFT, "{}"),
        new DraftTimestamps(fixedNow, fixedNow, null));
  }

  private ProviderCapabilityPort.CapabilitySnapshot createCapability(long contextTokens) {
    return new ProviderCapabilityPort.CapabilitySnapshot(
        deploymentId, "1.0",
        new ProviderCapabilityPort.ContextWindow(contextTokens, "cl100k"),
        new ProviderCapabilityPort.Attestation("v1", "sig"),
        fixedNow);
  }

  private CalibrationLimitPolicyPort.LimitPolicy createPolicy(
      Integer maxSkills, Long maxBytes, Long maxTokens, Integer maxReq, Integer windowSec) {
    return new CalibrationLimitPolicyPort.LimitPolicy(
        UUID.randomUUID(), courseId,
        new CalibrationLimitPolicyPort.Limits(maxSkills, maxBytes, maxTokens, maxReq, windowSec),
        fixedNow, null);
  }

  @Test
  void effectiveContextLimit_providerOnly_whenNoInstitutionalLimit() {
    when(drafts.findById(draftId)).thenReturn(Optional.of(createDraft()));
    when(capabilities.findByDeployment(deploymentId)).thenReturn(Optional.of(createCapability(8192)));
    when(limits.findEffective(eq(courseId), any())).thenReturn(Optional.empty());

    long limit = service.effectiveContextLimit(draftId, deploymentId);

    assertThat(limit).isEqualTo(8192);
  }

  @Test
  void effectiveContextLimit_minimumOfProviderAndInstitutional() {
    when(drafts.findById(draftId)).thenReturn(Optional.of(createDraft()));
    when(capabilities.findByDeployment(deploymentId)).thenReturn(Optional.of(createCapability(8192)));
    when(limits.findEffective(eq(courseId), any()))
        .thenReturn(Optional.of(createPolicy(5, 5000L, 4096L, 10, 60)));

    long limit = service.effectiveContextLimit(draftId, deploymentId);

    assertThat(limit).isEqualTo(4096);
  }

  @Test
  void effectiveContextLimit_ignoresNonPositiveInstitutionalCap() {
    when(drafts.findById(draftId)).thenReturn(Optional.of(createDraft()));
    when(capabilities.findByDeployment(deploymentId)).thenReturn(Optional.of(createCapability(8192)));
    when(limits.findEffective(eq(courseId), any()))
        .thenReturn(Optional.of(createPolicy(5, 5000L, 0L, 10, 60)));

    assertThat(service.effectiveContextLimit(draftId, deploymentId)).isEqualTo(8192);
  }

  @Test
  void effectiveContextLimit_metadataAbsent_throws503() {
    when(drafts.findById(draftId)).thenReturn(Optional.of(createDraft()));
    when(capabilities.findByDeployment(deploymentId)).thenReturn(Optional.empty());

    assertThatThrownBy(() -> service.effectiveContextLimit(draftId, deploymentId))
        .isInstanceOf(CodedException.class)
        .satisfies(ex -> {
          CodedException rse = (CodedException) ex;
          assertThat(LlmErrorCode.statusOf(rse)).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
          assertThat(rse.getMessage()).isEqualTo("PROVIDER_LIMITS_UNAVAILABLE");
          assertThat(rse.code()).isEqualTo("CALIBRATION_DEPENDENCY_FAILURE");
          assertThat(rse.params()).containsEntry("dependency", "gateway");
        });
  }

  @Test
  void estimate_withinLimit_returnsEstimate() {
    when(drafts.findById(draftId)).thenReturn(Optional.of(createDraft()));
    when(capabilities.findByDeployment(deploymentId)).thenReturn(Optional.of(createCapability(8192)));
    when(limits.findEffective(eq(courseId), any())).thenReturn(Optional.empty());

    var estimate = service.estimate(draftId, deploymentId, 5000);

    assertThat(estimate.estimatedTokens()).isEqualTo(5000);
    assertThat(estimate.effectiveLimit()).isEqualTo(8192);
  }

  @Test
  void estimate_exceedsLimit_throws413PayloadTooLarge() {
    when(drafts.findById(draftId)).thenReturn(Optional.of(createDraft()));
    when(capabilities.findByDeployment(deploymentId)).thenReturn(Optional.of(createCapability(8192)));
    when(limits.findEffective(eq(courseId), any())).thenReturn(Optional.empty());

    assertThatThrownBy(() -> service.estimate(draftId, deploymentId, 9000))
        .isInstanceOf(CodedException.class)
        .satisfies(ex -> {
          CodedException rse = (CodedException) ex;
          assertThat(LlmErrorCode.statusOf(rse)).isEqualTo(HttpStatus.PAYLOAD_TOO_LARGE);
          assertThat(rse.getMessage()).isEqualTo("Calibration context budget exceeded");
          assertThat(rse.code()).isEqualTo("CALIBRATION_BUDGET_EXCEEDED");
          assertThat(rse.params()).containsEntry("limitTokens", 8192L);
        });
  }

  @Test
  void estimate_negativeTokens_areRejected() {
    assertThatThrownBy(() -> service.estimate(draftId, deploymentId, -1))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessage("Estimated tokens must be non-negative");
  }

  @Test
  void requireProviderCapabilities_requiresCurrentDeploymentMetadata() {
    when(drafts.findById(draftId)).thenReturn(Optional.of(createDraft()));
    when(capabilities.findByDeployment(deploymentId)).thenReturn(Optional.empty());

    assertThatThrownBy(() -> service.requireProviderCapabilities(draftId, deploymentId))
        .isInstanceOf(CodedException.class)
        .satisfies(ex -> assertThat(LlmErrorCode.statusOf((CodedException) ex))
            .isEqualTo(HttpStatus.SERVICE_UNAVAILABLE));
  }

  @Test
  void validateSkillUpload_blankMarkdown_throwsInvalid() {
    assertThatThrownBy(() -> service.validateSkillUpload(courseId, "", List.of()))
        .isInstanceOf(SkillManagementService.SkillRequestInvalidException.class);
    assertThatThrownBy(() -> service.validateSkillUpload(courseId, null, List.of()))
        .isInstanceOf(SkillManagementService.SkillRequestInvalidException.class);
  }

  @Test
  void validateSkillUpload_noPolicy_succeeds() {
    when(limits.findEffective(eq(courseId), any())).thenReturn(Optional.empty());

    service.validateSkillUpload(courseId, "# Skill", List.of());
  }

  @Test
  void validateSkillUpload_skillCountExceeded_throws413() {
    when(limits.findEffective(eq(courseId), any()))
        .thenReturn(Optional.of(createPolicy(2, 5000L, 4096L, 10, 60)));

    List<UUID> existing = List.of(UUID.randomUUID(), UUID.randomUUID());

    assertThatThrownBy(() -> service.validateSkillUpload(courseId, "# Skill", existing))
        .isInstanceOf(CodedException.class)
        .satisfies(ex -> assertThat(LlmErrorCode.statusOf((CodedException) ex)).isEqualTo(HttpStatus.PAYLOAD_TOO_LARGE));
  }

  @Test
  void validateSkillUpload_skillBytesExceeded_throws413() {
    when(limits.findEffective(eq(courseId), any()))
        .thenReturn(Optional.of(createPolicy(5, 20L, 4096L, 10, 60)));

    UUID existingId = UUID.randomUUID();
    when(skills.content(existingId)).thenReturn(new SkillManagementUseCase.Result(
        existingId, UUID.randomUUID(), "k", "n", "d", 1, "1234567890", "hash",
        ar.edu.utn.frc.tup.piv.llm.domain.skill.SkillState.AVAILABLE, courseId));

    // Upload markdown is 15 bytes, plus existing 10 bytes = 25 bytes > 20 maxBytes
    String upload = "123456789012345";

    assertThatThrownBy(() -> service.validateSkillUpload(courseId, upload, List.of(existingId)))
        .isInstanceOf(CodedException.class)
        .satisfies(ex -> assertThat(LlmErrorCode.statusOf((CodedException) ex)).isEqualTo(HttpStatus.PAYLOAD_TOO_LARGE));
  }

  @Test
  void validateSkillUpload_bytePolicyRequiresSkillContentPort() {
    CalibrationBudgetService withoutSkills = new CalibrationBudgetService(
        drafts, limits, capabilities, gatewayBudget, clock);
    when(limits.findEffective(eq(courseId), any()))
        .thenReturn(Optional.of(createPolicy(5, 100L, 4096L, 10, 60)));

    assertThatThrownBy(() -> withoutSkills.validateSkillUpload(courseId, "# Upload", List.of()))
        .isInstanceOf(IllegalStateException.class)
        .hasMessage("Skill content policy lookup is unavailable");
  }

  @Test
  void reserve_success() {
    when(drafts.findById(draftId)).thenReturn(Optional.of(createDraft()));
    when(drafts.findResourceSelection(draftId)).thenReturn(Optional.of(
        new ResourceSelection(UUID.randomUUID(), UUID.randomUUID(), null, List.of())));
    when(capabilities.findByDeployment(deploymentId)).thenReturn(Optional.of(createCapability(8192)));
    when(limits.findEffective(eq(courseId), any())).thenReturn(Optional.empty());

    BudgetReservation expectedReservation = new BudgetReservation(
        UUID.randomUUID(), ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction.EVALUATOR,
        java.time.LocalDate.now(), actorUserId, runId, courseId,
        BudgetReservation.Status.HELD, 5, 2000L, 0.05, Instant.now(), Instant.now().plusSeconds(600));
    when(gatewayBudget.reserve(any())).thenReturn(expectedReservation);

    CalibrationBudgetService.ReservationCommand cmd = new CalibrationBudgetService.ReservationCommand(
        draftId, runId, deploymentId, 5, 2000L, 0.05, Instant.now().plusSeconds(600), actor);

    BudgetReservation reservation = service.reserve(cmd);

    assertThat(reservation).isSameAs(expectedReservation);
    verify(gatewayBudget).reserve(any());
  }

  @Test
  void reserve_rejectsMismatchedChallengeSelectionAsNotFound() {
    when(drafts.findById(draftId)).thenReturn(Optional.of(createDraft()));
    when(drafts.findResourceSelection(draftId)).thenReturn(Optional.of(
        new ResourceSelection(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), List.of())));

    var command = new CalibrationBudgetService.ReservationCommand(
        draftId, runId, deploymentId, 1, 10, 0.01, fixedNow.plusSeconds(30), actor);

    assertThatThrownBy(() -> service.reserve(command))
        .isInstanceOf(ResourceNotFoundException.class)
        .hasMessage("CALIBRATION_RESOURCE_NOT_FOUND");
  }

  @Test
  void reserve_rejectsInvalidCallAndLeaseProfiles() {
    when(drafts.findById(draftId)).thenReturn(Optional.of(createDraft()));
    when(drafts.findResourceSelection(draftId)).thenReturn(Optional.of(
        new ResourceSelection(UUID.randomUUID(), UUID.randomUUID(), null, List.of())));
    when(capabilities.findByDeployment(deploymentId)).thenReturn(Optional.of(createCapability(8192)));
    when(limits.findEffective(eq(courseId), any())).thenReturn(Optional.empty());

    var invalidCalls = new CalibrationBudgetService.ReservationCommand(
        draftId, runId, deploymentId, 0, 10, 0.01, fixedNow.plusSeconds(30), actor);
    assertThatThrownBy(() -> service.reserve(invalidCalls))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessage("Calibration reservation profile is invalid");

    var shortLease = new CalibrationBudgetService.ReservationCommand(
        draftId, runId, deploymentId, 1, 10, 0.01, fixedNow, actor);
    assertThatThrownBy(() -> service.reserve(shortLease))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessage("Calibration reservation lease is invalid");
  }

  @Test
  void savePolicy_adminSuccess_audited() {
    CalibrationLimitPolicyPort.LimitPolicy policy = createPolicy(5, 5000L, 4096L, 10, 60);
    when(limits.saveVersion(eq(policy), eq(actorUserId), eq("Admin reason"))).thenReturn(policy);

    CalibrationLimitPolicyPort.LimitPolicy saved = service.savePolicy(courseId, policy, "Admin reason", actor);

    assertThat(saved).isSameAs(policy);
    verify(audit).append(any());
  }

  @Test
  void savePolicy_invalidRequest_throwsIllegalArgument() {
    CalibrationLimitPolicyPort.LimitPolicy policy = createPolicy(5, 5000L, 4096L, 10, 60);

    assertThatThrownBy(() -> service.savePolicy(courseId, policy, "", actor))
        .isInstanceOfSatisfying(CodedException.class, error -> {
          assertThat(error.code()).isEqualTo("VALIDATION_ERROR");
          assertThat(LlmErrorCode.statusOf(error)).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
          assertThat(error.getMessage()).isEqualTo("Calibration policy write request is invalid");
          assertThat(error.errors()).hasSize(1);
          assertThat(error.errors().get(0))
              .containsEntry("field", "reason").containsEntry("code", "VALIDATION_REQUIRED");
        });
    assertThatThrownBy(() -> service.savePolicy(UUID.randomUUID(), policy, "reason", actor))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void findEffectivePolicy_returnsConfiguredPolicy() {
    CalibrationLimitPolicyPort.LimitPolicy policy = createPolicy(5, 5000L, 4096L, 10, 60);
    when(limits.findEffective(eq(courseId), any())).thenReturn(Optional.of(policy));

    assertThat(service.findEffectivePolicy(courseId)).containsSame(policy);
  }

  @Test
  void savePolicy_failsWhenAuditPortIsUnavailable() {
    CalibrationBudgetService withoutAudit = new CalibrationBudgetService(
        drafts, limits, capabilities, gatewayBudget, clock);
    CalibrationLimitPolicyPort.LimitPolicy policy = createPolicy(5, 5000L, 4096L, 10, 60);
    when(limits.saveVersion(eq(policy), eq(actorUserId), eq("Admin reason"))).thenReturn(policy);

    assertThatThrownBy(() -> withoutAudit.savePolicy(courseId, policy, "Admin reason", actor))
        .isInstanceOf(IllegalStateException.class)
        .hasMessage("Calibration policy audit is unavailable");
  }
}
