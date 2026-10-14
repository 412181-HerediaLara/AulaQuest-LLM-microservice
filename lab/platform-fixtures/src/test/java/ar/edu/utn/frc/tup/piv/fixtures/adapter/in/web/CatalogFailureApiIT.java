package ar.edu.utn.frc.tup.piv.fixtures.adapter.in.web;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ar.edu.utn.frc.tup.piv.fixtures.AbstractPostgresIT;
import ar.edu.utn.frc.tup.piv.fixtures.application.port.out.CohortCatalogPort;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

/** Verifica que los fallos de infraestructura se devuelven como 5xx controlados en RFC 7807. */
class CatalogFailureApiIT extends AbstractPostgresIT {

  private static final String USER = "00000000-0000-4000-8000-000000000002";
  private static final String COHORTE = "00000000-0000-4000-8000-000000000201";

  @MockitoBean
  private CohortCatalogPort catalog;

  @Autowired
  private MockMvc mockMvc;

  @Test
  void caidaDeBaseDevuelve503SinDetallesInternos() throws Exception {
    when(catalog.findCohortsForUser(any())).thenThrow(new DataAccessResourceFailureException("connection refused"));
    mockMvc.perform(get("/api/course/course-cohorts/me").header("X-User-Id", USER))
        .andExpect(status().isServiceUnavailable())
        .andExpect(jsonPath("$.status").value(503))
        .andExpect(jsonPath("$.detail").value("La base del simulador no está disponible"));
  }

  @Test
  void errorNoPrevistoDevuelve500GenericoSinStacktrace() throws Exception {
    when(catalog.findMembership(eq(java.util.UUID.fromString(COHORTE)), any()))
        .thenThrow(new IllegalStateException("detalle interno"));
    mockMvc.perform(get("/api/course/course-cohorts/" + COHORTE + "/membership").queryParam("user_id", USER))
        .andExpect(status().isInternalServerError())
        .andExpect(jsonPath("$.detail").value("Error interno del simulador"));
  }
}
