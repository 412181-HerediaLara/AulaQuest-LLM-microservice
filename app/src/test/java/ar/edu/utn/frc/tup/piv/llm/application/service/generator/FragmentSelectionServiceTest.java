package ar.edu.utn.frc.tup.piv.llm.application.service.generator;

import static ar.edu.utn.frc.tup.piv.llm.domain.generator.GeneratorFixtures.fragment;
import static ar.edu.utn.frc.tup.piv.llm.domain.generator.GeneratorFixtures.fragments;
import static ar.edu.utn.frc.tup.piv.llm.domain.generator.GeneratorFixtures.plan;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.generator.InMemoryGeneratorMaterialAdapter;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.GeneratorMaterialPort;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.Difficulty;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.DocumentRange;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.ExamPlanner;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.GenerationRequestValidator;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.GeneratorLimits;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.InsufficientMaterialException;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.InvalidGenerationRequestException;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.MaterialDocument;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.MaterialScope;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.PlanRequest;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.QuestionAssignment;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.QuestionType;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.SourceFragment;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class FragmentSelectionServiceTest {

  private static final long SEED = 11L;
  private static final GenerationRequestValidator VALIDATOR =
      new GenerationRequestValidator(GeneratorLimits.defaults());

  private final InMemoryGeneratorMaterialAdapter material = new InMemoryGeneratorMaterialAdapter();
  private final FragmentSelectionService service = new FragmentSelectionService(material, VALIDATOR);
  private final UUID cohort = UUID.randomUUID();
  private final MaterialDocument docA = new MaterialDocument(UUID.randomUUID(), "a.pdf", 10);
  private final MaterialDocument docB = new MaterialDocument(UUID.randomUUID(), "b.pdf", 6);

  @BeforeEach
  void loadMaterial() {
    material.addDocument(cohort, docA);
    fragments(docA.id(), "a.pdf", 20, 2).forEach(material::addFragment);
    material.addDocument(cohort, docB);
    fragments(docB.id(), "b.pdf", 6, 1).forEach(material::addFragment);
  }

  private static MaterialScope scope(DocumentRange... ranges) {
    return new MaterialScope(List.of(ranges), null);
  }

  private static List<SourceFragment> picked(List<QuestionAssignment> assignments) {
    return assignments.stream().map(QuestionAssignment::fragment).toList();
  }

  @Test
  void answersAFifteenQuestionRequestWithExactSplitDistinctFragmentsAndTheirSource() {
    var plan =
        new ExamPlanner(VALIDATOR)
            .plan(
                new PlanRequest(
                    15,
                    Map.of(
                        QuestionType.MULTIPLE_CHOICE, 40,
                        QuestionType.TRUE_FALSE, 20,
                        QuestionType.SHORT_ANSWER, 20,
                        QuestionType.OPEN_ANSWER, 20),
                    Map.of(Difficulty.MEDIUM, 100)));

    var result =
        service.select(
            cohort,
            scope(new DocumentRange(docA.id(), null, null), new DocumentRange(docB.id(), null, null)),
            plan,
            SEED);

    assertThat(result).hasSize(15);
    assertThat(result.stream().collect(Collectors.groupingBy(a -> a.slot().type(), Collectors.counting())))
        .containsEntry(QuestionType.MULTIPLE_CHOICE, 6L)
        .containsEntry(QuestionType.TRUE_FALSE, 3L)
        .containsEntry(QuestionType.SHORT_ANSWER, 3L)
        .containsEntry(QuestionType.OPEN_ANSWER, 3L);
    assertThat(picked(result)).extracting(SourceFragment::id).doesNotHaveDuplicates();
    assertThat(picked(result))
        .allSatisfy(
            fragment -> {
              assertThat(fragment.documentName()).isNotBlank();
              assertThat(fragment.pageNumber()).isPositive();
              assertThat(fragment.text()).isNotBlank();
            });
    var perDocument =
        picked(result).stream().collect(Collectors.groupingBy(SourceFragment::documentId, Collectors.counting()));
    assertThat(perDocument.keySet()).containsExactlyInAnyOrder(docA.id(), docB.id());
  }

  @Test
  void onlyUsesPagesInsideTheRequestedRange() {
    var result =
        service.select(
            cohort,
            scope(new DocumentRange(docA.id(), 2, 4), new DocumentRange(docB.id(), null, null)),
            plan(10),
            SEED);

    var fromA = picked(result).stream().filter(f -> f.documentId().equals(docA.id())).toList();
    assertThat(fromA).hasSize(5).allMatch(f -> f.pageNumber() >= 2 && f.pageNumber() <= 4);
    assertThat(picked(result)).hasSize(10);
  }

  @Test
  void neverReusesFragmentsFromEarlierEvaluationsOfTheCourse() {
    picked(
            service.select(
                cohort, scope(new DocumentRange(docB.id(), null, null)), plan(3), SEED))
        .forEach(f -> material.markUsed(cohort, f.id()));
    var used = material.usedFragmentIds(cohort);

    var again =
        service.select(cohort, scope(new DocumentRange(docB.id(), null, null)), plan(3), SEED);

    assertThat(picked(again)).extracting(SourceFragment::id).doesNotContainAnyElementsOf(used);
    assertThatThrownBy(
            () ->
                service.select(
                    cohort, scope(new DocumentRange(docB.id(), null, null)), plan(4), SEED))
        .isInstanceOf(InsufficientMaterialException.class);
  }

  @Test
  void reportsMissingBackingInsteadOfInventingQuestions() {
    assertThatThrownBy(
            () ->
                service.select(
                    cohort, scope(new DocumentRange(docB.id(), 1, 2)), plan(3), SEED))
        .isInstanceOfSatisfying(
            InsufficientMaterialException.class,
            e -> {
              assertThat(e.required()).isEqualTo(3);
              assertThat(e.available()).isEqualTo(2);
            });
  }

  @Test
  void rejectsDocumentsOfAnotherCohortAndRetiredOnes() {
    var foreign = new MaterialDocument(UUID.randomUUID(), "x.pdf", 3);
    material.addDocument(UUID.randomUUID(), foreign);
    fragments(foreign.id(), "x.pdf", 3, 1).forEach(material::addFragment);
    material.retire(docB.id());

    assertThatThrownBy(
            () -> service.select(cohort, scope(new DocumentRange(foreign.id(), null, null)), plan(1), SEED))
        .isInstanceOfSatisfying(
            InvalidGenerationRequestException.class,
            e -> assertThat(e.getMessage()).contains(foreign.id().toString()));
    assertThatThrownBy(
            () -> service.select(cohort, scope(new DocumentRange(docB.id(), null, null)), plan(1), SEED))
        .isInstanceOf(InvalidGenerationRequestException.class);
    assertThatThrownBy(
            () -> service.select(cohort, scope(new DocumentRange(UUID.randomUUID(), null, null)), plan(1), SEED))
        .isInstanceOf(InvalidGenerationRequestException.class);
  }

  @Test
  void rejectsPageRangesThatDoNotExistInTheDocument() {
    assertThatThrownBy(
            () -> service.select(cohort, scope(new DocumentRange(docB.id(), 1, 99)), plan(1), SEED))
        .isInstanceOfSatisfying(
            InvalidGenerationRequestException.class,
            e -> assertThat(e.getMessage()).contains("b.pdf"));
    assertThatThrownBy(
            () -> service.select(cohort, scope(new DocumentRange(docB.id(), 7, null)), plan(1), SEED))
        .isInstanceOf(InvalidGenerationRequestException.class);
  }

  @Test
  void rejectsAnInvalidScopeBeforeReadingTheMaterial() {
    assertThatThrownBy(() -> service.select(cohort, new MaterialScope(List.of(), null), plan(1), SEED))
        .isInstanceOf(InvalidGenerationRequestException.class);
  }

  @Test
  void discardsFragmentsTheSourceReturnsFromAnotherDocumentOrOutsideTheRange() {
    var port = mock(GeneratorMaterialPort.class);
    var document = new MaterialDocument(UUID.randomUUID(), "m.pdf", 10);
    var valid = fragment(document.id(), "m.pdf", 3, 0);
    var foreign = fragment(UUID.randomUUID(), "otro.pdf", 3, 1);
    var outside = fragment(document.id(), "m.pdf", 9, 2);
    when(port.activeDocuments(cohort, List.of(document.id()))).thenReturn(List.of(document));
    when(port.usedFragmentIds(cohort)).thenReturn(Set.of());
    when(port.fragments(cohort, document.id(), 2, 4)).thenReturn(List.of(valid, foreign, outside));

    var result =
        new FragmentSelectionService(port, VALIDATOR)
            .select(cohort, scope(new DocumentRange(document.id(), 2, 4)), plan(1), SEED);

    assertThat(picked(result)).containsExactly(valid);
  }
}
