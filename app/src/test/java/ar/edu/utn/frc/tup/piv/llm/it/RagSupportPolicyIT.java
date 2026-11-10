package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.RagSupportSettingsRepository;
import ar.edu.utn.frc.tup.piv.llm.configuration.RagSupportLabDefaultsSeed;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.SupportPolicy;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.DefaultApplicationArguments;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** LLM-EP09-H04 (Taiga #3955): parámetros de respaldo del RAG editables por ADMIN, contra
 * Postgres real (V56) y el endpoint {@code /api/llm/admin/rag/support-policy}. */
class RagSupportPolicyIT extends AbstractIntegrationIT {
  private static final String URL = "/api/llm/admin/rag/support-policy";

  @Autowired RagSupportSettingsRepository settings;

  /** El seed real del contexto de test: si el perfil o el flag del provider fake dejaran de
   * activarlo, la inyección falla y el test lo delata. */
  @Autowired RagSupportLabDefaultsSeed labSeed;

  /** La base es compartida entre ITs: vuelve al estado que deja el seed de laboratorio. */
  @AfterEach
  void restoreLabDefaults() {
    jdbc.update(
        "update llm.rag_support_settings set min_score = -1, top_k = 8, min_chunks = 1,"
            + " exclude_suspect_chunks = false, updated_by_user_id = null where organization_id = 'a0000000-0000-4000-8000-000000000001'");
  }

  private static MockHttpServletRequestBuilder asRagAdmin(MockHttpServletRequestBuilder request) {
    return request
        .header("X-Principal-Type", "service")
        .header("X-Service-Id", "backoffice-service")
        .header("X-Service-Scopes", "llm.golden-set.manage")
        .header("X-Delegated-User", TEACHER.toString())
        .header("X-User-Roles", "ADMIN")
        .contentType(MediaType.APPLICATION_JSON);
  }

  @Test
  void theLabSeedMakesTheLabPermissiveWithoutOverridingTopK() throws Exception {
    // Un estado más duro que el de laboratorio: no depende del default exacto de V145.
    jdbc.update(
        "update llm.rag_support_settings set min_score = 0.9, top_k = 8, min_chunks = 3,"
            + " exclude_suspect_chunks = false, updated_by_user_id = null where organization_id = 'a0000000-0000-4000-8000-000000000001'");
    labSeed.run(new DefaultApplicationArguments());

    var view = body(mvc.perform(asRagAdmin(get(URL))).andExpect(status().isOk()));

    assertThat(view.get("min_score").asDouble()).isEqualTo(-1.0);
    assertThat(view.get("top_k").asInt()).isEqualTo(8);
    assertThat(view.get("min_chunks").asInt()).isEqualTo(1);
    assertThat(view.hasNonNull("updated_by")).isFalse();
  }

  /** Cubre el borde del guard: si el umbral ya está en el piso (-1) pero min_chunks quedó
   * arriba (p. ej. reconexión con el default de V145), el seed igual lo alinea. */
  @Test
  void theLabSeedRealignsMinChunksWhenTheThresholdIsAlreadyAtTheFloor() {
    jdbc.update(
        "update llm.rag_support_settings set min_score = -1, top_k = 8, min_chunks = 2,"
            + " exclude_suspect_chunks = false, updated_by_user_id = null where organization_id = 'a0000000-0000-4000-8000-000000000001'");

    assertThat(settings.lowerThresholdIfNeverEdited(ar.edu.utn.frc.tup.piv.llm.support.TestOrganization.ID, -1.0, 1)).isTrue();
    assertThat(settings.current().minChunks()).isEqualTo(1);
  }

  @Test
  void anAdminChangeAppliesOnTheNextReadWithoutRedeploy() throws Exception {
    var view =
        body(
            mvc.perform(
                    asRagAdmin(put(URL))
                        .content("{\"min_score\":0.8,\"top_k\":5,\"min_chunks\":2}"))
                .andExpect(status().isOk()));

    assertThat(view.get("updated_by").asText()).isEqualTo(TEACHER.toString());
    assertThat(settings.current()).isEqualTo(new SupportPolicy(0.8, 5, 2));
  }

  @Test
  void theLabSeedNeverOverridesAValueChosenByAnAdmin() throws Exception {
    mvc.perform(asRagAdmin(put(URL)).content("{\"min_score\":0.9,\"top_k\":8,\"min_chunks\":1}"))
        .andExpect(status().isOk());

    assertThat(settings.lowerThresholdIfNeverEdited(ar.edu.utn.frc.tup.piv.llm.support.TestOrganization.ID, -1.0, 1)).isFalse();
    assertThat(settings.current().minScore()).isEqualTo(0.9);
  }

  @Test
  void anOutOfRangePolicyIsRejectedAs422WithoutChangingTheStoredOne() throws Exception {
    var problem =
        body(
            mvc.perform(
                    asRagAdmin(put(URL))
                        .content("{\"min_score\":0.5,\"top_k\":2,\"min_chunks\":3}"))
                .andExpect(status().isUnprocessableEntity()));

    assertThat(problem.get("code").asText()).isEqualTo("VALIDATION_ERROR");
    assertThat(problem.get("errors").get(0).get("field").asText()).isEqualTo("min_chunks");
    assertThat(problem.get("errors").get(0).get("code").asText())
        .isEqualTo("VALIDATION_OUT_OF_RANGE");
    assertThat(settings.current().minChunks()).isEqualTo(1);
  }

  @Test
  void aMissingFieldIsA400() throws Exception {
    mvc.perform(asRagAdmin(put(URL)).content("{\"min_score\":0.5,\"top_k\":2}"))
        .andExpect(status().isBadRequest());
  }

  @Test
  void aTeacherWithTheScopeButWithoutTheAdminRoleIsRejected() throws Exception {
    mvc.perform(
            asTeacher(put(URL), java.util.UUID.randomUUID())
                .content("{\"min_score\":0.1,\"top_k\":2,\"min_chunks\":1}"))
        .andExpect(status().isForbidden());
    assertThat(settings.current().minScore()).isEqualTo(-1.0);
  }

  @Test
  void anUnknownServiceIsRejected() throws Exception {
    mvc.perform(get(URL)
            .header("X-Principal-Type", "service")
            .header("X-Service-Id", "otro-servicio")
            .header("X-Service-Scopes", "llm.golden-set.manage")
            .header("X-Delegated-User", TEACHER.toString())
            .header("X-User-Roles", "ADMIN"))
        .andExpect(status().isUnauthorized());
  }

  /** #3960: la exclusión de fragmentos marcados arranca apagada y se edita por el mismo endpoint;
   * si el PUT no la menciona, se conserva. */
  @Test
  void theSuspectChunkExclusionStartsOffAndIsKeptWhenOmitted() throws Exception {
    assertThat(body(mvc.perform(asRagAdmin(get(URL)))).get("exclude_suspect_chunks").asBoolean())
        .isFalse();

    mvc.perform(
            asRagAdmin(put(URL))
                .content(
                    "{\"min_score\":0.5,\"top_k\":4,\"min_chunks\":1,"
                        + "\"exclude_suspect_chunks\":true}"))
        .andExpect(status().isOk());
    mvc.perform(asRagAdmin(put(URL)).content("{\"min_score\":0.6,\"top_k\":4,\"min_chunks\":1}"))
        .andExpect(status().isOk());

    assertThat(settings.excludeSuspectChunks()).isTrue();
    assertThat(settings.current().minScore()).isEqualTo(0.6);
  }
}
