package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.calibration.ActiveCalibrationResponse;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationEvaluatorSkillsPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.baseguide.BaseGuideService;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluation.ActiveCalibration;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Una guía base nueva de la organización marca a las calibraciones para recalibrar, con un motivo propio
 * que se distingue del de las skills. */
class CalibrationSkillsVersionsBaseGuideTest {
  private final UUID run = UUID.randomUUID();
  private final UUID course = UUID.randomUUID();
  private final CalibrationEvaluatorSkillsPort skills = mock(CalibrationEvaluatorSkillsPort.class);
  private final BaseGuideService guides = mock(BaseGuideService.class);
  private final CalibrationSkillsVersions versions = new CalibrationSkillsVersions(skills);

  CalibrationSkillsVersionsBaseGuideTest() {
    when(skills.findActiveCalibrationSkills(any())).thenReturn(List.of());
    versions.setBaseGuides(guides);
  }

  @Test
  void aNewGuideMarksTheGoverningCalibrationAsOutdatedWithItsOwnReason() {
    when(guides.isGoverningOutdated(run, course)).thenReturn(true);

    assertThat(versions.isBaseGuideOutdated(run, course)).isTrue();
    assertThat(versions.isGoverningOutdated(run, course)).as("también la marca general de recalibrar").isTrue();
  }

  @Test
  void skillsThatChangedDoNotLookLikeAGuideChange() {
    when(skills.isGoverningSkillsOutdated(course, run)).thenReturn(true);

    assertThat(versions.isGoverningOutdated(run, course)).isTrue();
    assertThat(versions.isBaseGuideOutdated(run, course)).isFalse();
  }

  @Test
  void aGuidePublishedWhileACalibrationRunsMakesItUnactivatable() {
    when(skills.findCalibrationSkillsVersion(run)).thenReturn(Optional.of(
        ar.edu.utn.frc.tup.piv.llm.domain.evaluation.EvaluatorSkillSetVersion.of(List.of()).hash()));
    assertThat(versions.isOutdated(run, course)).isFalse();

    when(guides.isOutdated(run)).thenReturn(true);

    assertThat(versions.isOutdated(run, course)).isTrue();
  }

  @Test
  void withoutGuideSupportNothingIsMarked() {
    var plain = new CalibrationSkillsVersions(skills);

    assertThat(plain.isBaseGuideOutdated(run, course)).isFalse();
    assertThat(plain.isGoverningOutdated(run, course)).isFalse();
  }

  @Test
  void theCourseStatusResponseCarriesTheGuideReasonOnlyWhenItApplies() {
    var active = new ActiveCalibration(course, run, OffsetDateTime.now());

    var byGuide = ActiveCalibrationResponse.from(active, true, true);
    var bySkills = ActiveCalibrationResponse.from(active, true, false);
    var current = ActiveCalibrationResponse.from(active, false, false);

    assertThat(byGuide.skillsOutdated()).isTrue();
    assertThat(byGuide.baseGuideOutdated()).isTrue();
    assertThat(bySkills.skillsOutdated()).isTrue();
    assertThat(bySkills.baseGuideOutdated()).isNull();
    assertThat(current.skillsOutdated()).isNull();
    assertThat(current.baseGuideOutdated()).isNull();
    assertThat(ActiveCalibrationResponse.from(active).baseGuideOutdated()).isNull();
  }
}
