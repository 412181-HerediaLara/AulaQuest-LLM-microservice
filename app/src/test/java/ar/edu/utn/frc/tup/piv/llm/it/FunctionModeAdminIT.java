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
  void theModeOfOneOrganizationIsNotVisibleFromAnother() throws Exception {
    assertThat(mvc.perform(admin(put(ROUTE + "/tutor").content("{\"mode\":\"OFF\"}")))
        .andReturn().getResponse().getStatus()).isEqualTo(200);
    var other = mvc.perform(GatewayHeaders.humanAs(GatewayHeaders.ADMIN, "ADMIN").apply(get(ROUTE))
        .header("X-Organization-Id", java.util.UUID.randomUUID().toString())).andReturn().getResponse();
    assertThat(other.getStatus()).as(other.getContentAsString()).isEqualTo(200);
    var tutor = json.readTree(other.getContentAsString()).get("functions").get(0);
    assertThat(tutor.get("function").asText()).isEqualTo("tutor");
    assertThat(tutor.get("mode").asText()).isEqualTo("ORGANIZATION");
  }

  @Test
  void listUpdateAndValidation() throws Exception {
    var list = mvc.perform(admin(get(ROUTE))).andReturn().getResponse();
    assertThat(list.getStatus()).isEqualTo(200);
    assertThat(json.readTree(list.getContentAsString()).get("functions").size()).isEqualTo(3);
    var updated = mvc.perform(admin(put(ROUTE + "/tutor").content("{\"mode\":\"OFF\"}")))
        .andReturn().getResponse();
    assertThat(updated.getStatus()).as(updated.getContentAsString()).isEqualTo(200);
    // OFF queda programado con el aviso de la política: rige ORGANIZATION hasta que venza.
    var body = json.readTree(updated.getContentAsString());
    assertThat(body.get("mode").asText()).isEqualTo("ORGANIZATION");
    assertThat(body.get("pending_mode").asText()).isEqualTo("OFF");
    assertThat(body.get("pending_effective_at").asText()).isNotBlank();
    assertThat(mvc.perform(admin(put(ROUTE + "/moderator").content("{\"mode\":\"TEACHER_KEY_ONLY\"}")))
        .andReturn().getResponse().getStatus()).isEqualTo(422);
    assertThat(mvc.perform(admin(put(ROUTE + "/unknown").content("{\"mode\":\"OFF\"}")))
        .andReturn().getResponse().getStatus()).isEqualTo(404);
    assertThat(mvc.perform(get(ROUTE)).andReturn().getResponse().getStatus()).isIn(401, 403);
  }
}