package ar.edu.utn.frc.tup.piv.fixtures.adapter.in.web;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

class ChallengeCatalogControllerTest {

  private static final String PATH =
      "/api/challenge/course-cohorts/00000000-0000-4000-8000-000000000201/challenges";

  private final MockMvc mvc = MockMvcBuilders
      .standaloneSetup(new ChallengeCatalogController())
      .setControllerAdvice(new ApiExceptionHandler())
      .build();

  @Test
  void listaTodosLosDesafiosSinFiltrarPorEstado() throws Exception {
    mvc.perform(get(PATH))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.length()").value(5))
        .andExpect(jsonPath("$[0].id").value("00000000-0000-4000-8000-000000000301"))
        .andExpect(jsonPath("$[0].title").value("Calculadora de promedios"))
        .andExpect(jsonPath("$[3].status").value("DRAFT"))
        .andExpect(jsonPath("$[4].status").value("ARCHIVED"));
  }

  @Test
  void cohorteQueNoEsUuidEsSolicitudInvalida() throws Exception {
    mvc.perform(get("/api/challenge/course-cohorts/no-es-uuid/challenges"))
        .andExpect(status().isBadRequest());
  }
}
