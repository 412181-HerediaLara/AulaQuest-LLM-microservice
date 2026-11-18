package ar.edu.utn.frc.tup.piv.llm.domain.evaluation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.domain.evaluation.EvaluationDoubt.Evidence;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluation.EvaluationDoubt.Identity;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluation.EvaluationDoubt.Repetition;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluation.EvaluationDoubt.Resolution;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluation.EvaluationDoubt.Scope;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluation.EvaluationDoubt.Timing;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

class EvaluationDoubtTest {
  private static final Instant NOW = Instant.parse("2026-11-18T10:00:00Z");
  private static final Instant DUE = NOW.plusSeconds(20 * 3600);

  private static Evidence evidence() {
    return new Evidence(
        List.of(new Repetition(40, Map.of("a", 30)), new Repetition(80, Map.of("a", 85))),
        List.of("a"));
  }

  private static Scope scope() {
    return new Scope(UUID.randomUUID(), UUID.randomUUID(), null, null);
  }

  private static EvaluationDoubt open() {
    return EvaluationDoubt.underReview(
        new Identity(UUID.randomUUID(), UUID.randomUUID()), scope(), evidence(), new Timing(NOW, DUE));
  }

  @Test
  void onlyAnOpenDoubtCanBeResolvedAndTheTargetsAreTheFinalStates() {
    assertThat(EvaluationDoubtState.UNDER_REVIEW.allowedTargets())
        .containsExactlyInAnyOrder(
            EvaluationDoubtState.CONFIRMED, EvaluationDoubtState.CORRECTED,
            EvaluationDoubtState.AUTO_RELEASED);
    assertThat(EvaluationDoubtState.UNDER_REVIEW.isTerminal()).isFalse();
  }

  @ParameterizedTest
  @EnumSource(value = EvaluationDoubtState.class, names = "UNDER_REVIEW", mode = EnumSource.Mode.EXCLUDE)
  void finalStatesAreTerminalAndCannotTransition(EvaluationDoubtState state) {
    assertThat(state.isTerminal()).isTrue();
    assertThat(state.allowedTargets()).isEmpty();
    for (EvaluationDoubtState target : EvaluationDoubtState.values()) {
      assertThat(state.canTransitionTo(target)).isFalse();
    }
  }

  @Test
  void underReviewCannotGoBackToItselfNorToNotHeld() {
    assertThat(EvaluationDoubtState.UNDER_REVIEW.canTransitionTo(EvaluationDoubtState.UNDER_REVIEW))
        .isFalse();
    assertThat(EvaluationDoubtState.UNDER_REVIEW.canTransitionTo(EvaluationDoubtState.NOT_HELD))
        .isFalse();
  }

  @Test
  void aTeacherConfirmationRecordsWhoAndWhen() {
    UUID teacher = UUID.randomUUID();
    EvaluationDoubt resolved =
        open().resolve(EvaluationDoubtState.CONFIRMED, new Resolution(NOW.plusSeconds(60), teacher, null));
    assertThat(resolved.state()).isEqualTo(EvaluationDoubtState.CONFIRMED);
    assertThat(resolved.resolution().resolvedBy()).isEqualTo(teacher);
  }

  @Test
  void aCorrectionNeedsTheTeacherAndTheCorrectionId() {
    UUID teacher = UUID.randomUUID();
    UUID correction = UUID.randomUUID();
    EvaluationDoubt resolved =
        open().resolve(EvaluationDoubtState.CORRECTED, new Resolution(NOW, teacher, correction));
    assertThat(resolved.resolution().correctionId()).isEqualTo(correction);
    assertThatThrownBy(() -> open().resolve(EvaluationDoubtState.CORRECTED, new Resolution(NOW, teacher, null)))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> open().resolve(EvaluationDoubtState.CONFIRMED, new Resolution(NOW, teacher, correction)))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void anAutoReleaseHasNoTeacher() {
    EvaluationDoubt resolved =
        open().resolve(EvaluationDoubtState.AUTO_RELEASED, new Resolution(DUE, null, null));
    assertThat(resolved.state()).isEqualTo(EvaluationDoubtState.AUTO_RELEASED);
    assertThatThrownBy(() -> open().resolve(
            EvaluationDoubtState.AUTO_RELEASED, new Resolution(DUE, UUID.randomUUID(), null)))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void aResolvedDoubtRejectsAnySecondResolution() {
    EvaluationDoubt resolved =
        open().resolve(EvaluationDoubtState.AUTO_RELEASED, new Resolution(DUE, null, null));
    assertThatThrownBy(() -> resolved.resolve(
            EvaluationDoubtState.CONFIRMED, new Resolution(DUE, UUID.randomUUID(), null)))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("AUTO_RELEASED -> CONFIRMED");
  }

  @Test
  void underReviewCannotBeTheTargetOfAResolution() {
    assertThatThrownBy(() -> open().resolve(EvaluationDoubtState.UNDER_REVIEW, new Resolution(NOW, null, null)))
        .isInstanceOf(IllegalStateException.class);
  }

  @Test
  void aDoubtNotHeldIsBornResolvedWithoutActor() {
    EvaluationDoubt doubt =
        EvaluationDoubt.notHeld(new Identity(UUID.randomUUID(), UUID.randomUUID()), scope(), evidence(), NOW);
    assertThat(doubt.state()).isEqualTo(EvaluationDoubtState.NOT_HELD);
    assertThat(doubt.resolution().resolvedAt()).isEqualTo(NOW);
    assertThat(doubt.resolution().resolvedBy()).isNull();
    assertThat(doubt.isDue(NOW.plusSeconds(1))).isFalse();
  }

  @Test
  void isDueOnlyWhenOpenAndThePeriodHasElapsed() {
    EvaluationDoubt doubt = open();
    assertThat(doubt.isDue(DUE.minusSeconds(1))).isFalse();
    assertThat(doubt.isDue(DUE)).isTrue();
    assertThat(doubt.isDue(DUE.plusSeconds(1))).isTrue();
  }

  @Test
  void anOpenDoubtCannotCarryAResolutionAndAClosedOneNeedsIt() {
    Identity id = new Identity(UUID.randomUUID(), UUID.randomUUID());
    Timing timing = new Timing(NOW, DUE);
    assertThatThrownBy(() -> new EvaluationDoubt(id, scope(), evidence(), timing,
            EvaluationDoubtState.UNDER_REVIEW, new Resolution(NOW, null, null)))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new EvaluationDoubt(id, scope(), evidence(), timing,
            EvaluationDoubtState.CONFIRMED, null))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void evidenceNeedsAtLeastTwoRepetitionsAndCopiesItsLists() {
    assertThatThrownBy(() -> new Evidence(List.of(new Repetition(50, Map.of())), List.of()))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new Evidence(null, null)).isInstanceOf(IllegalArgumentException.class);
    Evidence evidence = new Evidence(evidence().repetitions(), null);
    assertThat(evidence.disagreeingDimensions()).isEmpty();
  }

  @Test
  void theRecordRequiresAllItsParts() {
    Identity id = new Identity(UUID.randomUUID(), UUID.randomUUID());
    Timing timing = new Timing(NOW, DUE);
    assertThatThrownBy(() -> EvaluationDoubt.underReview(null, scope(), evidence(), timing))
        .isInstanceOf(NullPointerException.class);
    assertThatThrownBy(() -> EvaluationDoubt.underReview(id, null, evidence(), timing))
        .isInstanceOf(NullPointerException.class);
    assertThatThrownBy(() -> EvaluationDoubt.underReview(id, scope(), null, timing))
        .isInstanceOf(NullPointerException.class);
    assertThatThrownBy(() -> EvaluationDoubt.underReview(id, scope(), evidence(), null))
        .isInstanceOf(NullPointerException.class);
    assertThatThrownBy(() -> new Identity(null, UUID.randomUUID())).isInstanceOf(NullPointerException.class);
    assertThatThrownBy(() -> new Identity(UUID.randomUUID(), null)).isInstanceOf(NullPointerException.class);
    assertThatThrownBy(() -> new Timing(null, DUE)).isInstanceOf(NullPointerException.class);
    assertThatThrownBy(() -> new Timing(NOW, null)).isInstanceOf(NullPointerException.class);
    assertThatThrownBy(() -> new EvaluationDoubt(id, scope(), evidence(), timing, null, null))
        .isInstanceOf(NullPointerException.class);
  }

  @Test
  void accessorsDelegateToTheirParts() {
    Identity id = new Identity(UUID.randomUUID(), UUID.randomUUID());
    EvaluationDoubt doubt = EvaluationDoubt.underReview(id, scope(), evidence(), new Timing(NOW, DUE));
    assertThat(doubt.attemptId()).isEqualTo(id.attemptId());
    assertThat(doubt.evaluationId()).isEqualTo(id.evaluationId());
    assertThat(doubt.repetitions()).hasSize(2);
    assertThat(doubt.disagreeingDimensions()).containsExactly("a");
    assertThat(doubt.releaseDueAt()).isEqualTo(DUE);
    assertThat(doubt.createdAt()).isEqualTo(NOW);
  }

  @Test
  void repetitionsAndScopeValidateTheirData() {
    assertThatThrownBy(() -> new Repetition(101, Map.of())).isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new Repetition(-1, Map.of())).isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new Repetition(50, Map.of("a", 120))).isInstanceOf(IllegalArgumentException.class);
    assertThat(new Repetition(50, null).dimensions()).isEmpty();
    assertThatThrownBy(() -> new Scope(null, UUID.randomUUID(), null, null))
        .isInstanceOf(NullPointerException.class);
    assertThatThrownBy(() -> new Scope(UUID.randomUUID(), null, null, null))
        .isInstanceOf(NullPointerException.class);
    assertThatThrownBy(() -> new Resolution(null, null, null)).isInstanceOf(NullPointerException.class);
  }

  @Test
  void resolvedByTeacherOnlyForConfirmedAndCorrected() {
    assertThat(EvaluationDoubtState.CONFIRMED.resolvedByTeacher()).isTrue();
    assertThat(EvaluationDoubtState.CORRECTED.resolvedByTeacher()).isTrue();
    assertThat(EvaluationDoubtState.AUTO_RELEASED.resolvedByTeacher()).isFalse();
    assertThat(EvaluationDoubtState.NOT_HELD.resolvedByTeacher()).isFalse();
    assertThat(EvaluationDoubtState.UNDER_REVIEW.resolvedByTeacher()).isFalse();
  }
}
