package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import ar.edu.utn.frc.tup.piv.llm.support.GatewayHeaders;
import ar.edu.utn.frc.tup.piv.llm.support.TestOrganization;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.annotation.Transactional;

@Transactional
class FunctionModeAdminIT extends AbstractIntegrationIT {
  private static final String ROUTE = "/api/llm/admin/function-modes";

  private MockHttpServletRequestBuilder admin(MockHttpServletRequestBuilder request) {
    return GatewayHeaders.humanAs(GatewayHeaders.ADMIN, "ADMIN").apply(request)
        .header("X-Organization-Id", TestOrganization.ID.toString())
        .contentType(MediaType.APPLICATION_JSON);
  }

  @Test
  void listUpdateAndValidation() throws Exception {
    var list = mvc.perform(admin(get(ROUTE))).andReturn().getResponse();
    assertThat(list.getStatus()).isEqualTo(200);
    assertThat(json.readTree(list.getContentAsString()).get("functions").size()).isEqualTo(3);
    var updated = mvc.perform(admin(put(ROUTE + "/tutor").content("{\"mode\":\"OFF\"}")))
        .andReturn().getResponse();
    assertThat(updated.getStatus()).as(updated.getContentAsString()).isEqualTo(200);
    assertThat(json.readTree(updated.getContentAsString()).get("mode").asText()).isEqualTo("OFF");
    assertThat(mvc.perform(admin(put(ROUTE + "/moderator").content("{\"mode\":\"TEACHER_KEY_ONLY\"}")))
        .andReturn().getResponse().getStatus()).isEqualTo(422);
    assertThat(mvc.perform(admin(put(ROUTE + "/unknown").content("{\"mode\":\"OFF\"}")))
        .andReturn().getResponse().getStatus()).isEqualTo(404);
    assertThat(mvc.perform(get(ROUTE)).andReturn().getResponse().getStatus()).isIn(401, 403);
  }
}