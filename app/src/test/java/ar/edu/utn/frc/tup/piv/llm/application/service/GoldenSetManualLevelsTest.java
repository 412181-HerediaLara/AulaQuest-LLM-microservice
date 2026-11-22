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
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.GoldenSetVerificationCasesPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.GoldenSetVerificationCasesPort.Existing;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.GoldenSetVerificationCasesPort.RubricDimension;
import ar.edu.utn.frc.tup.piv.llm.domain.goldenset.CourseGoldenSetVersion;
import ar.edu.utn.frc.tup.piv.llm.domain.goldenset.GoldenSetCaseInput;
import ar.edu.utn.frc.tup.piv.llm.domain.goldenset.GoldenSetDetail;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Decisión 13 en las altas manuales: el set preparado para una rúbrica no
 * acepta el sexto caso ni se publica sin dos casos por nivel en cada criterio. */
class GoldenSetManualLevelsTest {
  private static final UUID COURSE = UUID.randomUUID();
  private static final UUID VERSION = UUID.randomUUID();
  private static final UUID RUBRIC = UUID.randomUUID();
  private static final List<Integer> SCALE = List.of(25, 60, 90);

  private final ObjectMapper mapper = new ObjectMapper();
  private final CallerIdentity actor = new CallerIdentity("gateway", UUID.randomUUID(), null, null);
  private final CourseGoldenSetRepository repository = mock(CourseGoldenSetRepository.class);
  private final GoldenSetVerificationCasesPort port = mock(GoldenSetVerificationCasesPort.class);
  private final GoldenSetCoverageGate gate = new GoldenSetCoverageGate(port);
  private final CourseGoldenSetService service = withCoverage(new CourseGoldenSetService(repository, null, null), gate);

  private static CourseGoldenSetService withCoverage(CourseGoldenSetService built, GoldenSetCoverageGate gate) {
    built.setCoverage(gate);
    return built;
  }

  @BeforeEach
  void draftPreparedForARubric() {
    when(repository.findVersion(COURSE, VERSION)).thenReturn(Optional.of(new CourseGoldenSetVersion(
        VERSION, UUID.randomUUID(), 1, "DRAFT", null, RUBRIC, List.of("a", "b"))));
    when(repository.findDetail(COURSE, VERSION)).thenReturn(Optional.of(new GoldenSetDetail(
        VERSION, UUID.randomUUID(), "Set", 1, "DRAFT", null, List.of(), RUBRIC, List.of("a", "b"), null)));
    when(port.dimensions(RUBRIC)).thenReturn(List.of(
        new RubricDimension("a", SCALE), new RubricDimension("b", SCALE)));
  }

  /** @param levels nivel de cada caso ya guardado: 0 bajo, 1 medio, 2 alto */
  private void draftCases(int... levels) {
    List<Existing> existing = new ArrayList<>();
    for (int level : levels) {
      existing.add(new Existing(Map.of("a", SCALE.get(level), "b", SCALE.get(level)), null));
    }
    when(port.existingIfDraft(VERSION)).thenReturn(Optional.of(existing));
    when(repository.countCases(VERSION)).thenReturn(levels.length);
  }

  private GoldenSetCaseInput caseWithLevel(int level) throws Exception {
    var scores = mapper.readTree("{\"a\":" + SCALE.get(level) + ",\"b\":" + SCALE.get(level) + "}");
    return new GoldenSetCaseInput(null, null, null, actor.delegatedUserId().toString(), scores, null, null, null, null);
  }

  @Test
  void theSixthCaseIsRejectedWhenAnyCriterionLacksALevel() throws Exception {
    draftCases(0, 0, 0, 0, 0);

    assertThatThrownBy(() -> service.addCase(COURSE, VERSION, caseWithLevel(0), actor))
        .isInstanceOf(GoldenSetCoverageException.class)
        .satisfies(error -> {
          var errors = ((GoldenSetCoverageException) error).errors();
          assertThat(errors).hasSize(2);
          assertThat(errors.get(0)).containsEntry("code", "LEVELS_MISSING");
          assertThat(errors.get(0)).containsEntry("path", "/golden_cases");
        });
    verify(repository, never()).addDraftCase(any(), any(), any());
  }

  @Test
  void aSixthCaseThatCompletesEveryCriterionIsAccepted() throws Exception {
    draftCases(0, 0, 1, 1, 2);
    assertThatCode(() -> gate.require(VERSION, RUBRIC, Map.of("a", 90, "b", 90))).doesNotThrowAnyException();
  }

  @Test
  void aDraftWithFiveCasesIsNotCheckedYet() {
    draftCases(0, 0, 0, 0);
    assertThatCode(() -> gate.require(VERSION, RUBRIC, Map.of("a", 25, "b", 25))).doesNotThrowAnyException();
  }

  @Test
  void aSetWithoutRubricOrNotInDraftIsNotChecked() {
    assertThatCode(() -> gate.require(VERSION, null, Map.of("a", 25, "b", 25))).doesNotThrowAnyException();
    when(port.existingIfDraft(VERSION)).thenReturn(Optional.empty());
    assertThatCode(() -> gate.require(VERSION, RUBRIC, Map.of("a", 25, "b", 25))).doesNotThrowAnyException();
  }

  @Test
  void publishRejectsASixCaseSetWithoutCoverageAndPublishesOneWithIt() {
    draftCases(0, 0, 1, 1, 1, 2);
    when(repository.publishDraft(COURSE, VERSION)).thenReturn(true);
    assertThatThrownBy(() -> service.publish(COURSE, VERSION, actor))
        .isInstanceOf(GoldenSetCoverageException.class);
    verify(repository, never()).publishDraft(COURSE, VERSION);

    draftCases(0, 0, 1, 1, 2, 2);
    assertThatCode(() -> service.publish(COURSE, VERSION, actor)).doesNotThrowAnyException();
    verify(repository).publishDraft(COURSE, VERSION);
  }

  /** Caso real: el docente corrigió la nota de un caso de una corrida fallida y
   * el set derivado (seis casos) quedó sin dos casos por nivel; antes, publicar
   * esa versión devolvía 422 LEVELS_MISSING y la corrección se perdía. */
  @Test
  void aCorrectionPublishesTheDerivedSetEvenIfTheLevelsNoLongerCover() {
    draftCases(0, 0, 1, 1, 1, 2);
    when(repository.publishDraft(COURSE, VERSION)).thenReturn(true);

    assertThatCode(() -> service.publishCorrection(COURSE, VERSION, actor)).doesNotThrowAnyException();

    verify(repository).publishDraft(COURSE, VERSION);
  }

  @Test
  void aCorrectionStillRequiresAnExistingDraft() {
    draftCases(0, 0, 1, 1, 1, 2);
    when(repository.publishDraft(COURSE, VERSION)).thenReturn(false);

    assertThatThrownBy(() -> service.publishCorrection(COURSE, VERSION, actor))
        .isInstanceOf(ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException.class);
  }
}
