package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ar.edu.utn.frc.tup.piv.llm.support.GatewayHeaders;
import ar.edu.utn.frc.tup.piv.llm.support.TestOrganization;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.annotation.Transactional;

@Transactional
class MyProviderCredentialScopeIT extends AbstractIntegrationIT {
  private static final String PATH = "/api/llm/me/provider-credentials/";

  @Test
  void studentAndOtherOrganizationKeysCannotBeChangedThroughPersonalOperations() throws Exception {
    UUID student = credential("STUDENT");
    UUID personal = credential("USER");
    rejectAll(student, TestOrganization.ID);
    rejectAll(student, UUID.randomUUID());
    rejectAll(personal, UUID.randomUUID());
  }

  private UUID credential(String scope) {
    UUID id = UUID.randomUUID();
    jdbc.update("insert into llm.provider_credentials (id, provider_key, display_name, public_configuration,"
        + " secret_mask, created_by_user_id, state, scope, secret_source, secret_ref, secret_version,"
        + " owner_user_id, organization_id) values (?, 'fake', ?, '{}'::jsonb, 'mask', ?, 'ACTIVE',"
        + " ?::llm.provider_credential_scope, 'VAULT', ?, 1, ?, ?)",
        id, "Key " + id, TEACHER, scope, "test/" + id, TEACHER, TestOrganization.ID);
    return id;
  }

  private void rejectAll(UUID id, UUID organization) throws Exception {
    String before = jdbc.queryForObject("select row_to_json(c)::text from llm.provider_credentials c where id=?",
        String.class, id);
    mvc.perform(request(patch(PATH + id).content("{\"displayName\":\"changed\"}"), organization))
        .andExpect(status().isNotFound());
    mvc.perform(request(put(PATH + id + "/secret").content("{\"secrets\":{\"apiKey\":\"synthetic\"}}"), organization))
        .andExpect(status().isNotFound());
    mvc.perform(request(delete(PATH + id), organization)).andExpect(status().isNotFound());
    assertThat(jdbc.queryForObject("select row_to_json(c)::text from llm.provider_credentials c where id=?",
        String.class, id)).isEqualTo(before);
  }

  private MockHttpServletRequestBuilder request(MockHttpServletRequestBuilder request, UUID organization) {
    return GatewayHeaders.humanAs(TEACHER, "PROFESSOR", "STUDENT").apply(request)
        .header("X-Organization-Id", organization.toString()).header("X-Request-Id", "scope-test")
        .contentType(MediaType.APPLICATION_JSON);
  }
}
