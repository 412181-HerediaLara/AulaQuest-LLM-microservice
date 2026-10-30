package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.p4.authz.PermissionDeniedException;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.evaluation.AppealRequest;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.AppealAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.DelegatedLearnerPermission;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.model.EvaluationAppeal;
import ar.edu.utn.frc.tup.piv.llm.application.model.PublishedEvaluationOwner;
import ar.edu.utn.frc.tup.piv.llm.application.service.EvaluationAppealService;
import ar.edu.utn.frc.tup.piv.llm.application.service.LearnerEvaluationQueryService;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

class EvaluationAppealControllerTest {
  private final EvaluationAppealService appeals = mock(EvaluationAppealService.class);
  private final AppealAuthorization authorization = mock(AppealAuthorization.class);
  private final LearnerEvaluationQueryService evaluations = mock(LearnerEvaluationQueryService.class);
  private final DelegatedLearnerPermission learnerPermission = mock(DelegatedLearnerPermission.class);
  private final EvaluationAppealController controller =
      new EvaluationAppealController(appeals, authorization, evaluations, learnerPermission);
  private final UUID attemptId = UUID.randomUUID();
  private final UUID organization = UUID.randomUUID();

  @Test
  void theDelegatedLearnerAppealsAndGetsAnOpenAppeal() {
    UUID learner = UUID.randomUUID();
    var caller = new CallerIdentity("practice-service", learner, "r", "t");
    when(authorization.require()).thenReturn(caller);
    when(evaluations.ownerFor(attemptId, learner))
        .thenReturn(Optional.of(new PublishedEvaluationOwner(learner, organization)));
    var appeal = new EvaluationAppeal(
        UUID.randomUUID(), UUID.randomUUID(),
        new EvaluationAppeal.Owner(attemptId, UUID.randomUUID(), learner), "no coincide", Instant.now());
    when(appeals.submit(attemptId, learner, "no coincide")).thenReturn(appeal);

    var response = controller.appeal(attemptId, new AppealRequest("no coincide"));

    verify(learnerPermission).require(caller, organization, "llm.evaluation.appeal");
    assertThat(response.appealId()).isEqualTo(appeal.id());
    assertThat(response.attemptId()).isEqualTo(attemptId);
    assertThat(response.status()).isEqualTo("OPEN");
    assertThat(response.learnerId()).isNull();
  }

  @Test
  void aMissingOrForeignEvaluationIs404AndNothingIsAppealed() {
    UUID learner = UUID.randomUUID();
    when(authorization.require()).thenReturn(new CallerIdentity("practice-service", learner, "r", "t"));
    when(evaluations.ownerFor(attemptId, learner)).thenReturn(Optional.empty());

    assertThatThrownBy(() -> controller.appeal(attemptId, new AppealRequest("x")))
        .isInstanceOfSatisfying(CodedException.class, e -> {
          assertThat(LlmErrorCode.statusOf(e)).isEqualTo(HttpStatus.NOT_FOUND);
          assertThat(e.getMessage()).isEqualTo(EvaluationAppealService.NOT_FOUND);
          assertThat(e.code()).isEqualTo("LLM_EVALUATION_NOT_FOUND");
        });
    verifyNoInteractions(learnerPermission, appeals);
  }

  @Test
  void aLearnerWithoutThePermissionInTheRowOrganizationCannotAppeal() {
    UUID learner = UUID.randomUUID();
    var caller = new CallerIdentity("practice-service", learner, "r", "t");
    when(authorization.require()).thenReturn(caller);
    when(evaluations.ownerFor(attemptId, learner))
        .thenReturn(Optional.of(new PublishedEvaluationOwner(learner, null)));
    doThrow(new PermissionDeniedException())
        .when(learnerPermission).require(caller, null, "llm.evaluation.appeal");

    assertThatThrownBy(() -> controller.appeal(attemptId, new AppealRequest("x")))
        .isInstanceOf(PermissionDeniedException.class);
    verifyNoInteractions(appeals);
  }

  @Test
  void withoutADelegatedLearnerItIsUnauthorizedAndTheServiceIsNotCalled() {
    when(authorization.require()).thenReturn(new CallerIdentity("practice-service", null, "r", "t"));

    assertThatThrownBy(() -> controller.appeal(attemptId, new AppealRequest("x")))
        .isInstanceOfSatisfying(CodedException.class,
            e -> {
              assertThat(LlmErrorCode.statusOf(e)).isEqualTo(HttpStatus.UNAUTHORIZED);
              assertThat(e.code()).isEqualTo("LLM_DELEGATED_IDENTITY_INVALID");
            });
    verifyNoInteractions(appeals, learnerPermission);
  }
}
