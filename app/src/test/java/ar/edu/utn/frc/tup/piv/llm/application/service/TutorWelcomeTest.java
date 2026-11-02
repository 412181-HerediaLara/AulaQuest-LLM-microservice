package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.RagActiveDocumentQueryPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagDocument;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

class TutorWelcomeTest {
  private final RagActiveDocumentQueryPort documents = mock(RagActiveDocumentQueryPort.class);
  private final TutorWelcome welcome = new TutorWelcome(documents);
  private final UUID course = UUID.randomUUID();

  @Test
  void greetsAndListsEachActiveMaterialOnceInSpanish() {
    when(documents.findActiveByCourse(course)).thenReturn(List.of(
        document("MSI.pdf"), document(" MSI.pdf "), document("Unidad 2.pdf")));

    assertThat(welcome.message(course, "es")).isEqualTo(
        "¡Hola! Te voy a ayudar con este desafío. Este es el material disponible en el curso:"
            + "\n- MSI.pdf\n- Unidad 2.pdf");
  }

  @Test
  void greetsOnlyWhenTheCourseHasAiEnabled() {
    when(documents.findActiveByCourse(course)).thenReturn(List.of(document("MSI.pdf")));
    var guard = mock(CourseAiGuard.class);
    var guarded = new TutorWelcome(documents, java.util.Optional.of(guard));

    when(guard.allows(course)).thenReturn(false);
    assertThat(guarded.message(course, "es")).isNull();
    when(guard.allows(course)).thenReturn(true);
    assertThat(guarded.message(course, "es")).startsWith("¡Hola!");
  }

  @Test
  void greetsInEnglish() {
    when(documents.findActiveByCourse(course)).thenReturn(List.of(document("MSI.pdf")));

    assertThat(welcome.message(course, "EN")).isEqualTo(
        "Hi! I'm here to help you with this challenge. This is the material available in the course:"
            + "\n- MSI.pdf");
  }

  @Test
  void greetsInPortuguese() {
    when(documents.findActiveByCourse(course)).thenReturn(List.of(document("MSI.pdf")));

    assertThat(welcome.message(course, "pt")).isEqualTo(
        "Olá! Vou te ajudar com este desafio. Este é o material disponível no curso:"
            + "\n- MSI.pdf");
    assertThat(welcome.message(course, "PT")).startsWith("Olá!");
  }

  @Test
  void saysSoWhenTheCourseHasNoMaterial() {
    var withoutName = new RagDocument(
        new RagDocument.Identity(UUID.randomUUID(), course, OffsetDateTime.now()), null, null);
    when(documents.findActiveByCourse(course)).thenReturn(List.of(withoutName, document("  ")));

    assertThat(welcome.message(course, null)).isEqualTo(
        "¡Hola! Te voy a ayudar con este desafío. Este curso todavía no tiene material cargado,"
            + " así que te voy a responder sin material de referencia.");
    assertThat(welcome.message(course, "en")).endsWith("so I'll answer without reference material.");
    assertThat(welcome.message(course, "pt")).endsWith("vou responder sem material de referência.");
  }

  @Test
  void namesTheFirstMaterialsAndSummarizesTheRest() {
    var many = new ArrayList<RagDocument>();
    IntStream.rangeClosed(1, TutorWelcome.MAX_LISTED + 3).forEach(i -> many.add(document("m" + i + ".pdf")));
    when(documents.findActiveByCourse(course)).thenReturn(many);

    assertThat(welcome.message(course, "es"))
        .contains("\n- m10.pdf").doesNotContain("m11.pdf").endsWith("\n- y 3 más");
    assertThat(welcome.message(course, "en")).endsWith("\n- and 3 more");
    assertThat(welcome.message(course, "pt")).endsWith("\n- e mais 3");
  }

  @Test
  void requiresTheMaterialQuery() {
    assertThatThrownBy(() -> new TutorWelcome(null)).isInstanceOf(NullPointerException.class);
  }

  @Test
  void filtersMaterialByUnitScopeWhenScopeIsPresent() {
    TutorUnitScope unitScope = mock(TutorUnitScope.class);
    UUID section = UUID.randomUUID();
    RagDocument doc1 = document("Unidad1.pdf");
    RagDocument doc2 = document("Unidad2.pdf");
    when(documents.findActiveByCourse(course)).thenReturn(List.of(doc1, doc2));
    when(unitScope.documentsFor(course, section)).thenReturn(Optional.of(Set.of(doc1.id())));
    when(unitScope.classifyDocuments(course, section)).thenReturn(Optional.of(
        new TutorUnitScope.Classification(Set.of(doc1.id()), Set.of())));

    TutorWelcome scopedWelcome =
        new TutorWelcome(documents, Optional.empty(), Optional.of(unitScope));

    assertThat(scopedWelcome.message(course, section, "es"))
        .contains("Unidad1.pdf")
        .doesNotContain("Unidad2.pdf");
  }

  @Test
  void withoutUnitScopeListsAllCourseMaterials() {
    TutorUnitScope unitScope = mock(TutorUnitScope.class);
    UUID section = UUID.randomUUID();
    RagDocument doc1 = document("Unidad1.pdf");
    RagDocument doc2 = document("Unidad2.pdf");
    when(documents.findActiveByCourse(course)).thenReturn(List.of(doc1, doc2));
    when(unitScope.documentsFor(course, section)).thenReturn(Optional.empty());

    TutorWelcome scopedWelcome =
        new TutorWelcome(documents, Optional.empty(), Optional.of(unitScope));

    assertThat(scopedWelcome.message(course, section, "es"))
        .contains("Unidad1.pdf")
        .contains("Unidad2.pdf");
  }

  @Test
  void saysNoUnitMaterialWhenCourseHasMaterialButNoneInScopeInAllLanguages() {
    TutorUnitScope unitScope = mock(TutorUnitScope.class);
    UUID section = UUID.randomUUID();
    RagDocument doc2 = document("Unidad2.pdf");
    when(documents.findActiveByCourse(course)).thenReturn(List.of(doc2));
    when(unitScope.documentsFor(course, section)).thenReturn(Optional.of(Set.of()));
    when(unitScope.classifyDocuments(course, section)).thenReturn(Optional.of(
        new TutorUnitScope.Classification(Set.of(), Set.of())));

    TutorWelcome scopedWelcome =
        new TutorWelcome(documents, Optional.empty(), Optional.of(unitScope));

    assertThat(scopedWelcome.message(course, section, "es"))
        .isEqualTo("¡Hola! Te voy a ayudar con este desafío. Para esta unidad todavía no tengo material de referencia, así que te voy a responder sin él.");
    assertThat(scopedWelcome.message(course, section, "en"))
        .isEqualTo("Hi! I'm here to help you with this challenge. For this unit I don't have reference material yet, so I'll answer without it.");
    assertThat(scopedWelcome.message(course, section, "pt"))
        .isEqualTo("Olá! Vou te ajudar com este desafio. Para esta unidade ainda não tenho material de referência, então vou responder sem ele.");
  }

  @Test
  void describesOwnEarlierAndWholeCourseMaterialInEachLanguage() {
    TutorUnitScope scope = mock(TutorUnitScope.class);
    UUID section = UUID.randomUUID();
    RagDocument earlier = document("Earlier.pdf");
    RagDocument own = document("Own.pdf");
    when(documents.findActiveByCourse(course)).thenReturn(List.of(earlier, own, document("General.pdf")));
    TutorWelcome scoped = new TutorWelcome(documents, Optional.empty(), Optional.of(scope));
    when(scope.documentsFor(course, section)).thenReturn(Optional.of(Set.of(earlier.id(), own.id())));
    when(scope.classifyDocuments(course, section)).thenReturn(Optional.of(
        new TutorUnitScope.Classification(Set.of(own.id()), Set.of(earlier.id()))));
    assertThat(scoped.message(course, section, "es")).contains("material disponible hasta esta unidad");
    assertThat(scoped.message(course, section, "en")).contains("material available up to this unit");
    assertThat(scoped.message(course, section, "pt")).contains("material disponível até esta unidade");
    RagDocument general = document("General2.pdf");
    when(documents.findActiveByCourse(course)).thenReturn(List.of(earlier, own, general));
    when(scope.documentsFor(course, section)).thenReturn(Optional.of(Set.of(earlier.id(), general.id())));
    when(scope.classifyDocuments(course, section)).thenReturn(Optional.of(
        new TutorUnitScope.Classification(Set.of(), Set.of(earlier.id()))));
    assertThat(scoped.message(course, section, "es")).contains("disponible hasta ahora", "General2.pdf").doesNotContain("Own.pdf");
    assertThat(scoped.message(course, section, "en")).contains("no material of its own");
    assertThat(scoped.message(course, section, "pt")).contains("não tem material próprio");
    when(scope.classifyDocuments(course, section)).thenReturn(Optional.empty());
    assertThat(scoped.message(course, section, "es")).contains("disponible en el curso", "Earlier.pdf").doesNotContain("Own.pdf");
    assertThat(scoped.message(course, section, "en")).contains("available in the course");
    assertThat(scoped.message(course, section, "pt")).contains("disponível no curso");
  }

  @Test
  void generalOnlyUsesCourseIntroAndUnresolvedOwnDoesNotWidenScope() {
    TutorUnitScope scope = mock(TutorUnitScope.class);
    UUID section = UUID.randomUUID();
    RagDocument general = document("General.pdf");
    RagDocument outside = document("Outside.pdf");
    when(documents.findActiveByCourse(course)).thenReturn(List.of(general, outside));
    when(scope.documentsFor(course, section)).thenReturn(Optional.of(Set.of(general.id())));
    when(scope.classifyDocuments(course, section)).thenReturn(Optional.of(
        new TutorUnitScope.Classification(Set.of(), Set.of())));
    TutorWelcome scoped = new TutorWelcome(documents, Optional.empty(), Optional.of(scope));

    assertThat(scoped.message(course, section, "en"))
        .contains("available in the course", "General.pdf")
        .doesNotContain("earlier units", "Outside.pdf");
    when(scope.classifyDocuments(course, section)).thenReturn(Optional.empty());
    assertThat(scoped.message(course, section, "en"))
        .contains("available in the course", "General.pdf").doesNotContain("Outside.pdf");
  }

  private RagDocument document(String name) {
    return new RagDocument(
        new RagDocument.Identity(UUID.randomUUID(), course, OffsetDateTime.now()),
        new RagDocument.Metadata(name, 1L, 1, 1, ""),
        null);
  }
}
