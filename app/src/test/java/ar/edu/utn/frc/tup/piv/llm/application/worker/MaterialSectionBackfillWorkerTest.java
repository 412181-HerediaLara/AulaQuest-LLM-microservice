package ar.edu.utn.frc.tup.piv.llm.application.worker;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseSectionsPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.MaterialSectionPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.PublicSections;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class MaterialSectionBackfillWorkerTest {
  private static final UUID COURSE = UUID.randomUUID();
  private static final UUID OTHER = UUID.randomUUID();
  private static final UUID THIRD = UUID.randomUUID();
  private static final UUID SECTION = UUID.randomUUID();

  private final CourseSectionsPort courses = mock(CourseSectionsPort.class);
  private final MaterialSectionPort materials = mock(MaterialSectionPort.class);
  private final MaterialSectionBackfillWorker worker = new MaterialSectionBackfillWorker(courses, materials);

  @Test
  void storesTheSectionOfEveryMaterialCoursesReturnsAndLeavesTheRestUnknown() {
    when(materials.materialsWithoutSection(COURSE)).thenReturn(List.of("m-1", "link-1"));
    when(courses.structure(COURSE)).thenReturn(new CourseSectionsPort.Structure(
        List.of(new PublicSections.Section(SECTION, null, true, true)), Map.of()));
    when(courses.materialSections(COURSE, List.of(SECTION))).thenReturn(Map.of("m-1", SECTION));

    assertThat(worker.backfill(COURSE)).isEqualTo(1);
    verify(materials).put(COURSE, "m-1", SECTION);
    verify(materials, never()).put(COURSE, "link-1", null);
  }

  @Test
  void aCohortWithoutPendingMaterialAsksCoursesNothing() {
    when(materials.materialsWithoutSection(COURSE)).thenReturn(List.of());

    assertThat(worker.backfill(COURSE)).isZero();
    verify(courses, never()).structure(any());
  }

  @Test
  void aCohortWithoutSectionsSkipsTheActivitiesBatch() {
    when(materials.materialsWithoutSection(COURSE)).thenReturn(List.of("m-1"));
    when(courses.structure(COURSE)).thenReturn(new CourseSectionsPort.Structure(List.of(), Map.of()));

    assertThat(worker.backfill(COURSE)).isZero();
    verify(courses, never()).materialSections(any(), any());
  }

  @Test
  void aFailingCohortDoesNotStopTheOthers() {
    when(materials.cohortsWithUnknownSections()).thenReturn(List.of(COURSE, OTHER));
    when(materials.materialsWithoutSection(COURSE)).thenThrow(new IllegalStateException("caído"));
    when(materials.materialsWithoutSection(OTHER)).thenReturn(List.of());

    worker.run();

    verify(materials).materialsWithoutSection(OTHER);
  }

  @Test
  void onlyTheConfiguredNumberOfCohortsIsProcessedPerRun() {
    var limited = new MaterialSectionBackfillWorker(courses, materials, 2);
    when(materials.cohortsWithUnknownSections()).thenReturn(List.of(COURSE, OTHER, THIRD));
    when(materials.materialsWithoutSection(any())).thenReturn(List.of());

    limited.run();

    verify(materials).materialsWithoutSection(COURSE);
    verify(materials).materialsWithoutSection(OTHER);
    verify(materials, never()).materialsWithoutSection(THIRD);
  }
}
