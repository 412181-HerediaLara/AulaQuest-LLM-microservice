package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ar.edu.utn.frc.tup.piv.llm.support.GatewayHeaders;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** API de la guía base del evaluador contra la base real: versiones, historial, diferencias, vuelta atrás,
 * confirmación del piso, concurrencia, permisos y aislamiento por organización. */
class EvaluatorBaseGuideApiIT extends AbstractIntegrationIT {
  private static final String BASE = "/api/llm/evaluator-base-guide";

  private final UUID orgA = UUID.randomUUID();
  private final UUID orgB = UUID.randomUUID();

  private ResultActions send(UUID org, String role, MockHttpServletRequestBuilder request) throws Exception {
    return mvc.perform(GatewayHeaders.humanAs(GatewayHeaders.ADMIN, role).apply(request)
        .header("X-Organization-Id", org).header("X-Request-Id", "base-guide-it"));
  }

  private ResultActions admin(UUID org, MockHttpServletRequestBuilder request) throws Exception {
    return send(org, "ADMIN", request);
  }

  private ResultActions save(UUID org, Object text, Object reason, Object baseVersion, Boolean confirm)
      throws Exception {
    Map<String, Object> body = new HashMap<>();
    body.put("text", text);
    body.put("reason", reason);
    body.put("base_version", baseVersion);
    body.put("confirm_floor_change", confirm);
    return admin(org, post(BASE + "/versions").contentType(MediaType.APPLICATION_JSON)
        .content(json.writeValueAsString(body)));
  }

  private String currentText(UUID org) throws Exception {
    return json.readTree(admin(org, get(BASE)).andExpect(status().isOk()).andReturn().getResponse()
        .getContentAsString()).get("text").asText();
  }

  @Test
  void anOrganizationStartsWithThePlatformGuideAsVersionZeroAndItsHistoryHasASingleCurrentEntry() throws Exception {
    admin(orgA, get(BASE)).andExpect(status().isOk())
        .andExpect(jsonPath("$.version").value(0))
        .andExpect(jsonPath("$.source").value("PLATFORM"))
        .andExpect(jsonPath("$.text").value(org.hamcrest.Matchers.containsString("P1")));
    admin(orgA, get(BASE + "/history")).andExpect(status().isOk())
        .andExpect(jsonPath("$.versions.length()").value(1))
        .andExpect(jsonPath("$.versions[0].current").value(true));
    admin(orgA, get(BASE + "/versions/0")).andExpect(status().isOk());
  }

  @Test
  void savingCreatesTheNextVersionKeepsAPlatformCopyAndTheHistoryShowsWhoAndWhy() throws Exception {
    String edited = currentText(orgA).replace("A1.", "A1. (ajustada)");

    save(orgA, edited, "Ajuste del criterio por defecto", 0, null).andExpect(status().isCreated())
        .andExpect(jsonPath("$.version").value(2))
        .andExpect(jsonPath("$.source").value("ORGANIZATION"))
        .andExpect(jsonPath("$.reason").value("Ajuste del criterio por defecto"))
        .andExpect(jsonPath("$.author_id").value(GatewayHeaders.ADMIN.toString()));

    admin(orgA, get(BASE)).andExpect(jsonPath("$.version").value(2));
    admin(orgA, get(BASE + "/history")).andExpect(status().isOk())
        .andExpect(jsonPath("$.versions.length()").value(2))
        .andExpect(jsonPath("$.versions[0].version").value(2))
        .andExpect(jsonPath("$.versions[0].current").value(true))
        .andExpect(jsonPath("$.versions[0].floor_changed").value(false))
        .andExpect(jsonPath("$.versions[1].source").value("PLATFORM"))
        .andExpect(jsonPath("$.versions[1].current").value(false));
    admin(orgA, get(BASE + "/diff").param("from", "1").param("to", "2")).andExpect(status().isOk())
        .andExpect(jsonPath("$.floor_changed").value(false))
        .andExpect(jsonPath("$.lines[?(@.type=='ADDED')].text",
            org.hamcrest.Matchers.hasItem(org.hamcrest.Matchers.containsString("(ajustada)"))))
        .andExpect(jsonPath("$.lines[?(@.type=='REMOVED')]").isNotEmpty());
    assertThat(jdbc.queryForObject("select count(*) from llm.evaluator_base_guide_versions where organization_id = ?",
        Integer.class, orgA)).isEqualTo(2);
  }

  @Test
  void aStaleBaseVersionIs409AndAMissingOrBlankFieldIs400() throws Exception {
    String edited = currentText(orgA) + "\nnota";
    save(orgA, edited, "primera", 0, null).andExpect(status().isCreated());

    save(orgA, edited + "2", "segunda", 0, null).andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value("LLM_BASE_GUIDE_VERSION_CONFLICT"));
    save(orgA, edited + "2", " ", 2, null).andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("LLM_BASE_GUIDE_INVALID"));
    save(orgA, " ", "motivo", 2, null).andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("LLM_BASE_GUIDE_INVALID"));
    save(orgA, edited + "2", "motivo", null, null).andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("LLM_BASE_GUIDE_INVALID"));
    save(orgA, edited, "igual", 2, null).andExpect(status().isBadRequest());
    admin(orgA, get(BASE)).andExpect(jsonPath("$.version").value(2));
  }

  @Test
  void touchingTheFloorIs409UntilTheChangeIsExplicitlyConfirmed() throws Exception {
    String floorEdit = currentText(orgA).replace("P1.", "P1 (reescrita).");

    save(orgA, floorEdit, "cambio del piso", 0, null).andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value("LLM_BASE_GUIDE_FLOOR_CONFIRMATION_REQUIRED"));
    save(orgA, floorEdit, "cambio del piso", 0, false).andExpect(status().isConflict());
    admin(orgA, get(BASE)).andExpect(jsonPath("$.version").value(0));

    save(orgA, floorEdit, "cambio del piso", 0, true).andExpect(status().isCreated())
        .andExpect(jsonPath("$.version").value(2));
    admin(orgA, get(BASE + "/history")).andExpect(jsonPath("$.versions[0].floor_changed").value(true));
    admin(orgA, get(BASE + "/diff").param("from", "1").param("to", "2"))
        .andExpect(jsonPath("$.floor_changed").value(true));
  }

  @Test
  void revertingCreatesAVersionEqualToTheChosenOneAndTheFloorNeedsConfirmationThere() throws Exception {
    String original = currentText(orgA);
    save(orgA, original.replace("P1.", "P1 (otra)."), "piso", 0, true).andExpect(status().isCreated());

    Map<String, Object> revert = new HashMap<>(Map.of("version", 1, "reason", "volver", "base_version", 2));
    admin(orgA, post(BASE + "/revert").contentType(MediaType.APPLICATION_JSON)
        .content(json.writeValueAsString(revert))).andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value("LLM_BASE_GUIDE_FLOOR_CONFIRMATION_REQUIRED"));

    revert.put("confirm_floor_change", true);
    admin(orgA, post(BASE + "/revert").contentType(MediaType.APPLICATION_JSON)
        .content(json.writeValueAsString(revert))).andExpect(status().isCreated())
        .andExpect(jsonPath("$.version").value(3))
        .andExpect(jsonPath("$.source").value("REVERT"))
        .andExpect(jsonPath("$.reverted_from").value(1))
        .andExpect(jsonPath("$.text").value(original.strip()));
    admin(orgA, get(BASE + "/history")).andExpect(jsonPath("$.versions.length()").value(3));

    revert.put("version", 9);
    revert.put("base_version", 3);
    admin(orgA, post(BASE + "/revert").contentType(MediaType.APPLICATION_JSON)
        .content(json.writeValueAsString(revert))).andExpect(status().isNotFound())
        .andExpect(jsonPath("$.code").value("LLM_BASE_GUIDE_VERSION_NOT_FOUND"));
    admin(orgA, post(BASE + "/revert").contentType(MediaType.APPLICATION_JSON)
        .content("{\"reason\":\"x\"}")).andExpect(status().isBadRequest());
  }

  @Test
  void onlyAnAdministratorCanReadOrChangeTheGuide() throws Exception {
    send(orgA, "PROFESSOR", get(BASE)).andExpect(status().isForbidden());
    send(orgA, "PROFESSOR", get(BASE + "/history")).andExpect(status().isForbidden());
    send(orgA, "PROFESSOR", post(BASE + "/versions").contentType(MediaType.APPLICATION_JSON)
        .content("{\"text\":\"x\",\"reason\":\"y\",\"base_version\":0}")).andExpect(status().isForbidden());
    send(orgA, "PROFESSOR", post(BASE + "/revert").contentType(MediaType.APPLICATION_JSON)
        .content("{\"version\":1,\"reason\":\"y\",\"base_version\":0}")).andExpect(status().isForbidden());
    mvc.perform(get(BASE)).andExpect(status().is4xxClientError());
  }

  @Test
  void eachOrganizationHasItsOwnVersions() throws Exception {
    String edited = currentText(orgA) + "\nSOLO-DE-A";
    save(orgA, edited, "propia", 0, null).andExpect(status().isCreated());

    assertThat(currentText(orgA)).contains("SOLO-DE-A");
    assertThat(currentText(orgB)).doesNotContain("SOLO-DE-A");
    admin(orgB, get(BASE)).andExpect(jsonPath("$.version").value(0));
    admin(orgB, get(BASE + "/versions/2")).andExpect(status().isNotFound());
  }
}
