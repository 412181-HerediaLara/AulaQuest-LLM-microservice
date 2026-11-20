package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AgentChatConversationPort.Conversation;
import ar.edu.utn.frc.tup.piv.llm.application.service.notebook.NotebookConversationService;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** Conversaciones del cuaderno con Postgres real (V300): todas son iguales,
 * el alumno siempre tiene al menos una y puede fijarlas. */
@DisplayName("Conversaciones del cuaderno: mínimo una y fijadas")
class NotebookConversationsIT extends AbstractIntegrationIT {
  @Autowired NotebookConversationService conversations;
  @Autowired ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.JdbcAgentChat chats;

  private final UUID course = UUID.randomUUID();
  private final CallerIdentity student = CallerIdentity.ofUser(UUID.randomUUID(), "req-it", null);

  @Test
  void aStudentWithoutConversationsGetsOneAndTheSameOneIsUsedWithoutChoosing() {
    List<Conversation> listed = conversations.list(course, student);

    assertThat(listed).singleElement().extracting(Conversation::title).isEqualTo("Nueva conversación");
    assertThat(conversations.resolve(course, student, null)).isEqualTo(listed.get(0).id());
    assertThat(conversations.list(course, student)).hasSize(1);
  }

  @Test
  void deletingTheLastConversationLeavesANewEmptyOne() {
    UUID only = conversations.resolve(course, student, null);

    conversations.delete(course, student, only);

    List<Conversation> listed = conversations.list(course, student);
    assertThat(listed).singleElement().satisfies(left -> assertThat(left.id()).isNotEqualTo(only));
  }

  @Test
  void pinningKeepsWhenItWasPinnedAndDoesNotMoveTheConversation() {
    var conversation = conversations.create(course, student, "Parcial");

    var pinned = conversations.pin(course, student, conversation.id(), true);
    var again = conversations.pin(course, student, conversation.id(), true);
    var unpinned = conversations.pin(course, student, conversation.id(), false);

    assertThat(pinned.pinnedAt()).isNotNull();
    assertThat(again.pinnedAt()).isEqualTo(pinned.pinnedAt());
    assertThat(again.updatedAt()).isEqualTo(conversation.updatedAt());
    assertThat(unpinned.pinnedAt()).isNull();
  }

  @Test
  void aConversationOfAnotherStudentCannotBePinnedNorChosen() {
    var mine = conversations.create(course, student, "Mía");
    var other = CallerIdentity.ofUser(UUID.randomUUID(), "req-it", null);

    assertThatThrownBy(() -> conversations.pin(course, other, mine.id(), true)).isInstanceOf(CodedException.class);
    assertThatThrownBy(() -> conversations.resolve(course, other, mine.id())).isInstanceOf(CodedException.class);
  }

  @Test
  void whatAnOlderVersionLeavesWithoutConversationMovesToTheMostRecentOne() {
    UUID recent = conversations.resolve(course, student, null);
    var at = java.time.OffsetDateTime.now();
    // Así escribe una versión anterior durante un deploy escalonado: sin conversación.
    chats.save(course, student.delegatedUserId(), new ar.edu.utn.frc.tup.piv.llm.application.port.out.AgentChatPort.NewTurn(
        UUID.randomUUID(), "suelta", at,
        new ar.edu.utn.frc.tup.piv.llm.application.port.out.AgentChatPort.Answer("re: suelta", "material", List.of(), at),
        "req-it", null));

    assertThat(conversations.resolve(course, student, null)).isEqualTo(recent);
    assertThat(chats.recent(course, student.delegatedUserId(), recent, 10))
        .extracting(ar.edu.utn.frc.tup.piv.llm.application.port.out.AgentChatPort.Message::content)
        .containsExactly("suelta", "re: suelta");
    assertThat(chats.recent(course, student.delegatedUserId(), 10)).isEmpty();
  }

  @Test
  void twoRequestsAtOnceCreateASingleConversation() throws Exception {
    var pool = Executors.newFixedThreadPool(4);
    try {
      List<Future<UUID>> results = new ArrayList<>();
      var bound = ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext.propagateCurrent(
          () -> conversations.resolve(course, student, null));
      Callable<UUID> resolve = bound::get;
      for (int i = 0; i < 4; i++) {
        results.add(pool.submit(resolve));
      }
      UUID first = results.get(0).get();
      for (Future<UUID> result : results) {
        assertThat(result.get()).isEqualTo(first);
      }
    } finally {
      pool.shutdownNow();
    }
    assertThat(conversations.list(course, student)).hasSize(1);
  }
}
