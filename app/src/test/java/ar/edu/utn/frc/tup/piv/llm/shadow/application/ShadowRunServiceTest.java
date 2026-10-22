package ar.edu.utn.frc.tup.piv.llm.shadow.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.LlmErrorCode;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.exception.ResourceNotFoundException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ShadowRunAuditPort;
import ar.edu.utn.frc.tup.piv.llm.shadow.domain.ShadowRun;
import java.time.OffsetDateTime;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpStatus;

class ShadowRunServiceTest {
  private final ShadowRunStore store = mock(ShadowRunStore.class);
  private final ShadowRunAuditPort audit = mock(ShadowRunAuditPort.class);
  private final ShadowRunService service = new ShadowRunService(store, audit, 100, 10);
  private final UUID course = UUID.randomUUID();
  private final UUID baseline = UUID.randomUUID();
  private final UUID candidate = UUID.randomUUID();
  private final UUID key = UUID.randomUUID();
  private final CallerIdentity actor =
      new CallerIdentity("admin-service", UUID.randomUUID(), "req", null);

  private ShadowRunService.Command command(
      ShadowRun.Source source, UUID golden, Integer size, Double threshold) {
    return new ShadowRunService.Command(candidate, source, golden, size, threshold);
  }

  private void healthyCourse() {
    when(store.activeRubricVersion(course)).thenReturn(Optional.of(baseline));
    when(store.rubricVersionVisibleToCourse(course, candidate)).thenReturn(true);
    when(store.goldenSetVersionVisibleToCourse(any(), any())).thenReturn(true);
    when(store.create(any()))
        .thenAnswer(
            inv -> {
              var n = (ShadowRunStore.NewRun) inv.getArgument(0);
              return new ShadowRun(
                  new ShadowRun.Identity(
                      UUID.randomUUID(), n.courseId(), n.createdByUserId(), OffsetDateTime.now()),
                  new ShadowRun.Configuration(
                      n.baselineRubricVersionId(),
                      n.candidateRubricVersionId(),
                      n.source(),
                      n.goldenSetVersionId()),
                  new ShadowRun.Sampling(n.sampleSize(), n.divergenceThreshold()),
                  new ShadowRun.Status(ShadowRun.State.QUEUED, 0, null, null, null, null));
            });
  }

  @Test
  void queuesARunAgainstTheCourseActiveRubricAndAuditsIt() {
    healthyCourse();

    var run =
        service.enqueue(
            course, command(ShadowRun.Source.TUTOR_CONVERSATIONS, null, 20, 7.5), key, actor);

    assertThat(run.state()).isEqualTo(ShadowRun.State.QUEUED);
    var created = ArgumentCaptor.forClass(ShadowRunStore.NewRun.class);
    verify(store).create(created.capture());
    assertThat(created.getValue().baselineRubricVersionId()).isEqualTo(baseline);
    assertThat(created.getValue().candidateRubricVersionId()).isEqualTo(candidate);
    assertThat(created.getValue().sampleSize()).isEqualTo(20);
    assertThat(created.getValue().divergenceThreshold()).isEqualTo(7.5);
    assertThat(created.getValue().createdByUserId()).isEqualTo(actor.delegatedUserId());
    verify(audit)
        .record(
            org.mockito.ArgumentMatchers.eq("shadow.queued"),
            org.mockito.ArgumentMatchers.eq("shadow-run"),
            org.mockito.ArgumentMatchers.eq(run.id()),
            org.mockito.ArgumentMatchers.eq(actor),
            org.mockito.ArgumentMatchers.anyString());
  }

  @Test
  void usesTheConfiguredDefaultsWhenTheRequestOmitsThem() {
    healthyCourse();

    service.enqueue(
        course, command(ShadowRun.Source.TUTOR_CONVERSATIONS, null, null, null), key, actor);

    var created = ArgumentCaptor.forClass(ShadowRunStore.NewRun.class);
    verify(store).create(created.capture());
    assertThat(created.getValue().sampleSize()).isEqualTo(100);
    assertThat(created.getValue().divergenceThreshold()).isEqualTo(10.0);
  }

  @Test
  void aCourseWithoutActiveCalibrationHasNoBaselineToCompareAgainst() {
    when(store.activeRubricVersion(course)).thenReturn(Optional.empty());

    assertThatThrownBy(
            () ->
                service.enqueue(
                    course,
                    command(ShadowRun.Source.TUTOR_CONVERSATIONS, null, 5, null),
                    key,
                    actor))
        .hasMessageContaining("calibración activa")
        .satisfies(error -> assertCoded(error, "LLM_SHADOW_NO_ACTIVE_CALIBRATION", HttpStatus.CONFLICT));
    verify(store, never()).create(any());
  }

  @Test
  void theCandidateCannotBeTheActiveRubric() {
    when(store.activeRubricVersion(course)).thenReturn(Optional.of(candidate));

    assertThatThrownBy(
            () ->
                service.enqueue(
                    course,
                    command(ShadowRun.Source.TUTOR_CONVERSATIONS, null, 5, null),
                    key,
                    actor))
        .hasMessageContaining("la misma")
        .satisfies(error -> assertCoded(
            error, "LLM_SHADOW_CANDIDATE_IS_ACTIVE", HttpStatus.UNPROCESSABLE_ENTITY));
  }

  @Test
  void aCandidateFromAnotherCourseIsRejected() {
    healthyCourse();
    when(store.rubricVersionVisibleToCourse(course, candidate)).thenReturn(false);

    assertThatThrownBy(
            () ->
                service.enqueue(
                    course,
                    command(ShadowRun.Source.TUTOR_CONVERSATIONS, null, 5, null),
                    key,
                    actor))
        .isInstanceOf(ResourceNotFoundException.class)
        .hasMessageContaining("candidata no existe");
    verify(store, never()).create(any());
  }

  @Test
  void aGoldenSetFromAnotherCourseIsRejected() {
    healthyCourse();
    var golden = UUID.randomUUID();
    when(store.goldenSetVersionVisibleToCourse(course, golden)).thenReturn(false);

    assertThatThrownBy(
            () ->
                service.enqueue(
                    course, command(ShadowRun.Source.GOLDEN_SET, golden, 5, null), key, actor))
        .isInstanceOf(ResourceNotFoundException.class)
        .hasMessageContaining("golden set");
  }

  @Test
  void validatesTheRequestShape() {
    healthyCourse();

    assertThatThrownBy(
            () ->
                service.enqueue(
                    course, command(ShadowRun.Source.GOLDEN_SET, null, 5, null), key, actor))
        .hasMessageContaining("goldenSetVersionId")
        .satisfies(error -> assertInvalid(error, "goldenSetVersionId", "VALIDATION_REQUIRED"));
    assertThatThrownBy(
            () ->
                service.enqueue(
                    course,
                    command(ShadowRun.Source.TUTOR_CONVERSATIONS, UUID.randomUUID(), 5, null),
                    key,
                    actor))
        .hasMessageContaining("solo aplica")
        .satisfies(error -> assertInvalid(error, "goldenSetVersionId", "VALIDATION_INVALID_VALUE"));
    assertThatThrownBy(
            () ->
                service.enqueue(
                    course,
                    command(ShadowRun.Source.TUTOR_CONVERSATIONS, null, 101, null),
                    key,
                    actor))
        .hasMessageContaining("entre 1 y 100")
        .satisfies(error -> {
          assertInvalid(error, "sampleSize", "VALIDATION_OUT_OF_RANGE");
          assertThat(((CodedException) error).errors().get(0))
              .containsEntry("params", Map.of("min", 1, "max", 100));
        });
    assertThatThrownBy(
            () ->
                service.enqueue(
                    course,
                    command(ShadowRun.Source.TUTOR_CONVERSATIONS, null, 0, null),
                    key,
                    actor))
        .satisfies(error -> assertInvalid(error, "sampleSize", "VALIDATION_OUT_OF_RANGE"));
    assertThatThrownBy(
            () ->
                service.enqueue(
                    course,
                    command(ShadowRun.Source.TUTOR_CONVERSATIONS, null, 5, 0.0),
                    key,
                    actor))
        .hasMessageContaining("divergenceThreshold")
        .satisfies(error -> assertInvalid(error, "divergenceThreshold", "VALIDATION_OUT_OF_RANGE"));
    assertThatThrownBy(
            () ->
                service.enqueue(
                    course, new ShadowRunService.Command(null, null, null, 5, null), key, actor))
        .hasMessageContaining("obligatorios")
        .satisfies(error -> {
          assertThat(((CodedException) error).errors())
              .extracting(entry -> entry.get("field"))
              .containsExactly("candidateRubricVersionId", "source");
          assertInvalid(error, "candidateRubricVersionId", "VALIDATION_REQUIRED");
        });
    verify(store, never()).create(any());
  }

  private static void assertCoded(Throwable error, String code, HttpStatus status) {
    assertThat(error).isInstanceOfSatisfying(CodedException.class, coded -> {
      assertThat(coded.code()).isEqualTo(code);
      assertThat(LlmErrorCode.statusOf(coded)).isEqualTo(status);
    });
  }

  private static void assertInvalid(Throwable error, String field, String fieldCode) {
    assertCoded(error, "VALIDATION_ERROR", HttpStatus.UNPROCESSABLE_ENTITY);
    assertThat(((CodedException) error).errors())
        .anySatisfy(entry -> assertThat(entry)
            .containsEntry("field", field).containsEntry("code", fieldCode));
  }

  @Test
  void aRunOfAnotherCourseIsNotVisible() {
    var other = UUID.randomUUID();
    when(store.find(other, UUID.randomUUID())).thenReturn(Optional.empty());

    assertThatThrownBy(() -> service.get(other, UUID.randomUUID()))
        .isInstanceOf(ResourceNotFoundException.class)
        .hasMessageContaining("no existe en el curso");
  }
}
