package ar.edu.utn.frc.tup.piv.llm.it;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ar.edu.utn.frc.tup.piv.llm.support.GatewayHeaders;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;
import org.hamcrest.Matchers;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;

/** El archivo versionado de rutas de ADMIN se carga por PUT: mapeadas con ruta, el resto en null. */
class HelpRoutesAdminSeedIT extends AbstractIntegrationIT {

  private static final Path SEED = Path.of("..", "scripts", "help-routes", "admin.json");
  private static final String ROUTES = "/api/llm/v1/help/routes";

  @BeforeEach
  void clean() {
    jdbc.update("delete from llm.help_feature_routes");
    jdbc.update("delete from llm.help_manuals");
  }

  @AfterEach
  void restore() {
    clean();
  }

  @Test
  void theVersionedSeedMapsTheGuidesAndLeavesTheRestWithoutRoute() throws Exception {
    UUID manual = UUID.randomUUID();
    jdbc.update("insert into llm.help_manuals (id, scope, organization_id, audience, version, status, file_name,"
        + " file_size_bytes, page_count, chunk_count, pdf_bytes, uploaded_by, activated_at)"
        + " values (?, 'PLATFORM', null, 'ADMIN', 1, 'ACTIVE', 'm.pdf', 1, 1, 16, ?, ?, now())",
        manual, new byte[] {1}, TEACHER);
    for (int n = 1; n <= 16; n++) {
      jdbc.update("insert into llm.help_manual_chunks (id, manual_id, page_number, chunk_index, content, group_number,"
          + " group_title, feature_number, feature_title, block_type) values (?, ?, 1, ?, 'x', 12, 'Admin', ?, ?,"
          + " 'LOGICA')", UUID.randomUUID(), manual, n, "12." + n, "Guia numero " + n);
    }

    String body = Files.readString(SEED);
    mvc.perform(GatewayHeaders.humanAs(TEACHER, "PLATFORM_SUPER_ADMIN").apply(put(ROUTES + "/ADMIN"))
            .param("manual_version", "1").contentType(MediaType.APPLICATION_JSON).content(body))
        .andExpect(status().isOk());

    mvc.perform(GatewayHeaders.humanAs(TEACHER, "PLATFORM_SUPER_ADMIN").apply(get(ROUTES)).param("audience", "ADMIN"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.items[?(@.feature_number=='12.1')].route").value("/admin"))
        .andExpect(jsonPath("$.items[?(@.feature_number=='12.3')].route").value("/admin/alerts"))
        .andExpect(jsonPath("$.items[?(@.feature_number=='12.16')].route").value("/admin/settings"))
        .andExpect(jsonPath("$.items[?(@.feature_number=='12.4')].route").value(Matchers.contains(Matchers.nullValue())))
        .andExpect(jsonPath("$.items[?(@.feature_number=='12.13')].route")
            .value(Matchers.contains(Matchers.nullValue())))
        .andExpect(jsonPath("$.orphans").isEmpty());
  }
}
