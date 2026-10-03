package ar.edu.utn.frc.tup.piv.llm.it;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ar.edu.utn.frc.tup.piv.llm.configuration.IdentityHeaders;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/**
 * EP-08 / H01-06 and TEC-01 against the full context (security included): the unprefixed aliases are gone
 * and the human-loop endpoints are off by default, so both answer 404. The control request proves the 404 comes
 * from the route, not from the identity.
 */
class ModerationLegacyRoutesIT extends AbstractIntegrationIT {

  private static MockHttpServletRequestBuilder asChat(MockHttpServletRequestBuilder request) {
    return request
        .header(IdentityHeaders.PRINCIPAL_TYPE, "service")
        .header(IdentityHeaders.SERVICE_ID, "chat-service")
        .header(IdentityHeaders.SERVICE_SCOPES, "moderation:decide")
        .contentType(MediaType.APPLICATION_JSON);
  }

  private static MockHttpServletRequestBuilder asTeacher(MockHttpServletRequestBuilder request) {
    return request
        .header(IdentityHeaders.PRINCIPAL_TYPE, "user")
        .header(IdentityHeaders.USER_ID, "doc-1")
        .header(IdentityHeaders.USER_ROLES, "TEACHER")
        .header(IdentityHeaders.TEACHER_COURSE_IDS, "c1");
  }

  private static String decisionBody() {
    return """
        {"message_id":"it-legacy-%s","course_id":"c1","sender_id":"alumno-1",
         "sender_role":"student","text":"hola profe"}
        """.formatted(UUID.randomUUID());
  }

  @Test
  void theGatewayPrefixedDecisionRouteAnswers() throws Exception {
    mvc.perform(asChat(post("/api/llm/moderation/v1/decisions")).content(decisionBody()))
        .andExpect(status().isOk());
  }

  @Test
  void unprefixedAliasesAreGone() throws Exception {
    mvc.perform(asChat(post("/moderation/v1/decisions")).content(decisionBody()))
        .andExpect(status().isNotFound());
    mvc.perform(asChat(delete("/moderation/v1/decisions/msg-1"))).andExpect(status().isNotFound());
    mvc.perform(asTeacher(get("/moderation/v1/incidents"))).andExpect(status().isNotFound());
    mvc.perform(asTeacher(get("/operations/retention-policy/moderation")))
        .andExpect(status().isNotFound());
    mvc.perform(asTeacher(get("/api/v1/operations/retention-policy/moderation")))
        .andExpect(status().isNotFound());
  }

  @Test
  void humanLoopEndpointsAreOffByDefault() throws Exception {
    mvc.perform(asTeacher(get("/api/llm/moderation/v1/incidents"))).andExpect(status().isNotFound());
    mvc.perform(asTeacher(get("/api/llm/operations/retention-policy/moderation")))
        .andExpect(status().isNotFound());
  }

  @Test
  void theUnauthenticatedTeacherViewIsGone() throws Exception {
    mvc.perform(asTeacher(get("/api/llm/moderation/ui/incidents"))).andExpect(status().isNotFound());
  }
}
