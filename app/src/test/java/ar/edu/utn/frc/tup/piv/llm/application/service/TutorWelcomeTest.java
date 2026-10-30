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
        "¡Hola! Te voy a ayudar con este desafío. Para responderte me baso en este material del curso:"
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
        "Hi! I'm here to help you with this challenge. To answer you, I rely on this course material:"
            + "\n- MSI.pdf");
  }

  @Test
  void greetsInPortuguese() {
    when(documents.findActiveByCourse(course)).thenReturn(List.of(document("MSI.pdf")));

    assertThat(welcome.message(course, "pt")).isEqualTo(
        "Olá! Vou te ajudar com este desafio. Para te responder, eu me baseio neste material do curso:"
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

  private RagDocument document(String name) {
    return new RagDocument(
        new RagDocument.Identity(UUID.randomUUID(), course, OffsetDateTime.now()),
        new RagDocument.Metadata(name, 1L, 1, 1, ""),
        null);
  }
}
