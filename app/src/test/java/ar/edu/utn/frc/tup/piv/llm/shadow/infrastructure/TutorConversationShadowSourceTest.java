package ar.edu.utn.frc.tup.piv.llm.shadow.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ConversationRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.MessageRepository;
import ar.edu.utn.frc.tup.piv.llm.domain.tutor.Conversation;
import ar.edu.utn.frc.tup.piv.llm.domain.tutor.Message;
import ar.edu.utn.frc.tup.piv.llm.shadow.domain.ShadowRun;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class TutorConversationShadowSourceTest {

  private final ConversationRepository conversations = mock(ConversationRepository.class);
  private final MessageRepository messages = mock(MessageRepository.class);
  private final ObjectMapper mapper = new ObjectMapper();
  private final TutorConversationShadowSource source =
      new TutorConversationShadowSource(conversations, messages, mapper);

  @Test
  @DisplayName("Filtra correctamente guardrail_input, guardrail_output, unavailable y acepta null y model")
  void filtersMessagesByOriginCorrectly() {
    UUID courseId = UUID.randomUUID();
    UUID convId = UUID.randomUUID();
    var conversation = Conversation.nueva(courseId, UUID.randomUUID(), UUID.randomUUID(), "Mi desafío");
    var shadowRun =
        new ShadowRun(
            new ShadowRun.Identity(UUID.randomUUID(), courseId, UUID.randomUUID(), OffsetDateTime.now()),
            new ShadowRun.Configuration(UUID.randomUUID(), UUID.randomUUID(), ShadowRun.Source.TUTOR_CONVERSATIONS, null),
            new ShadowRun.Sampling(5, 0.2),
            new ShadowRun.Status(ShadowRun.State.RUNNING, 0, null, null, OffsetDateTime.now(), null));

    when(conversations.find(null, courseId)).thenReturn(List.of(conversation));

    // Turno 1: Alumno regular (origen null) -> PASA
    Message m1 = Message.deAlumno(convId, "Hola tutor", UUID.randomUUID(), "t1");

    // Turno 2: Tutor regular legado o RAG (origen null) -> PASA
    Message m2 = new Message(UUID.randomUUID(), convId, Message.ROL_TUTOR, "¿Cómo estás?", OffsetDateTime.now());

    // Turno 3: Alumno marcado como guardrail_input -> EXCLUIDO
    Message m3 =
        new Message(
            new Message.Core(UUID.randomUUID(), convId, Message.ROL_ALUMNO, "hack", OffsetDateTime.now()),
            new Message.Audit(UUID.randomUUID(), "t2", Message.ORIGEN_GUARDARRAIL_ENTRADA),
            Message.Execution.EMPTY);

    // Turno 4: Tutor reemplazo guardrail_output -> EXCLUIDO
    Message m4 =
        Message.deTutor(
            convId,
            "No puedo darte código",
            Message.ORIGEN_GUARDARRAIL_SALIDA,
            new Message.AuditMetadata(null, null, null, null, 0L, Message.INCIDENTE_FUGA_SOLUCION));

    // Turno 5: Tutor unavailable -> EXCLUIDO
    Message m5 =
        Message.deTutor(
            convId,
            "Servicio caído",
            Message.ORIGEN_NO_DISPONIBLE,
            new Message.AuditMetadata(null, null, null, null, 0L, Message.INCIDENTE_PROVEEDOR_NO_DISPONIBLE));

    // Turno 6: Tutor con modelo legítimo -> PASA
    Message m6 =
        Message.deTutor(
            convId,
            "Revisá el caso base",
            Message.ORIGEN_MODELO,
            new Message.AuditMetadata(null, null, "gpt-4o", "v1", 100L, null));

    when(messages.findByConversationId(conversation.id()))
        .thenReturn(List.of(m1, m2, m3, m4, m5, m6));

    var samples = source.load(shadowRun);

    assertThat(samples).hasSize(1);
    var sample = samples.get(0);
    assertThat(sample.transcript()).hasSize(3); // m1, m2, m6
    assertThat(sample.transcript().get(0).get("role").asText()).isEqualTo("STUDENT");
    assertThat(sample.transcript().get(0).get("content").asText()).isEqualTo("Hola tutor");
    assertThat(sample.transcript().get(1).get("role").asText()).isEqualTo("TUTOR");
    assertThat(sample.transcript().get(1).get("content").asText()).isEqualTo("¿Cómo estás?");
    assertThat(sample.transcript().get(2).get("role").asText()).isEqualTo("TUTOR");
    assertThat(sample.transcript().get(2).get("content").asText()).isEqualTo("Revisá el caso base");
  }

  @Test
  @DisplayName("Omite conversaciones con menos de 2 mensajes válidos")
  void omitsConversationsWithFewerThanTwoValidMessages() {
    UUID courseId = UUID.randomUUID();
    var conversation = Conversation.nueva(courseId, UUID.randomUUID(), UUID.randomUUID(), "Desafío");
    var shadowRun =
        new ShadowRun(
            new ShadowRun.Identity(UUID.randomUUID(), courseId, UUID.randomUUID(), OffsetDateTime.now()),
            new ShadowRun.Configuration(UUID.randomUUID(), UUID.randomUUID(), ShadowRun.Source.TUTOR_CONVERSATIONS, null),
            new ShadowRun.Sampling(5, 0.2),
            new ShadowRun.Status(ShadowRun.State.RUNNING, 0, null, null, OffsetDateTime.now(), null));

    when(conversations.find(null, courseId)).thenReturn(List.of(conversation));

    // Solo 1 mensaje válido (el otro es guardrail_output)
    Message m1 = Message.deAlumno(conversation.id(), "¿Ayuda?", UUID.randomUUID(), "t1");
    Message m2 =
        Message.deTutor(
            conversation.id(),
            "fuga",
            Message.ORIGEN_GUARDARRAIL_SALIDA,
            new Message.AuditMetadata(null, null, null, null, 0L, Message.INCIDENTE_FUGA_SOLUCION));

    when(messages.findByConversationId(conversation.id())).thenReturn(List.of(m1, m2));

    var samples = source.load(shadowRun);
    assertThat(samples).isEmpty();
  }
}
