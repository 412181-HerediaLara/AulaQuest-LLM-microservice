package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.domain.goldenset.GoldenSetDetail;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Al lanzar desde un borrador: lo que está en borrador se publica, golden set antes que rúbrica, y sin expirar. */
class CalibrationLaunchPublicationTest {
  private static final UUID COURSE = UUID.randomUUID();
  private static final UUID RUBRIC = UUID.randomUUID();
  private static final UUID GOLDEN = UUID.randomUUID();
  private static final CallerIdentity ACTOR = new CallerIdentity("bff", UUID.randomUUID(), null, null, true);

  private final CourseRubricPackService packs = mock(CourseRubricPackService.class);
  private final CourseGoldenSetService goldenSets = mock(CourseGoldenSetService.class);
  private final CalibrationLaunchPublication launches = new CalibrationLaunchPublication(packs, goldenSets);

  @Test
  void draftGoldenSetGoesFirstThenDraftPackWithoutExpiringAnything() {
    stateOfGolden("DRAFT");
    stateOfPack("DRAFT");

    launches.publishDraftVersions(COURSE, RUBRIC, GOLDEN, ACTOR);

    var order = org.mockito.Mockito.inOrder(goldenSets, packs);
    order.verify(goldenSets).publishForCalibration(COURSE, GOLDEN, ACTOR);
    order.verify(packs).publish(COURSE, RUBRIC, GOLDEN, ACTOR);
    verify(goldenSets, never()).publish(any(), any(), any());
  }

  @Test
  void versionsAlreadyPublishedAreNotPublishedAgain() {
    stateOfGolden("PUBLISHED");
    stateOfPack("PUBLISHED");

    launches.publishDraftVersions(COURSE, RUBRIC, GOLDEN, ACTOR);

    verify(goldenSets, never()).publishForCalibration(any(), any(), any());
    verify(packs, never()).publish(any(), any(), any(), any());
  }

  private void stateOfGolden(String state) {
    when(goldenSets.get(eq(COURSE), eq(GOLDEN)))
        .thenReturn(new GoldenSetDetail(GOLDEN, UUID.randomUUID(), "g", 1, state, null, List.of()));
  }

  private void stateOfPack(String state) {
    when(packs.get(eq(COURSE), eq(RUBRIC)))
        .thenReturn(new CourseRubricPackService.PackVersion(RUBRIC, UUID.randomUUID(), 1, "r", state, 1, List.of()));
  }
}
