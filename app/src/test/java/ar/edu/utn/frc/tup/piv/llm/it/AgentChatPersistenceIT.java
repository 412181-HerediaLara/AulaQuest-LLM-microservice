package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.JdbcAgentChat;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.MaterialSectionRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.RagDocumentRepository;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AgentChatPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.RagMaterialDocumentPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.MaterialPlacement;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagDocument;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/** Integración real (Postgres + Flyway) del chat 1 a 1 del agente: el
 * historial de V212 y los documentos que un alumno tiene disponibles. */
class AgentChatPersistenceIT extends AbstractIntegrationIT {
  @Autowired JdbcAgentChat chats;
  @Autowired MaterialSectionRepository sections;
  @Autowired RagDocumentRepository documents;
  @Autowired JdbcTemplate jdbc;

  private static final OffsetDateTime T0 = OffsetDateTime.of(2026, 11, 5, 12, 0, 0, 0, ZoneOffset.UTC);

  private static AgentChatPort.NewTurn turn(UUID key, String question, String reply, int minute) {
    return new AgentChatPort.NewTurn(key, question, T0.plusMinutes(minute),
        new AgentChatPort.Answer(reply, "material",
            List.of(new AgentChatPort.Citation(UUID.randomUUID(), "Apunte.pdf", 3, "extracto")), T0.plusMinutes(minute)),
        "req-" + minute, null);
  }

  @Test
  void aTurnIsSavedOnceAndTheHistoryReadsOldestFirstPerStudentAndCourse() {
    UUID course = UUID.randomUUID();
    UUID student = UUID.randomUUID();
    UUID key = UUID.randomUUID();

    var saved = chats.save(course, student, turn(key, "¿Qué es un bucle?", "Un bucle repite...", 0));
    chats.save(course, student, turn(UUID.randomUUID(), "¿Y un for?", "Un for...", 1));
    chats.save(UUID.randomUUID(), student, turn(UUID.randomUUID(), "Otro curso", "Otra respuesta", 2));
    var repeated = chats.save(course, student, turn(key, "¿Qué es un bucle?", "Otra respuesta", 3));

    assertThat(saved.question().role()).isEqualTo(AgentChatPort.STUDENT);
    assertThat(saved.reply().kind()).isEqualTo("material");
    assertThat(saved.reply().citations()).extracting(AgentChatPort.Citation::documentName)
        .containsExactly("Apunte.pdf");
    assertThat(repeated.reply().content()).isEqualTo("Un bucle repite...");
    assertThat(chats.recent(course, student, 10)).extracting(AgentChatPort.Message::content)
        .containsExactly("¿Qué es un bucle?", "Un bucle repite...", "¿Y un for?", "Un for...");
    assertThat(chats.recent(course, student, 2)).extracting(AgentChatPort.Message::content)
        .containsExactly("¿Y un for?", "Un for...");
    assertThat(chats.recent(course, UUID.randomUUID(), 10)).isEmpty();
    assertThat(chats.turn(course, student, UUID.randomUUID())).isEmpty();
  }

  @Test
  void aStudentOnlyGetsCourseMaterialOfAvailableSectionsOrOfTheCohort() {
    UUID cohort = UUID.randomUUID();
    UUID available = UUID.randomUUID();
    UUID locked = UUID.randomUUID();
    UUID inAvailable = linked(cohort, "cnt-available", true);
    sections.putPlacement(cohort, "cnt-available", new MaterialPlacement(available, available, 1));
    UUID inLocked = linked(cohort, "cnt-locked", true);
    sections.putPlacement(cohort, "cnt-locked", new MaterialPlacement(locked, locked, 2));
    UUID ofCohort = linked(cohort, "cnt-cohort", true);
    sections.putPlacement(cohort, "cnt-cohort", new MaterialPlacement(null, null, null));
    UUID withoutKnownSection = linked(cohort, "cnt-unknown", true);
    UUID inactiveLink = linked(cohort, "cnt-inactive", false);
    sections.putPlacement(cohort, "cnt-inactive", new MaterialPlacement(available, available, 1));
    UUID direct = document(cohort, "directo");
    UUID unlinkedInAvailable = document(cohort, "unlinked-available");
    jdbc.update("update llm.rag_documents set content_id = ? where id = ?", "unlinked-available",
        unlinkedInAvailable);
    sections.put(cohort, "unlinked-available", available);

    assertThat(sections.studentDocuments(cohort, Set.of(available)))
        .containsExactlyInAnyOrder(inAvailable, ofCohort, unlinkedInAvailable)
        .doesNotContain(inLocked, withoutKnownSection, inactiveLink, direct);
    assertThat(sections.studentDocuments(cohort, Set.of())).containsExactly(ofCohort);
  }

  private UUID linked(UUID cohort, String contentId, boolean active) {
    UUID id = document(cohort, contentId);
    documents.linkMaterial(cohort, contentId, id, active,
        new RagMaterialDocumentPort.MaterialMetadata(contentId + ".pdf", null, null));
    return id;
  }

  private UUID document(UUID cohort, String name) {
    UUID id = UUID.randomUUID();
    documents.save(new RagDocument(
        new RagDocument.Identity(id, cohort, OffsetDateTime.now()),
        new RagDocument.Metadata(name + ".pdf", 100, 1, 1, "preview"),
        new RagDocument.Lifecycle(true)), "pdf".getBytes());
    return id;
  }
}
