package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.AuditRepository;
import ar.edu.utn.frc.tup.piv.llm.application.calibration.CalibrationBudgetService;
import ar.edu.utn.frc.tup.piv.llm.application.calibration.CalibrationDraftService;
import ar.edu.utn.frc.tup.piv.llm.application.calibration.CalibrationDraftService.DraftSkillUploadCommand;
import ar.edu.utn.frc.tup.piv.llm.application.calibration.CalibrationResourceAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.in.SkillManagementUseCase;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationDraftPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationDraftPort.ResourceSelection;
import ar.edu.utn.frc.tup.piv.llm.domain.calibration.CalibrationDraft;
import ar.edu.utn.frc.tup.piv.llm.domain.calibration.CalibrationDraft.DraftIdentity;
import ar.edu.utn.frc.tup.piv.llm.domain.calibration.CalibrationDraft.DraftProgress;
import ar.edu.utn.frc.tup.piv.llm.domain.calibration.CalibrationDraft.DraftScope;
import ar.edu.utn.frc.tup.piv.llm.domain.calibration.CalibrationDraft.DraftTimestamps;
import ar.edu.utn.frc.tup.piv.llm.domain.calibration.CalibrationDraft.TargetType;
import ar.edu.utn.frc.tup.piv.llm.domain.calibration.CalibrationDraftState;
import ar.edu.utn.frc.tup.piv.llm.domain.skill.SkillState;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Exercises the transactional use case through the Spring-created service proxy. */
class CalibrationDraftServiceProxyIT extends AbstractIntegrationIT {

  @Autowired
  private CalibrationDraftService service;

  @MockBean
  private CalibrationResourceAuthorization authorization;

  @MockBean
  private CalibrationDraftPort drafts;

  @MockBean
  private AuditRepository audit;

  @MockBean
  private SkillManagementUseCase skills;

  @MockBean
  private CalibrationBudgetService budget;

  @Test
  void uploadSkillRunsInsideTheSpringTransactionProxy() {
    UUID courseId = UUID.randomUUID();
    UUID draftId = UUID.randomUUID();
    UUID ownerId = UUID.randomUUID();
    UUID versionId = UUID.randomUUID();
    CallerIdentity actor = new CallerIdentity("gateway", ownerId, "request", "trace");
    CalibrationDraft draft = draft(courseId, draftId, ownerId, 1);
    assertThat(org.springframework.aop.support.AopUtils.isAopProxy(service)).isTrue();

    doAnswer(invocation -> {
      assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isTrue();
      return draft;
    }).when(authorization).requireDraftMutation(courseId, draftId, actor);
    when(drafts.findResourceSelection(draftId)).thenReturn(Optional.empty());
    when(skills.create(any())).thenAnswer(invocation -> {
      assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isTrue();
      return new SkillManagementUseCase.Result(versionId, UUID.randomUUID(), "skill", "Skill",
          "description", 1, "# safe", "a".repeat(64), SkillState.AVAILABLE, courseId, false);
    });
    when(drafts.update(eq(draftId), eq(1L), eq("{}"), any(ResourceSelection.class)))
        .thenReturn(draft(courseId, draftId, ownerId, 2));

    var result = service.uploadSkill(new DraftSkillUploadCommand(courseId, draftId, 1,
        "skill", "Skill", "description", "# safe", actor));

    assertThat(result.skillVersionId()).isEqualTo(versionId);
    assertThat(result.revision()).isEqualTo(2);
  }

  private static CalibrationDraft draft(UUID courseId, UUID draftId, UUID ownerId, long revision) {
    Instant now = Instant.now();
    return new CalibrationDraft(new DraftIdentity(draftId, new DraftScope(courseId, null),
        TargetType.COURSE, ownerId), new DraftProgress(revision, CalibrationDraftState.DRAFT, "{}"),
        new DraftTimestamps(now, now, null));
  }
}
