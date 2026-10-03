package ar.edu.utn.frc.tup.piv.llm.adapter.out.generator;

import static ar.edu.utn.frc.tup.piv.llm.domain.generator.GeneratorFixtures.fragment;
import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.domain.generator.MaterialDocument;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class InMemoryGeneratorMaterialAdapterTest {

  private final InMemoryGeneratorMaterialAdapter material = new InMemoryGeneratorMaterialAdapter();
  private final UUID cohort = UUID.randomUUID();
  private final UUID otherCohort = UUID.randomUUID();
  private final MaterialDocument doc = new MaterialDocument(UUID.randomUUID(), "a.pdf", 5);

  @Test
  void onlyActiveDocumentsOfTheCohortAreOffered() {
    var foreign = new MaterialDocument(UUID.randomUUID(), "x.pdf", 3);
    var retired = new MaterialDocument(UUID.randomUUID(), "r.pdf", 3);
    material.addDocument(cohort, doc);
    material.addDocument(otherCohort, foreign);
    material.addDocument(cohort, retired);
    material.retire(retired.id());

    var result =
        material.activeDocuments(
            cohort, List.of(doc.id(), foreign.id(), retired.id(), UUID.randomUUID()));

    assertThat(result).containsExactly(doc);
  }

  @Test
  void fragmentsAreFilteredByPageRange() {
    material.addDocument(cohort, doc);
    for (int page = 1; page <= 5; page++) {
      material.addFragment(fragment(doc.id(), "a.pdf", page, page));
    }

    var result = material.fragments(cohort, doc.id(), 2, 4);

    assertThat(result).extracting(f -> f.pageNumber()).containsExactly(2, 3, 4);
  }

  @Test
  void retiredForeignOrUnknownDocumentsOfferNoFragments() {
    material.addDocument(cohort, doc);
    material.addFragment(fragment(doc.id(), "a.pdf", 1, 1));

    assertThat(material.fragments(otherCohort, doc.id(), 1, 5)).isEmpty();
    assertThat(material.fragments(cohort, UUID.randomUUID(), 1, 5)).isEmpty();

    material.retire(doc.id());

    assertThat(material.fragments(cohort, doc.id(), 1, 5)).isEmpty();
  }

  @Test
  void retiringAnUnknownDocumentDoesNothing() {
    material.retire(UUID.randomUUID());

    assertThat(material.activeDocuments(cohort, List.of(doc.id()))).isEmpty();
  }

  @Test
  void aFragmentCanBeAddedBeforeItsDocument() {
    material.addFragment(fragment(doc.id(), "a.pdf", 1, 1));
    material.addDocument(cohort, doc);

    assertThat(material.fragments(cohort, doc.id(), 1, 5)).hasSize(1);
  }

  @Test
  void usedFragmentsArePerCohortAndReturnedAsACopy() {
    var used = UUID.randomUUID();
    material.markUsed(cohort, used);

    assertThat(material.usedFragmentIds(cohort)).containsExactly(used);
    assertThat(material.usedFragmentIds(otherCohort)).isEmpty();
  }
}
