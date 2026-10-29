package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.exception.ResourceNotFoundException;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import ar.edu.utn.frc.tup.piv.llm.domain.tutor.Message;
import ar.edu.utn.frc.tup.piv.llm.support.FixedOrganizationScope;
import ar.edu.utn.frc.tup.piv.llm.support.TestOrganization;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

class MessageRepositoryTest {

  @Test
  @DisplayName("save: ejecuta el INSERT con todos los campos del mensaje")
  void saveInsertsAllFields() {
    JdbcTemplate jdbc = mock(JdbcTemplate.class);
    MessageRepository repository = new MessageRepository(jdbc, new FixedOrganizationScope());

    UUID id = UUID.randomUUID();
    UUID conversationId = UUID.randomUUID();
    UUID attemptId = UUID.randomUUID();
    OffsetDateTime now = OffsetDateTime.now();
    Message message =
        new Message(
            new Message.Core(id, conversationId, "alumno", "¿Cómo resuelvo este problema?", now),
            new Message.Audit(attemptId, "trace-1", "model"),
            new Message.Execution("test-model", "v1", 100L, null));

    when(jdbc.update(any(String.class), any(Object[].class))).thenReturn(1);

    Message saved = repository.save(message);

    assertThat(saved).isEqualTo(message);
    verify(jdbc)
        .update(
            contains("insert into llm.messages"),
            eq(id),
            eq("alumno"),
            eq("¿Cómo resuelvo este problema?"),
            eq(now),
            eq(attemptId),
            eq("trace-1"),
            eq("model"),
            eq("test-model"),
            eq("v1"),
            eq(100L),
            eq((String) null),
            eq(conversationId),
            eq(TestOrganization.ID));
  }

  @Test
  void saveDerivesOrganizationFromExistingConversationForServiceCaller() {
    JdbcTemplate jdbc = mock(JdbcTemplate.class);
    OrganizationScopeContext scope = new OrganizationScopeContext("on");
    MessageRepository repository = new MessageRepository(jdbc, scope);
    UUID organizationId = UUID.randomUUID();
    UUID conversationId = UUID.randomUUID();
    Message message =
        new Message(
            UUID.randomUUID(), conversationId, "alumno", "hola", OffsetDateTime.now());
    when(jdbc.queryForList(
            contains("select organization_id"), eq(UUID.class), eq(conversationId)))
        .thenReturn(List.of(organizationId));
    when(jdbc.update(any(String.class), any(Object[].class))).thenReturn(1);

    try (var binding = scope.bindRequest("service", null)) {
      assertThat(repository.save(message)).isEqualTo(message);
    }

    verify(jdbc).queryForList(
        contains("select organization_id"), eq(UUID.class), eq(conversationId));
    verify(jdbc)
        .update(
            contains("where c.id = ? and c.organization_id is not distinct from coalesce(?::uuid, c.organization_id)"),
            eq(message.id()),
            eq("alumno"),
            eq("hola"),
            eq(message.timestamp()),
            eq(null),
            eq(null),
            eq(null),
            eq(null),
            eq(null),
            eq(null),
            eq(null),
            eq(conversationId),
            eq(organizationId));
  }

  @Test
  void saveForUnknownServiceConversationReturnsNotFound() {
    JdbcTemplate jdbc = mock(JdbcTemplate.class);
    OrganizationScopeContext scope = new OrganizationScopeContext("on");
    MessageRepository repository = new MessageRepository(jdbc, scope);
    UUID conversationId = UUID.randomUUID();
    Message message =
        new Message(
            UUID.randomUUID(), conversationId, "alumno", "hola", OffsetDateTime.now());
    when(jdbc.queryForList(
            contains("select organization_id"), eq(UUID.class), eq(conversationId)))
        .thenReturn(List.of());

    try (var binding = scope.bindRequest("service", null)) {
      assertThatThrownBy(() -> repository.save(message))
          .isInstanceOf(ResourceNotFoundException.class);
    }
  }

  @Test
  @DisplayName("findByConversationId: filtra por organización y ordena cronológicamente")
  @SuppressWarnings("unchecked")
  void findByConversationIdQueriesChronologically() {
    JdbcTemplate jdbc = mock(JdbcTemplate.class);
    MessageRepository repository = new MessageRepository(jdbc, new FixedOrganizationScope());

    UUID conversationId = UUID.randomUUID();
    Message m1 =
        new Message(UUID.randomUUID(), conversationId, "alumno", "hola", OffsetDateTime.now());
    Message m2 =
        new Message(
            UUID.randomUUID(),
            conversationId,
            "tutor",
            "¡Hola! ¿En qué te ayudo?",
            OffsetDateTime.now());

    when(jdbc.query(
            contains("where m.conversation_id = ? and c.organization_id is not distinct from coalesce(?::uuid, c.organization_id) order by m.created_at asc"),
            any(RowMapper.class),
            eq(conversationId),
            eq(TestOrganization.ID)))
        .thenReturn(List.of(m1, m2));

    List<Message> messages = repository.findByConversationId(conversationId);

    assertThat(messages).containsExactly(m1, m2);
    verify(jdbc)
        .query(
            contains("where m.conversation_id = ? and c.organization_id is not distinct from coalesce(?::uuid, c.organization_id) order by m.created_at asc"),
            any(RowMapper.class),
            eq(conversationId),
            eq(TestOrganization.ID));
  }

  @Test
  @DisplayName("findRecentByConversationId: consulta subconsulta con limit")
  @SuppressWarnings("unchecked")
  void findRecentByConversationIdQueriesWithLimit() {
    JdbcTemplate jdbc = mock(JdbcTemplate.class);
    MessageRepository repository = new MessageRepository(jdbc, new FixedOrganizationScope());
    UUID convId = UUID.randomUUID();
    when(jdbc.query(
            contains("where m.conversation_id = ? and c.organization_id is not distinct from coalesce(?::uuid, c.organization_id)"),
            any(RowMapper.class),
            eq(convId),
            eq(TestOrganization.ID),
            eq(5)))
        .thenReturn(List.of());

    repository.findRecentByConversationId(convId, 5);

    verify(jdbc)
        .query(
            contains("limit ?"),
            any(RowMapper.class),
            eq(convId),
            eq(TestOrganization.ID),
            eq(5));
  }

  @Test
  @DisplayName("findByAttemptId: consulta por attempt_id")
  @SuppressWarnings("unchecked")
  void findByAttemptIdQueriesByAttempt() {
    JdbcTemplate jdbc = mock(JdbcTemplate.class);
    MessageRepository repository = new MessageRepository(jdbc, new FixedOrganizationScope());
    UUID attemptId = UUID.randomUUID();
    when(jdbc.query(
            contains("where m.attempt_id = ? and c.organization_id is not distinct from coalesce(?::uuid, c.organization_id)"),
            any(RowMapper.class),
            eq(attemptId),
            eq(TestOrganization.ID)))
        .thenReturn(List.of());

    repository.findByAttemptId(attemptId);

    verify(jdbc)
        .query(
            contains("where m.attempt_id = ? and c.organization_id is not distinct from coalesce(?::uuid, c.organization_id)"),
            any(RowMapper.class),
            eq(attemptId),
            eq(TestOrganization.ID));
  }

  @Test
  @DisplayName("countValidStudentMessagesForChallenge: ejecuta query con join")
  void countValidStudentMessagesForChallengeExecutesQuery() {
    JdbcTemplate jdbc = mock(JdbcTemplate.class);
    MessageRepository repository = new MessageRepository(jdbc, new FixedOrganizationScope());
    UUID learnerId = UUID.randomUUID();
    UUID challengeId = UUID.randomUUID();
    when(jdbc.queryForObject(
            contains("select count(m.id)"),
            eq(Long.class),
            eq(TestOrganization.ID),
            eq(learnerId),
            eq(challengeId)))
        .thenReturn(3L);

    long count = repository.countValidStudentMessagesForChallenge(learnerId, null, challengeId, null);

    assertThat(count).isEqualTo(3L);
  }
}
