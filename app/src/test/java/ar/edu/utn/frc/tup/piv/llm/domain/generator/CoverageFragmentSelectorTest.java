package ar.edu.utn.frc.tup.piv.llm.domain.generator;

import static ar.edu.utn.frc.tup.piv.llm.domain.generator.GeneratorFixtures.fragment;
import static ar.edu.utn.frc.tup.piv.llm.domain.generator.GeneratorFixtures.fragments;
import static ar.edu.utn.frc.tup.piv.llm.domain.generator.GeneratorFixtures.plan;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

class CoverageFragmentSelectorTest {

  private static final long SEED = 7L;
  private final UUID docA = UUID.randomUUID();
  private final UUID docB = UUID.randomUUID();

  private static List<SourceFragment> picked(List<QuestionAssignment> assignments) {
    return assignments.stream().map(QuestionAssignment::fragment).toList();
  }

  private static Set<Integer> pages(List<QuestionAssignment> assignments) {
    return picked(assignments).stream().map(SourceFragment::pageNumber).collect(Collectors.toSet());
  }

  @Test
  void everyQuestionGetsADifferentFragmentAndKeepsItsSlot() {
    var candidates = new DocumentCandidates(docA, fragments(docA, "a.pdf", 20, 2));
    var plan =
        new ExamPlan(
            List.of(
                new PlanSlot(QuestionType.MULTIPLE_CHOICE, Difficulty.EASY),
                new PlanSlot(QuestionType.TRUE_FALSE, Difficulty.MEDIUM),
                new PlanSlot(QuestionType.OPEN_ANSWER, Difficulty.HARD)));

    var result = CoverageFragmentSelector.select(List.of(candidates), null, plan, SEED);

    assertThat(result).extracting(QuestionAssignment::slot).containsExactlyElementsOf(plan.slots());
    assertThat(picked(result)).extracting(SourceFragment::id).doesNotHaveDuplicates();
  }

  @Test
  void questionsAreSplitBetweenDocumentsInProportionToTheirContent() {
    var a = new DocumentCandidates(docA, fragments(docA, "a.pdf", 12, 3));
    var b = new DocumentCandidates(docB, fragments(docB, "b.pdf", 4, 3));

    var result = CoverageFragmentSelector.select(List.of(a, b), null, plan(8), SEED);

    var byDocument = picked(result).stream().collect(Collectors.groupingBy(SourceFragment::documentId, Collectors.counting()));
    assertThat(byDocument).containsEntry(docA, 6L).containsEntry(docB, 2L);
  }

  @Test
  void withinADocumentFragmentsAreSpreadAcrossThePages() {
    var candidates = new DocumentCandidates(docA, fragments(docA, "a.pdf", 10, 1));

    var result = CoverageFragmentSelector.select(List.of(candidates), null, plan(5), SEED);

    assertThat(pages(result)).containsExactlyInAnyOrder(2, 4, 6, 8, 10);
  }

  @Test
  void theFocusTopicPicksWithinEachSegmentIgnoringAccentsAndCase() {
    var list = fragments(docA, "a.pdf", 10, 1);
    var withFocus =
        List.of(
            replaceText(list.get(1), "Los ÍNDICES hash aceleran la búsqueda"),
            replaceText(list.get(7), "Los índices B-tree acelera consultas"));
    var all = new java.util.ArrayList<>(list);
    all.set(1, withFocus.get(0));
    all.set(7, withFocus.get(1));

    var result =
        CoverageFragmentSelector.select(
            List.of(new DocumentCandidates(docA, all)), "indices", plan(5), SEED);

    assertThat(pages(result)).containsExactlyInAnyOrder(2, 4, 6, 8, 10);
  }

  @Test
  void theFocusTopicNeverBreaksTheCoverage() {
    var list = fragments(docA, "a.pdf", 10, 1);
    var all = new java.util.ArrayList<>(list);
    for (int i = 0; i < 4; i++) {
      all.set(i, replaceText(list.get(i), "índices índices índices"));
    }

    var result =
        CoverageFragmentSelector.select(
            List.of(new DocumentCandidates(docA, all)), "índices", plan(5), SEED);

    assertThat(picked(result)).extracting(SourceFragment::pageNumber).doesNotHaveDuplicates();
    assertThat(pages(result)).anyMatch(page -> page > 4);
  }

  @Test
  void shortFocusWordsAreIgnored() {
    var list = fragments(docA, "a.pdf", 4, 1);
    var all = new java.util.ArrayList<>(list);
    all.set(1, replaceText(list.get(1), "de la en el"));

    var result =
        CoverageFragmentSelector.select(
            List.of(new DocumentCandidates(docA, all)), "de la", plan(2), SEED);

    assertThat(pages(result)).containsExactlyInAnyOrder(2, 4);
  }

  @Test
  void aSmallDocumentIsCappedAndTheRestGoesToTheOther() {
    var big = fragment(docB, "b.pdf", 1, 0, "x".repeat(10_000));
    var a = new DocumentCandidates(docA, fragments(docA, "a.pdf", 10, 2));

    var result =
        CoverageFragmentSelector.select(
            List.of(a, new DocumentCandidates(docB, List.of(big))), null, plan(4), SEED);

    var byDocument = picked(result).stream().collect(Collectors.groupingBy(SourceFragment::documentId, Collectors.counting()));
    assertThat(byDocument).containsEntry(docA, 3L).containsEntry(docB, 1L);
  }

  @Test
  void failsInsteadOfInventingQuestionsWhenThereIsNotEnoughMaterial() {
    var candidates = new DocumentCandidates(docA, fragments(docA, "a.pdf", 3, 1));

    assertThatThrownBy(() -> CoverageFragmentSelector.select(List.of(candidates), null, plan(5), SEED))
        .isInstanceOfSatisfying(
            InsufficientMaterialException.class,
            e -> {
              assertThat(e.required()).isEqualTo(5);
              assertThat(e.available()).isEqualTo(3);
            });
  }

  @Test
  void blankAndRepeatedFragmentsDoNotCount() {
    var first = fragment(docA, "a.pdf", 1, 0);
    var second = fragment(docA, "a.pdf", 1, 1);
    var blank = fragment(docA, "a.pdf", 2, 2, "   ");
    var nullText = new SourceFragment(UUID.randomUUID(), docA, "a.pdf", 2, 3, null);
    var candidates = new DocumentCandidates(docA, List.of(first, second, first, blank, nullText));

    assertThatThrownBy(() -> CoverageFragmentSelector.select(List.of(candidates), null, plan(3), SEED))
        .isInstanceOfSatisfying(
            InsufficientMaterialException.class, e -> assertThat(e.available()).isEqualTo(2));
  }

  @Test
  void aDocumentListedTwiceMergesItsFragments() {
    var one = new DocumentCandidates(docA, List.of(fragment(docA, "a.pdf", 1, 0)));
    var two = new DocumentCandidates(docA, List.of(fragment(docA, "a.pdf", 2, 1)));

    var result = CoverageFragmentSelector.select(List.of(one, two), null, plan(2), SEED);

    assertThat(pages(result)).containsExactlyInAnyOrder(1, 2);
  }

  @Test
  void theSameSeedGivesTheSameAssignment() {
    var candidates = new DocumentCandidates(docA, fragments(docA, "a.pdf", 10, 1));

    var first = CoverageFragmentSelector.select(List.of(candidates), null, plan(10), 1L);
    var again = CoverageFragmentSelector.select(List.of(candidates), null, plan(10), 1L);
    var other = CoverageFragmentSelector.select(List.of(candidates), null, plan(10), 2L);

    assertThat(again).isEqualTo(first);
    assertThat(picked(other)).containsExactlyInAnyOrderElementsOf(picked(first));
    assertThat(other).isNotEqualTo(first);
  }

  @Test
  void aCoverPageIsNotUsedWhenThereIsEnoughInformativeMaterial() {
    var cover = fragment(docA, "a.pdf", 1, 0, "Unidad 4 - Programación");
    var body = java.util.stream.IntStream.rangeClosed(2, 6)
        .mapToObj(page -> fragment(docA, "a.pdf", page, 0, informativeText()))
        .toList();
    var all = new java.util.ArrayList<SourceFragment>();
    all.add(cover);
    all.addAll(body);

    var result =
        CoverageFragmentSelector.select(
            List.of(new DocumentCandidates(docA, all)), null, plan(4), SEED,
            new CoverageFragmentSelector.CoverFilter(true, 25));

    assertThat(pages(result)).doesNotContain(1);
  }

  @Test
  void aCoverOnlyDocumentStillProducesThePlanInsteadOfFailing() {
    var cover = fragment(docA, "a.pdf", 1, 0, "Unidad 4 - Programación");

    var result =
        CoverageFragmentSelector.select(
            List.of(new DocumentCandidates(docA, List.of(cover))), null, plan(1), SEED,
            new CoverageFragmentSelector.CoverFilter(true, 25));

    assertThat(picked(result)).containsExactly(cover);
  }

  @Test
  void whenInformativePagesDontCoverThePlanTheLowPagesOnlyFillTheRest() {
    var cover = fragment(docA, "a.pdf", 1, 0, "Unidad 4 - Programación");
    var low = fragment(docA, "a.pdf", 2, 0, "Índice");
    var body = fragment(docA, "a.pdf", 3, 0, informativeText());

    var result =
        CoverageFragmentSelector.select(
            List.of(new DocumentCandidates(docA, List.of(cover, low, body))), null,
            plan(2), SEED, new CoverageFragmentSelector.CoverFilter(true, 25));

    assertThat(pages(result)).doesNotContain(1)
        .contains(3);
  }

  @Test
  void pageOneWithCompleteProseIsNotTreatedAsACover() {
    var first = fragment(docA, "a.pdf", 1, 0,
        "Unidad 4. " + informativeText() + ". " + informativeText() + ".");

    assertThat(CoverageFragmentSelector.isLowInformation(first, 25)).isFalse();
  }

  @Test
  void aCoverPageWithoutSentencesIsLowInformation() {
    var cover = fragment(docA, "a.pdf", 1, 0, "Unidad 4 - Programación - 2026");

    assertThat(CoverageFragmentSelector.isLowInformation(cover, 1)).isTrue();
  }

  private static String informativeText() {
    return "contenido detalle concepto importante tema ejemplo practica ejercicio codigo programa"
        + " sistema proceso metodo tecnica teoria modelo estructura funcion variable clase objeto"
        + " valor resultado analisis diseno desarrollo prueba error solucion algoritmo computadora"
        + " memoria datos entrada salida archivo red servidor cliente";
  }

  private static SourceFragment replaceText(SourceFragment fragment, String text) {
    return new SourceFragment(
        fragment.id(), fragment.documentId(), fragment.documentName(), fragment.pageNumber(), fragment.chunkIndex(), text);
  }
}
