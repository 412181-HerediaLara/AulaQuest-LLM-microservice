package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.JdbcAgentChat;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AgentChatConversationPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AgentChatPort;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** Conversaciones del cuaderno (V272) con Postgres real: cada una guarda su propio historial, la de
 * por defecto sigue siendo la de los mensajes sin conversación y ninguna se ve entre alumnos. */
@DisplayName("Conversaciones del cuaderno del alumno")
class AgentChatConversationsIT extends AbstractIntegrationIT {
  private static final OffsetDateTime T0 = OffsetDateTime.of(2026, 11, 16, 12, 0, 0, 0, ZoneOffset.UTC);

  @Autowired AgentChatConversationPort conversations;
  @Autowired JdbcAgentChat chats;

  private final UUID course = UUID.randomUUID();
  private final UUID student = UUID.randomUUID();

  private AgentChatPort.NewTurn turn(String question, int minute) {
    return new AgentChatPort.NewTurn(UUID.randomUUID(), question, T0.plusMinutes(minute),
        new AgentChatPort.Answer("re: " + question, "material", List.of(), T0.plusMinutes(minute)), "req", null);
  }

  private void save(String question, int minute, UUID conversation) {
    if (conversation == null) {
      chats.save(course, student, turn(question, minute));
    } else {
      chats.save(course, student, conversation, turn(question, minute));
    }
  }

  private List<String> contents(UUID conversation) {
    return chats.recent(course, student, conversation, 10).stream().map(AgentChatPort.Message::content).toList();
  }

  @Test
  void eachConversationKeepsItsOwnHistoryAndTheDefaultOneIsUntouched() {
    var parcial = conversations.create(course, student, "Parcial 1");
    var final_ = conversations.create(course, student, "Final");
    save("por defecto", 0, null);
    save("del parcial", 1, parcial.id());
    save("del final", 2, final_.id());

    assertThat(contents(parcial.id())).containsExactly("del parcial", "re: del parcial");
    assertThat(contents(final_.id())).containsExactly("del final", "re: del final");
    assertThat(contents(null)).containsExactly("por defecto", "re: por defecto");
    assertThat(chats.recent(course, student, 10)).extracting(AgentChatPort.Message::content)
        .containsExactly("por defecto", "re: por defecto");
  }

  @Test
  void aTurnMovesItsConversationToTheTopOfTheList() {
    var first = conversations.create(course, student, "Primera");
    var second = conversations.create(course, student, "Segunda");
    assertThat(conversations.list(course, student)).extracting(AgentChatConversationPort.Conversation::id)
        .containsExactly(second.id(), first.id());

    // Un turno posterior a la creación de ambas: el reloj real, no el de las fixtures.
    chats.save(course, student, first.id(), new AgentChatPort.NewTurn(UUID.randomUUID(), "hola",
        OffsetDateTime.now().plusHours(1),
        new AgentChatPort.Answer("re: hola", "material", List.of(), OffsetDateTime.now().plusHours(1)), "req", null));

    assertThat(conversations.list(course, student)).extracting(AgentChatConversationPort.Conversation::id)
        .containsExactly(first.id(), second.id());
  }

  @Test
  void aConversationBelongsToItsStudentAndCourseOnly() {
    var mine = conversations.create(course, student, "Mía");
    UUID other = UUID.randomUUID();

    assertThat(conversations.exists(mine.id(), course, student)).isTrue();
    assertThat(conversations.exists(mine.id(), course, other)).isFalse();
    assertThat(conversations.exists(mine.id(), UUID.randomUUID(), student)).isFalse();
    assertThat(conversations.list(course, other)).isEmpty();
    assertThat(conversations.rename(mine.id(), course, other, "Robada")).isEmpty();
    assertThat(conversations.delete(mine.id(), course, other)).isFalse();
    assertThat(conversations.list(course, student)).extracting(AgentChatConversationPort.Conversation::title)
        .containsExactly("Mía");
  }

  @Test
  void renamingChangesOnlyTheTitle() {
    var created = conversations.create(course, student, "Vieja");

    var renamed = conversations.rename(created.id(), course, student, "Nueva").orElseThrow();

    assertThat(renamed.title()).isEqualTo("Nueva");
    assertThat(renamed.id()).isEqualTo(created.id());
    assertThat(conversations.rename(UUID.randomUUID(), course, student, "x")).isEmpty();
  }

  @Test
  void deletingAConversationDeletesItsMessagesButNotTheOthers() {
    var doomed = conversations.create(course, student, "A borrar");
    save("se va", 1, doomed.id());
    save("se queda", 2, null);

    assertThat(conversations.delete(doomed.id(), course, student)).isTrue();

    assertThat(conversations.exists(doomed.id(), course, student)).isFalse();
    assertThat(contents(doomed.id())).isEmpty();
    assertThat(contents(null)).containsExactly("se queda", "re: se queda");
    assertThat(conversations.delete(doomed.id(), course, student)).isFalse();
  }

  @Test
  void clearingTheChatDeletesOnlyTheMessagesOfThatConversationOfThatStudent() {
    var parcial = conversations.create(course, student, "Parcial");
    var other = conversations.create(course, student, "Final");
    UUID someoneElse = UUID.randomUUID();
    save("por defecto", 0, null);
    save("del parcial", 1, parcial.id());
    save("del final", 2, other.id());
    chats.save(course, someoneElse, turn("de otro alumno", 3));

    assertThat(chats.deleteMessages(course, student, parcial.id())).isEqualTo(2);

    assertThat(contents(parcial.id())).isEmpty();
    assertThat(contents(other.id())).containsExactly("del final", "re: del final");
    assertThat(contents(null)).containsExactly("por defecto", "re: por defecto");
    assertThat(conversations.exists(parcial.id(), course, student)).isTrue();

    assertThat(chats.deleteMessages(course, student, null)).isEqualTo(2);
    assertThat(contents(null)).isEmpty();
    assertThat(chats.recent(course, someoneElse, 10)).hasSize(2);
    assertThat(chats.deleteMessages(course, student, null)).isZero();
  }
}
