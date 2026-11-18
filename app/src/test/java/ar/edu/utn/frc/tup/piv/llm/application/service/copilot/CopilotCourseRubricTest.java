package ar.edu.utn.frc.tup.piv.llm.application.service.copilot;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.model.CalibrationRunTargets;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationRunTargetsPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ChallengeSubcalibrationPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.CourseRubricPackService;
import ar.edu.utn.frc.tup.piv.llm.application.service.CourseRubricPackService.PackVersion;
import ar.edu.utn.frc.tup.piv.llm.application.service.RubricDraftService.Anchor;
import ar.edu.utn.frc.tup.piv.llm.application.service.RubricDraftService.Anchors;
import ar.edu.utn.frc.tup.piv.llm.application.service.RubricDraftService.DimensionCustomInput;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.CopilotSession;
import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** La rúbrica que hereda un desafío: la de la calibración activa del curso, con sus niveles; y si está congelado. */
class CopilotCourseRubricTest {

  private static final UUID COURSE = UUID.randomUUID();
  private static final UUID CHALLENGE = UUID.randomUUID();
  private static final UUID RUN = UUID.randomUUID();
  private static final UUID RUBRIC = UUID.randomUUID();

  private final ChallengeSubcalibrationPort courseRuns = mock(ChallengeSubcalibrationPort.class);
  private final CalibrationRunTargetsPort runs = mock(CalibrationRunTargetsPort.class);
  private final CourseRubricPackService packs = mock(CourseRubricPackService.class);
  private final CopilotCourseRubric rubric = new CopilotCourseRubric(courseRuns, runs, packs);

  @Test
  void theInheritableRubricIsTheActiveCourseOneInBundleShapeWithItsLevels() {
    when(courseRuns.activeCourseRun(COURSE)).thenReturn(Optional.of(RUN));
    when(runs.findTargets(COURSE, RUN)).thenReturn(Optional.of(new CalibrationRunTargets(RUBRIC, UUID.randomUUID())));
    var anchors = new Anchors(new Anchor("Bajo", 25, "Ej bajo"), new Anchor("Medio", 60, null),
        new Anchor("Alto", null, "Ej alto"));
    when(packs.get(COURSE, RUBRIC)).thenReturn(new PackVersion(RUBRIC, UUID.randomUUID(), 1, "Rúbrica", "PUBLISHED", 1,
        List.of(new DimensionCustomInput("claridad", "Claridad", "Explica", anchors, new BigDecimal("40")),
            new DimensionCustomInput("autonomia", "Autonomía", "Trabaja solo", Anchors.none(),
                new BigDecimal("60")))));

    var inheritable = rubric.inheritable(COURSE);

    assertThat(inheritable.available()).isTrue();
    var first = inheritable.dimensions().get(0);
    assertThat(first.path("key").asText()).isEqualTo("claridad");
    assertThat(first.path("name").asText()).isEqualTo("Claridad");
    assertThat(first.path("description").asText()).isEqualTo("Explica");
    assertThat(first.path("weight").decimalValue()).isEqualByComparingTo("40");
    assertThat(first.at("/levels/low/behavior").asText()).isEqualTo("Bajo");
    assertThat(first.at("/levels/low/reference_score").asInt()).isEqualTo(25);
    assertThat(first.at("/levels/low/example").asText()).isEqualTo("Ej bajo");
    assertThat(first.at("/levels/medium").has("example")).isFalse();
    assertThat(first.at("/levels/high").has("reference_score")).isFalse();
    assertThat(inheritable.dimensions().get(1).has("levels")).isFalse();
    assertThat(inheritable.copyOfDimensions()).hasSize(2).isNotSameAs(inheritable.dimensions());
  }

  @Test
  void aCourseWithoutAnActiveCalibrationHasNothingToInherit() {
    when(courseRuns.activeCourseRun(COURSE)).thenReturn(Optional.empty());

    assertThat(rubric.inheritable(COURSE).available()).isFalse();
    assertThat(rubric.inheritable(COURSE).copyOfDimensions()).isEmpty();
    assertThat(rubric.hasActiveCalibration(COURSE)).isFalse();
  }

  @Test
  void anActiveRunWithoutTargetsDoesNotCountAsInheritable() {
    when(courseRuns.activeCourseRun(COURSE)).thenReturn(Optional.of(RUN));
    when(runs.findTargets(COURSE, RUN)).thenReturn(Optional.empty());

    assertThat(rubric.hasActiveCalibration(COURSE)).isFalse();
    assertThat(rubric.inheritable(COURSE).available()).isFalse();
  }

  @Test
  void theActiveCalibrationIsDetectedAndFrozenIsAskedToThePort() {
    when(courseRuns.activeCourseRun(COURSE)).thenReturn(Optional.of(RUN));
    when(runs.findTargets(COURSE, RUN)).thenReturn(Optional.of(new CalibrationRunTargets(RUBRIC, UUID.randomUUID())));
    when(courseRuns.isFrozen(COURSE, CHALLENGE)).thenReturn(true);

    assertThat(rubric.hasActiveCalibration(COURSE)).isTrue();
    assertThat(rubric.frozen(COURSE, CHALLENGE)).isTrue();
    assertThat(rubric.frozen(COURSE, UUID.randomUUID())).isFalse();
  }

  @Test
  void theViewStateIsReadFromTheDraftScopeNotFromTheSessionRow() {
    when(courseRuns.activeCourseRun(COURSE)).thenReturn(Optional.of(RUN));
    when(runs.findTargets(COURSE, RUN)).thenReturn(Optional.of(new CalibrationRunTargets(RUBRIC, UUID.randomUUID())));
    when(courseRuns.isFrozen(COURSE, CHALLENGE)).thenReturn(true);
    var mapper = new com.fasterxml.jackson.databind.ObjectMapper();
    var challengeDraft = mapper.createObjectNode().put("kind", "CHALLENGE");
    challengeDraft.put("challenge_id", CHALLENGE.toString());
    var courseDraft = mapper.createObjectNode().put("kind", "COURSE");

    assertThat(rubric.statusOf(session(challengeDraft))).isEqualTo(new CopilotCourseRubric.ChallengeStatus(true, true));
    // Aunque la sesión nació con un desafío, si el alcance volvió al curso no hay estado de desafío.
    assertThat(rubric.statusOf(session(courseDraft))).isNull();
  }

  private static CopilotSession session(com.fasterxml.jackson.databind.JsonNode draft) {
    var now = java.time.Instant.parse("2026-11-17T12:00:00Z");
    return new CopilotSession(UUID.randomUUID(), UUID.randomUUID(), COURSE, CHALLENGE, UUID.randomUUID(),
        ar.edu.utn.frc.tup.piv.llm.domain.copilot.CopilotStage.SCOPE, draft,
        new com.fasterxml.jackson.databind.ObjectMapper().createObjectNode(), 0, 0, now, now, now.plusSeconds(60));
  }
}
