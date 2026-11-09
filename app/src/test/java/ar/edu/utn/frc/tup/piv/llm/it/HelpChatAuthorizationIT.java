package ar.edu.utn.frc.tup.piv.llm.it;

import static org.mockito.ArgumentMatchers.any;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ar.edu.utn.frc.tup.p4.authz.AuthzProperties;
import ar.edu.utn.frc.tup.p4.authz.PermissionCache;
import ar.edu.utn.frc.tup.p4.authz.PermissionSnapshot;
import ar.edu.utn.frc.tup.piv.llm.support.GatewayHeaders;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;

/** El chat de ayuda exige alguno de los llm.help-*.read: sin ninguno responde 403. */
class HelpChatAuthorizationIT extends AbstractIntegrationIT {

  @Autowired AuthzProperties properties;
  @Autowired PermissionCache cache;

  private final UUID organization = UUID.randomUUID();
  private final UUID user = UUID.randomUUID();

  private void grant(Set<String> codes) {
    org.mockito.Mockito.doAnswer(call -> new PermissionSnapshot(call.getArgument(0, UUID.class), organization, 1,
        codes)).when(permissions).load(any());
    cache.invalidateAll();
  }

  @BeforeEach
  void on() {
    properties.setMode(AuthzProperties.Mode.ON);
  }

  @AfterEach
  void off() {
    properties.setMode(AuthzProperties.Mode.OFF);
    cache.invalidateAll();
  }

  private org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder chat() {
    return GatewayHeaders.humanAs(user, "STUDENT").apply(post("/api/llm/v1/help/chat"))
        .header("X-Organization-Id", organization)
        .contentType(MediaType.APPLICATION_JSON).content("{\"message\":\"la 1.1\"}");
  }

  @Test
  void aUserWithoutAnyHelpPermissionGets403() throws Exception {
    grant(Set.of("llm.agent.read"));

    mvc.perform(chat()).andExpect(status().isForbidden());
  }

  @Test
  void aUserWithOnlyTheProfessorPermissionIsNotRejected() throws Exception {
    grant(Set.of("llm.help-professor.read"));

    mvc.perform(chat()).andExpect(status().isOk());
  }
}
