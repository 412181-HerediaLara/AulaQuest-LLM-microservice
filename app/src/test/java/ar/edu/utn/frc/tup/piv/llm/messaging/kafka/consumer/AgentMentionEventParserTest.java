package ar.edu.utn.frc.tup.piv.llm.messaging.kafka.consumer;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.application.service.agent.MentionSource;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class AgentMentionEventParserTest {
  private final ObjectMapper mapper = new ObjectMapper();

  private ObjectNode valid(String contextType) {
    ObjectNode payload = mapper.createObjectNode();
    payload.put("request_id", UUID.randomUUID().toString());
    payload.put("course_cohort_id", UUID.randomUUID().toString());
    payload.put("context_type", contextType);
    payload.put("context_id", "post-1");
    payload.put("message_id", "answer-1");
    payload.put("sender_user_id", UUID.randomUUID().toString());
    payload.put("sender_role", "teacher");
    payload.put("text", "@agente ¿esto está bien?");
    payload.put("mentioned_at", "2026-10-22T10:00:00Z");
    return payload;
  }

  @Test
  void aForumMentionKeepsTheThreadAndTheParentText() {
    ObjectNode payload = valid("FORUM_ANSWER");
    payload.putObject("context").put("thread_title", "TP1").put("parent_text", "La pregunta del post");

    var parsed = AgentMentionEventParser.parse(payload, MentionSource.COMMUNITY_EVENT);

    assertThat(parsed.rejection()).isNull();
    assertThat(parsed.request().context().type()).isEqualTo("FORUM_ANSWER");
    assertThat(parsed.request().context().background().parentText()).isEqualTo("La pregunta del post");
    assertThat(parsed.request().senderRole()).isEqualTo("teacher");
  }

  @Test
  void aMentionWithoutContextHasAnEmptyBackground() {
    var parsed = AgentMentionEventParser.parse(valid("COURSE_CHANNEL"), MentionSource.CHAT_EVENT);

    assertThat(parsed.request().context().background().isEmpty()).isTrue();
  }

  @ParameterizedTest
  @ValueSource(strings = {"request_id", "course_cohort_id", "sender_user_id", "context_id", "message_id", "text",
      "mentioned_at", "context_type", "sender_role"})
  void aMissingRequiredFieldIsRejected(String field) {
    ObjectNode payload = valid("FORUM_POST");
    payload.remove(field);

    assertThat(AgentMentionEventParser.parse(payload, MentionSource.COMMUNITY_EVENT).rejection()).isNotNull();
  }

  @Test
  void idsAndRoleOverTheColumnWidthAreRejected() {
    ObjectNode longContext = valid("FORUM_POST");
    longContext.put("context_id", "c".repeat(AgentMentionEventParser.CONTEXT_ID_MAX_CHARS + 1));
    ObjectNode longMessage = valid("FORUM_POST");
    longMessage.put("message_id", "m".repeat(AgentMentionEventParser.TRIGGER_MESSAGE_ID_MAX_CHARS + 1));
    ObjectNode longRole = valid("FORUM_POST");
    longRole.put("sender_role", "r".repeat(AgentMentionEventParser.SENDER_ROLE_MAX_CHARS + 1));

    for (ObjectNode payload : new ObjectNode[] {longContext, longMessage, longRole}) {
      assertThat(AgentMentionEventParser.parse(payload, MentionSource.COMMUNITY_EVENT).rejection()).isNotNull();
    }

    ObjectNode atLimit = valid("FORUM_POST");
    atLimit.put("context_id", "c".repeat(AgentMentionEventParser.CONTEXT_ID_MAX_CHARS));
    assertThat(AgentMentionEventParser.parse(atLimit, MentionSource.COMMUNITY_EVENT).rejection()).isNull();
  }

  @Test
  void invalidValuesAreRejected() {
    ObjectNode badUuid = valid("FORUM_POST");
    badUuid.put("request_id", "no-uuid");
    ObjectNode badDate = valid("FORUM_POST");
    badDate.put("mentioned_at", "ayer");
    ObjectNode longText = valid("FORUM_POST");
    longText.put("text", "a".repeat(AgentMentionEventParser.TEXT_MAX_CHARS + 1));
    ObjectNode unknownType = valid("WIKI");

    for (ObjectNode payload : new ObjectNode[] {badUuid, badDate, longText, unknownType}) {
      assertThat(AgentMentionEventParser.parse(payload, MentionSource.COMMUNITY_EVENT).rejection()).isNotNull();
    }
  }

  @Test
  void aBackgroundOverTheContractLimitsIsRejected() {
    ObjectNode longTitle = valid("COURSE_CHANNEL");
    longTitle.putObject("context").put("thread_title", "t".repeat(AgentMentionEventParser.BACKGROUND_MAX_CHARS + 1));
    ObjectNode tooMany = valid("COURSE_CHANNEL");
    ArrayNode messages = tooMany.putObject("context").putArray("recent_messages");
    for (int i = 0; i <= AgentMentionEventParser.MAX_MESSAGES; i++) {
      messages.addObject().put("role", "student").put("text", "m" + i);
    }
    ObjectNode longMessage = valid("COURSE_CHANNEL");
    longMessage.putObject("context").putArray("recent_messages").addObject()
        .put("text", "m".repeat(AgentMentionEventParser.MESSAGE_MAX_CHARS + 1));
    ObjectNode notAnArray = valid("COURSE_CHANNEL");
    notAnArray.putObject("context").putObject("recent_messages").put("role", "student");

    for (ObjectNode payload : new ObjectNode[] {longTitle, tooMany, longMessage, notAnArray}) {
      assertThat(AgentMentionEventParser.parse(payload, MentionSource.CHAT_EVENT).rejection()).isNotNull();
    }
  }

  @Test
  void messagesWithoutTextAreSkippedAndANullContextIsEmpty() {
    ObjectNode payload = valid("COURSE_CHANNEL");
    ArrayNode messages = payload.putObject("context").putArray("recent_messages");
    messages.addObject().put("role", "student");
    messages.addObject().put("role", "student").put("text", "hola");
    assertThat(AgentMentionEventParser.parse(payload, MentionSource.CHAT_EVENT).request().context().background()
        .recentMessages()).hasSize(1);

    ObjectNode nullContext = valid("COURSE_CHANNEL");
    nullContext.putNull("context");
    assertThat(AgentMentionEventParser.parse(nullContext, MentionSource.CHAT_EVENT).rejection()).isNull();
  }
}
