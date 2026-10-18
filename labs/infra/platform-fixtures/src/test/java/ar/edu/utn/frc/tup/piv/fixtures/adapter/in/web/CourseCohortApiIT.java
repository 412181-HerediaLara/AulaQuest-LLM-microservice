package ar.edu.utn.frc.tup.piv.fixtures.adapter.in.web;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ar.edu.utn.frc.tup.piv.fixtures.AbstractPostgresIT;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

class CourseCohortApiIT extends AbstractPostgresIT {

  private static final String PROFESOR = "00000000-0000-4000-8000-000000000002";
  private static final String GESTOR = "00000000-0000-4000-8000-000000000003";
  private static final String LECTOR = "00000000-0000-4000-8000-000000000004";
  private static final String ADMIN = "00000000-0000-4000-8000-000000000001";
  private static final String COHORTE_2026_1 = "00000000-0000-4000-8000-000000000201";
  private static final String COHORTE_INEXISTENTE = "00000000-0000-4000-8000-0000000009ff";

  @Autowired
  private MockMvc mockMvc;

  @Test
  void meDevuelve200ConLasCohortesDelUsuarioYPropagaRequestId() throws Exception {
    mockMvc.perform(get("/api/course/course-cohorts/me")
            .header("X-User-Id", PROFESOR)
            .header("X-Request-Id", "req-prof-1")
            .header("traceparent", "00-0af7651916cd43dd8448eb211c80319c-b7ad6b7169203331-01"))
        .andExpect(status().isOk())
        .andExpect(header().string("X-Request-Id", "req-prof-1"))
        .andExpect(header().string("traceparent", "00-0af7651916cd43dd8448eb211c80319c-b7ad6b7169203331-01"))
        // V3: el Profesor de laboratorio es docente de todas las cohortes sembradas.
        .andExpect(jsonPath("$.length()").value(4))
        .andExpect(jsonPath("$[?(@.course_code == 'PRG1' && @.cohort_name == '2026-1')].cohort_status")
            .value(org.hamcrest.Matchers.contains("ACTIVE")))
        .andExpect(jsonPath("$[*].role", org.hamcrest.Matchers.everyItem(org.hamcrest.Matchers.is("PROFESSOR"))));
  }

  @Test
  void meDelGestorDevuelveTodasSusCohortes() throws Exception {
    mockMvc.perform(get("/api/course/course-cohorts/me").header("X-User-Id", GESTOR))
        .andExpect(status().isOk())
        // 3 cohortes semilla + la cohorte Workbench (V3).
        .andExpect(jsonPath("$.length()").value(4))
        .andExpect(jsonPath("$[*].role", org.hamcrest.Matchers.everyItem(org.hamcrest.Matchers.is("GESTOR"))));
  }

  @Test
  void meSinCabeceraXUserIdDevuelve400ProblemDetail() throws Exception {
    mockMvc.perform(get("/api/course/course-cohorts/me"))
        .andExpect(status().isBadRequest())
        .andExpect(header().string("Content-Type", MediaType.APPLICATION_PROBLEM_JSON_VALUE))
        .andExpect(jsonPath("$.status").value(400));
  }

  @Test
  void meConXUserIdNoUuidDevuelve400() throws Exception {
    mockMvc.perform(get("/api/course/course-cohorts/me").header("X-User-Id", "no-es-uuid"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.detail").value("X-User-Id debe ser un UUID válido"));
  }

  @Test
  void membershipDeProfesorDevuelveLecturaYEscritura() throws Exception {
    mockMvc.perform(get("/api/course/course-cohorts/" + COHORTE_2026_1 + "/membership")
            .queryParam("user_id", PROFESOR))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.role").value("PROFESSOR"))
        .andExpect(jsonPath("$.cohort_status").value("ACTIVE"))
        .andExpect(jsonPath("$.can_read").value(true))
        .andExpect(jsonPath("$.can_write").value(true));
  }

  @Test
  void membershipDeGestorDevuelveLecturaYEscritura() throws Exception {
    mockMvc.perform(get("/api/course/course-cohorts/" + COHORTE_2026_1 + "/membership")
            .queryParam("user_id", GESTOR))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.role").value("GESTOR"))
        .andExpect(jsonPath("$.can_write").value(true));
  }

  @Test
  void membershipDeProfesorDeSoloLecturaNoPuedeEscribir() throws Exception {
    mockMvc.perform(get("/api/course/course-cohorts/" + COHORTE_2026_1 + "/membership")
            .queryParam("user_id", LECTOR))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.role").value("PROFESSOR_READ_ONLY"))
        .andExpect(jsonPath("$.can_read").value(true))
        .andExpect(jsonPath("$.can_write").value(false));
  }

  @Test
  void membershipDeUsuarioSinMembresiaDevuelve404() throws Exception {
    mockMvc.perform(get("/api/course/course-cohorts/" + COHORTE_2026_1 + "/membership")
            .queryParam("user_id", ADMIN))
        .andExpect(status().isNotFound())
        .andExpect(header().string("Content-Type", MediaType.APPLICATION_PROBLEM_JSON_VALUE))
        .andExpect(jsonPath("$.status").value(404));
  }

  @Test
  void membershipDeCohorteInexistenteDevuelve404() throws Exception {
    mockMvc.perform(get("/api/course/course-cohorts/" + COHORTE_INEXISTENTE + "/membership")
            .queryParam("user_id", PROFESOR))
        .andExpect(status().isNotFound());
  }

  @Test
  void membershipSinUserIdDevuelve400() throws Exception {
    mockMvc.perform(get("/api/course/course-cohorts/" + COHORTE_2026_1 + "/membership"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.status").value(400));
  }

  @Test
  void membershipConUserIdOCohorteNoUuidDevuelve400() throws Exception {
    mockMvc.perform(get("/api/course/course-cohorts/" + COHORTE_2026_1 + "/membership")
            .queryParam("user_id", "xyz"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.detail").value("user_id debe ser un UUID válido"));
    mockMvc.perform(get("/api/course/course-cohorts/abc/membership").queryParam("user_id", PROFESOR))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.detail").value("id de cohorte debe ser un UUID válido"));
  }
}
