package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.RagActiveDocumentQueryPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagDocument;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class TutorMaterialsTest {
  @Test
  void scopeAndSelectionNeverExpandAvailableDocuments() {
    var documents = mock(RagActiveDocumentQueryPort.class);
    var scope = mock(TutorUnitScope.class);
    UUID course = UUID.randomUUID();
    UUID section = UUID.randomUUID();
    UUID one = UUID.randomUUID();
    UUID two = UUID.randomUUID();
    UUID unnamed = UUID.randomUUID();
    when(documents.findActiveByCourse(course)).thenReturn(List.of(doc(one, "a.pdf"),
        doc(two, "a.pdf"), doc(unnamed, " ")));
    var service = new TutorMaterials(documents, Optional.of(scope));
    when(scope.documentsFor(course, section)).thenReturn(Optional.empty());
    assertEquals(List.of(new TutorMaterials.Item(one, "a.pdf"), new TutorMaterials.Item(two, "a.pdf")),
        service.list(course, section));
    when(scope.documentsFor(course, section)).thenReturn(Optional.of(Set.of(one, unnamed)));
    assertEquals(Set.of(one), service.resolve(course, section, List.of(one, two, unnamed)));
    assertThrows(RuntimeException.class, () -> service.resolve(course, section, List.of(two)));
    assertEquals(2, service.list(course, null).size());
  }

  @Test
  void fingerprintIgnoresOrderAndDuplicatesButDistinguishesSelections() {
    var identity = new TutorInteractionService.Request.Identity(UUID.randomUUID(), UUID.randomUUID(),
        UUID.randomUUID(), UUID.randomUUID());
    var content = new TutorInteractionService.Request.Content("pregunta", null);
    var safety = new TutorInteractionService.Request.Safety("low", null);
    UUID one = UUID.randomUUID();
    UUID two = UUID.randomUUID();
    var legacy = new TutorInteractionService.Request(identity, content, safety);
    var selected = new TutorInteractionService.Request(identity, content, safety, List.of(one, two));
    var reordered = new TutorInteractionService.Request(identity, content, safety, List.of(two, one, one));
    assertEquals(selected.fingerprint(), reordered.fingerprint());
    assertNotEquals(legacy.fingerprint(), selected.fingerprint());
    assertNotEquals(selected.fingerprint(),
        new TutorInteractionService.Request(identity, content, safety, List.of(one)).fingerprint());
  }

  @Test
  void fingerprintWithoutSelectionMatchesPreviousFormula() throws Exception {
    var identity = new TutorInteractionService.Request.Identity(UUID.randomUUID(), UUID.randomUUID(),
        UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID());
    var conversation = UUID.randomUUID();
    var request = new TutorInteractionService.Request(identity,
        new TutorInteractionService.Request.Content("pregunta", conversation),
        new TutorInteractionService.Request.Safety("low", null));
    String canonical = identity.attemptId() + "|" + identity.challengeId() + "|" + identity.courseCohortId()
        + "|" + identity.learnerId() + "|pregunta|low|" + conversation + "|" + identity.courseSectionId();
    String expected = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
        .digest(canonical.getBytes(StandardCharsets.UTF_8)));
    assertEquals(expected, request.fingerprint());
  }

  private RagDocument doc(UUID id, String name) {
    return new RagDocument(new RagDocument.Identity(id, UUID.randomUUID(), null),
        new RagDocument.Metadata(name, 0, 0, 0, null), new RagDocument.Lifecycle(true));
  }
}
