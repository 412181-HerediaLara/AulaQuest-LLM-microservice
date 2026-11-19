package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.CourseGoldenSetRepository;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.GoldenSetVerificationCasesPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.GoldenSetVerificationCasesPort.Existing;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.GoldenSetVerificationCasesPort.RubricDimension;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.GoldenSetLevelCoverage;
import ar.edu.utn.frc.tup.piv.llm.domain.goldenset.GoldenSetDetail;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Decisión 13: la cobertura de niveles en el detalle del golden set y al calibrar. */
class GoldenSetLevelDetailTest {
  private static final UUID COURSE = UUID.randomUUID();
  private static final UUID VERSION = UUID.randomUUID();
  private static final UUID RUBRIC = UUID.randomUUID();
  private static final List<Integer> SCALE = List.of(25, 60, 90);

  private final ObjectMapper mapper = new ObjectMapper();
  private final CourseGoldenSetRepository repository = mock(CourseGoldenSetRepository.class);
  private final GoldenSetVerificationCasesPort port = mock(GoldenSetVerificationCasesPort.class);
  private final GoldenSetCoverageGate gate = new GoldenSetCoverageGate(port);
  private final CourseGoldenSetService service = withCoverage(new CourseGoldenSetService(repository, null, null), gate);

  private static CourseGoldenSetService withCoverage(CourseGoldenSetService built, GoldenSetCoverageGate gate) {
    built.setCoverage(gate);
    return built;
  }

  @BeforeEach
  void rubricWithTwoDimensions() {
    when(port.dimensions(RUBRIC)).thenReturn(List.of(
        new RubricDimension("a", SCALE), new RubricDimension("b", SCALE)));
  }

  /** @param levels nivel de cada caso: 0 bajo, 1 medio, 2 alto
   * @return los casos del detalle con su nota de referencia */
  private List<GoldenSetDetail.CaseItem> detailCases(int... levels) throws Exception {
    List<GoldenSetDetail.CaseItem> items = new ArrayList<>();
    for (int level : levels) {
      JsonNode scores = mapper.readTree("{\"a\":" + SCALE.get(level) + ",\"b\":" + SCALE.get(level) + "}");
      items.add(new GoldenSetDetail.CaseItem(UUID.randomUUID(), items.size(), null, scores));
    }
    return items;
  }

  private static GoldenSetDetail detail(UUID rubric, List<GoldenSetDetail.CaseItem> items) {
    return new GoldenSetDetail(VERSION, UUID.randomUUID(), "Set", 1, "DRAFT", null, items, rubric,
        List.of("a", "b"), null);
  }

  /** @param levels nivel de cada caso: 0 bajo, 1 medio, 2 alto
   * @return los casos tal como los lee la calibración */
  private static List<Existing> existing(int... levels) {
    List<Existing> out = new ArrayList<>();
    for (int level : levels) {
      out.add(new Existing(Map.of("a", SCALE.get(level), "b", SCALE.get(level)), null));
    }
    return out;
  }

  @Test
  void theDetailIsCompleteWhenEveryCriterionHasTwoCasesPerLevel() throws Exception {
    var report = gate.report(detail(RUBRIC, detailCases(0, 0, 1, 1, 2, 2)));

    assertThat(report.status()).isEqualTo(GoldenSetLevelCoverage.Status.COMPLETE);
    assertThat(report.criteria()).isEmpty();
  }

  @Test
  void theDetailIsIncompleteWithTheMissingLevelsOfEachCriterion() throws Exception {
    var report = gate.report(detail(RUBRIC, detailCases(0, 0, 1, 2)));

    assertThat(report.status()).isEqualTo(GoldenSetLevelCoverage.Status.INCOMPLETE);
    assertThat(report.criteria()).hasSize(2);
    assertThat(report.criteria().get(0).criterion()).isEqualTo("a");
    assertThat(report.criteria().get(0).missing())
        .containsEntry("LOW", 0).containsEntry("MEDIUM", 1).containsEntry("HIGH", 1);
  }

  @Test
  void aDetailWithoutRubricIsUnknownAndNeverReadsAnchors() throws Exception {
    var report = gate.report(detail(null, detailCases(0, 1)));

    assertThat(report.status()).isEqualTo(GoldenSetLevelCoverage.Status.UNKNOWN);
    assertThat(report.criteria()).isEmpty();
    verify(port, never()).dimensions(any());
  }

  @Test
  void aDetailWithTwoCasesWithGapsIsMissing() throws Exception {
    assertThat(gate.report(detail(RUBRIC, detailCases(0, 2))).status())
        .isEqualTo(GoldenSetLevelCoverage.Status.MISSING);
  }

  @Test
  void theCourseDetailCarriesTheCoverageOnlyWhenTheServiceHasTheGate() throws Exception {
    when(repository.findDetail(COURSE, VERSION)).thenReturn(Optional.of(detail(RUBRIC, detailCases(0, 0, 1))));

    assertThat(service.get(COURSE, VERSION).levelCoverage().status())
        .isEqualTo(GoldenSetLevelCoverage.Status.INCOMPLETE);
    assertThat(new CourseGoldenSetService(repository).get(COURSE, VERSION).levelCoverage()).isNull();
  }

  @Test
  void calibrationRejectsASixCaseSetWithoutCoverageEvenWhenItIsAlreadyPublished() {
    when(port.existingIfDraft(VERSION)).thenReturn(Optional.empty());
    when(port.cases(VERSION)).thenReturn(existing(0, 0, 0, 0, 0, 2));

    assertThatThrownBy(() -> gate.requireForCalibration(VERSION, RUBRIC))
        .isInstanceOf(GoldenSetCoverageException.class)
        .satisfies(error -> assertThat(((GoldenSetCoverageException) error).errors()).hasSize(2));
  }

  @Test
  void calibrationAcceptsASetWithCoverageAndAFourCaseSetWithAGap() {
    when(port.cases(VERSION)).thenReturn(existing(0, 0, 1, 1, 2, 2));
    assertThatCode(() -> gate.requireForCalibration(VERSION, RUBRIC)).doesNotThrowAnyException();

    when(port.cases(VERSION)).thenReturn(existing(0, 0, 1, 2));
    assertThatCode(() -> gate.requireForCalibration(VERSION, RUBRIC)).doesNotThrowAnyException();
  }
}
