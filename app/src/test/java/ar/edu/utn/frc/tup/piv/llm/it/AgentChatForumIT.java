package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.MaterialSectionRepository;
import ar.edu.utn.frc.tup.piv.llm.application.service.agent.AgentMentionEventService;
import ar.edu.utn.frc.tup.piv.llm.configuration.IdentityHeaders;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import ar.edu.utn.frc.tup.piv.llm.messaging.kafka.KafkaEventProducer;
import ar.edu.utn.frc.tup.piv.llm.messaging.kafka.KafkaTopics;
import ar.edu.utn.frc.tup.piv.llm.messaging.kafka.consumer.AgentMentionListener;
import ar.edu.utn.frc.tup.piv.llm.messaging.kafka.consumer.DeadLetterPublisher;
import ar.edu.utn.frc.tup.piv.llm.messaging.kafka.consumer.EventCourseOwnership;
import ar.edu.utn.frc.tup.piv.llm.messaging.kafka.consumer.InboundEventGate;
import ar.edu.utn.frc.tup.piv.llm.messaging.kafka.consumer.KafkaConsumedEventsRepository;
import com.fasterxml.jackson.databind.JsonNode;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.support.TransactionTemplate;

/** El agente en el canal del curso y en los foros (2026-10-22), con la base
 * real: el switch por curso, el filtro de material por sección y el camino por
 * eventos hasta {@code AGENT_MENTION_RESOLVED} en el outbox. */
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
// Prueba la abstención sin material, que es el comportamiento con el modo conversacional apagado.
@TestPropertySource(properties = {
    "llm.agent.enablement-mode=per-course", "llm.agent.conversational.enabled=false"})
class AgentChatForumIT extends AbstractIntegrationIT {
  private static final String TRACEPARENT = "00-0af7651916cd43dd8448eb211c80319c-b7ad6b7169203331-01";
  private static final UUID IT_ORGANIZATION = UUID.nameUUIDFromBytes("it-org".getBytes());

  @Autowired private MaterialSectionRepository sections;
  @Autowired private AgentMentionEventService mentions;
  @Autowired private KafkaConsumedEventsRepository consumedEvents;
  @Autowired private DeadLetterPublisher deadLetters;
  @Autowired private KafkaEventProducer events;
  @Autowired private TransactionTemplate transactions;
  @Autowired private OrganizationScopeContext organizationScope;

  @Test
  void theTeacherTurnsTheAgentOnInTheirCourseAndOthersCannot() throws Exception {
    UUID course = owned(UUID.randomUUID());
    UUID teacher = UUID.randomUUID();
    CURSOS_DEL_DOCENTE.add(course);
    CURSOS_CON_PROFESSOR.add(course);
    String agent = "/api/llm/courses/" + course + "/agent";

    assertThat(call(teacher, "PROFESSOR", get(agent), 200).path("enabled").asBoolean()).isFalse();
    var saved = call(teacher, "PROFESSOR", put(agent).content("{\"enabled\":true}"), 200);
    assertThat(saved.path("enabled").asBoolean()).isTrue();
    assertThat(saved.path("updated_by").asText()).isEqualTo(teacher.toString());
    assertThat(call(teacher, "PROFESSOR", get(agent), 200).path("enabled").asBoolean()).isTrue();

    call(teacher, "PROFESSOR", put(agent).content("{}"), 400);
    call(teacher, "STUDENT", get(agent), 403);
    // Un curso de la organización al que el usuario no pertenece: 403 (un curso desconocido responde 404).
    UUID otherCourse = owned(UUID.randomUUID());
    call(UUID.randomUUID(), "PROFESSOR", get("/api/llm/courses/" + otherCourse + "/agent"), 403);
  }

  @Test
  void onlyDocumentsOfOpenSectionsOrWithoutSectionCanBeCitedInPublic() {
    UUID course = owned(UUID.randomUUID());
    UUID open = UUID.randomUUID();
    UUID closed = UUID.randomUUID();
    UUID inOpen = document(course, "m-open");
    UUID inClosed = document(course, "m-closed");
    UUID cohortMaterial = document(course, "m-cohort");
    UUID unknown = document(course, "m-unknown");
    UUID direct = document(course, null);
    sections.put(course, "m-open", open);
    sections.put(course, "m-closed", closed);
    sections.put(course, "m-cohort", null);

    assertThat(sections.publicDocuments(course, Set.of(open)))
        .containsExactlyInAnyOrder(inOpen, cohortMaterial, direct)
        .doesNotContain(inClosed, unknown);
    assertThat(sections.materialsWithoutSection(course)).containsExactly("m-unknown");
    assertThat(sections.cohortsWithUnknownSections()).contains(course);

    sections.put(course, "m-closed", open);
    assertThat(sections.publicDocuments(course, Set.of(open))).contains(inClosed);
  }

  @Test
  void aChatMentionInACourseWithTheAgentOffIsClosedAsDiscardedAndAnEnabledOneWithoutMaterialAbstains()
      throws Exception {
    UUID course = owned(UUID.randomUUID());
    UUID teacher = UUID.randomUUID();
    CURSOS_DEL_DOCENTE.add(course);
    CURSOS_CON_PROFESSOR.add(course);
    var ownership = org.mockito.Mockito.mock(EventCourseOwnership.class);
    org.mockito.Mockito.when(ownership.claim(org.mockito.ArgumentMatchers.any(),
        org.mockito.ArgumentMatchers.any())).thenReturn(IT_ORGANIZATION);
    var listener = new AgentMentionListener(mentions,
        new InboundEventGate(consumedEvents, ownership, organizationScope),
        deadLetters, events, json,
        transactions.getTransactionManager());

    UUID off = UUID.randomUUID();
    deliver(listener, off, course, "COURSE_CHANNEL", KafkaTopics.CHAT_EVENTS, "CHAT_AGENT_MENTIONED",
        "tema-11-chat");
    assertThat(resolved(off).path("status").asText()).isEqualTo("DISCARDED");

    call(teacher, "PROFESSOR", put("/api/llm/courses/" + course + "/agent").content("{\"enabled\":true}"), 200);
    UUID on = UUID.randomUUID();
    deliver(listener, on, course, "FORUM_POST", KafkaTopics.COMMUNITY_EVENTS, "COMMUNITY_AGENT_MENTIONED",
        "tema-14-community-service");
    JsonNode payload = resolved(on);
    assertThat(payload.path("status").asText()).isEqualTo("NO_SOURCE");
    assertThat(payload.path("source").asText()).isEqualTo("COMMUNITY");
    assertThat(payload.path("context_type").asText()).isEqualTo("FORUM_POST");
    assertThat(payload.path("reply_text").asText()).startsWith("No encontré esto");
    assertThat(jdbc.queryForObject("select source || ':' || context_type || ':' || trigger_message_id"
        + " from llm.agent_mentions where message_id = ?", String.class, on.toString()))
        .isEqualTo("community_event:FORUM_POST:msg-1");
  }

  /** Registers the course owner, as the platform does before any course event. */
  private UUID owned(UUID course) {
    jdbc.update("insert into llm.course_organizations (course_id, organization_id) values (?, ?)"
        + " on conflict do nothing", course, IT_ORGANIZATION);
    return course;
  }

  private void deliver(AgentMentionListener listener, UUID request, UUID course, String contextType, String topic,
      String eventType, String producer) {
    String payload = "{\"request_id\":\"" + request + "\",\"course_cohort_id\":\"" + course + "\","
        + "\"context_type\":\"" + contextType + "\",\"context_id\":\"place-1\",\"message_id\":\"msg-1\","
        + "\"sender_user_id\":\"" + UUID.randomUUID() + "\",\"sender_role\":\"student\","
        + "\"text\":\"@agente ¿qué es la recursión de cola?\",\"mentioned_at\":\"2026-10-22T10:00:00Z\"}";
    String envelope = "{\"event_id\":\"" + UUID.randomUUID() + "\",\"event_type\":\"" + eventType + "\","
        + "\"event_version\":1,\"timestamp\":\"2026-10-22T10:00:01Z\",\"producer\":\"" + producer + "\","
        + "\"payload\":" + payload + "}";
    Map<String, Object> headers = Map.of(IdentityHeaders.TRACEPARENT, TRACEPARENT.getBytes(StandardCharsets.UTF_8),
        IdentityHeaders.REQUEST_ID, "req-it".getBytes(StandardCharsets.UTF_8));
    listener.onMessage(envelope, request.toString(), topic, headers);
  }

  private JsonNode resolved(UUID request) throws Exception {
    String payload = jdbc.queryForObject("select payload::text from llm.event_outbox"
        + " where event_type = 'AGENT_MENTION_RESOLVED' and message_key = ?", String.class, request.toString());
    return json.readTree(payload);
  }

  private UUID document(UUID course, String contentId) {
    UUID id = UUID.randomUUID();
    jdbc.update("insert into llm.rag_documents (id, course_cohort_id, file_name, file_size_bytes, page_count,"
        + " chunk_count, active, content_id) values (?, ?, ?, 1, 1, 0, true, ?)", id, course, "doc-" + id + ".pdf",
        contentId);
    if (contentId != null) {
      jdbc.update("insert into llm.rag_material_documents (course_cohort_id, content_id, document_id)"
          + " values (?, ?, ?)", course, contentId, id);
    }
    return id;
  }

  private JsonNode call(UUID user, String role, MockHttpServletRequestBuilder request, int status) throws Exception {
    var response = mvc.perform(request.header("X-Principal-Type", "user").header("X-User-Id", user)
        .header("X-User-Roles", role).header(IdentityHeaders.ORGANIZATION_ID, IT_ORGANIZATION)
        .contentType(MediaType.APPLICATION_JSON)).andReturn().getResponse();
    assertThat(response.getStatus()).as(response.getContentAsString()).isEqualTo(status);
    String content = response.getContentAsString();
    return content.isBlank() ? json.createObjectNode() : json.readTree(content);
  }
}
