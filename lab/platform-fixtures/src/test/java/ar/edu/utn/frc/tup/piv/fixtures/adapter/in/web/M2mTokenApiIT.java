package ar.edu.utn.frc.tup.piv.fixtures.adapter.in.web;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ar.edu.utn.frc.tup.piv.fixtures.AbstractPostgresIT;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

class M2mTokenApiIT extends AbstractPostgresIT {

  private static final String PATH = "/api/users/public/auth/token";
  private static final String BODY_OK = """
      {"clientId":"llm-service","clientSecret":"fixture-llm-service-secret",
       "grantType":"client_credentials","scope":"course.enrollment.read","audience":"course-service"}
      """;

  @Autowired
  private MockMvc mockMvc;

  @Test
  void emiteTokenParaCredencialesFixtureConFormatoDelCliente() throws Exception {
    mockMvc.perform(post(PATH).contentType(MediaType.APPLICATION_JSON).content(BODY_OK))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.access_token").value(org.hamcrest.Matchers.startsWith("eyJhbGciOiJIUzI1NiI")))
        .andExpect(jsonPath("$.token_type").value("Bearer"))
        .andExpect(jsonPath("$.expires_in").value(3600))
        .andExpect(jsonPath("$.scope").value("course.enrollment.read"));
  }

  @Test
  void aceptaClaveEnSnakeCase() throws Exception {
    String body = """
        {"client_id":"llm-service","client_secret":"fixture-llm-service-secret",
         "grant_type":"client_credentials","scope":"course.enrollment.read","audience":"course-service"}
        """;
    mockMvc.perform(post(PATH).contentType(MediaType.APPLICATION_JSON).content(body))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.access_token").exists());
  }

  @Test
  void secretoIncorrectoDevuelve401() throws Exception {
    String body = BODY_OK.replace("fixture-llm-service-secret", "otro-secreto");
    mockMvc.perform(post(PATH).contentType(MediaType.APPLICATION_JSON).content(body))
        .andExpect(status().isUnauthorized())
        .andExpect(jsonPath("$.status").value(401));
  }

  @Test
  void grantNoSoportadoDevuelve400() throws Exception {
    String body = BODY_OK.replace("client_credentials", "password");
    mockMvc.perform(post(PATH).contentType(MediaType.APPLICATION_JSON).content(body))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.detail").value("grantType no soportado: solo client_credentials"));
  }

  @Test
  void audienciaOScopeNoAsignadosAlClienteDevuelven403() throws Exception {
    String audiencia = BODY_OK.replace("course-service", "llm-service");
    mockMvc.perform(post(PATH).contentType(MediaType.APPLICATION_JSON).content(audiencia))
        .andExpect(status().isForbidden())
        .andExpect(jsonPath("$.status").value(403));
    String scope = BODY_OK.replace("course.enrollment.read", "course.write");
    mockMvc.perform(post(PATH).contentType(MediaType.APPLICATION_JSON).content(scope))
        .andExpect(status().isForbidden())
        .andExpect(jsonPath("$.status").value(403));
  }

  @Test
  void clienteDeOtroServicioConSuScopeEmiteTokenParaSuAudiencia() throws Exception {
    String body = """
        {"clientId":"chat-service","clientSecret":"fixture-chat-service-secret",
         "grantType":"client_credentials","scope":"moderation:decide","audience":"llm-service"}
        """;
    mockMvc.perform(post(PATH).contentType(MediaType.APPLICATION_JSON).content(body))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.scope").value("moderation:decide"));
  }

  @Test
  void clienteSinScopeAsignadoDevuelve403() throws Exception {
    String body = """
        {"clientId":"chat-service","clientSecret":"fixture-chat-service-secret",
         "grantType":"client_credentials","scope":"course.enrollment.read","audience":"course-service"}
        """;
    mockMvc.perform(post(PATH).contentType(MediaType.APPLICATION_JSON).content(body))
        .andExpect(status().isForbidden());
  }

  @Test
  void practiceServiceEmiteTokenParaFlujosDeClaseC() throws Exception {
    String body = """
        {"clientId":"practice-service","clientSecret":"fixture-practice-service-secret",
         "grantType":"client_credentials","scope":"llm.evaluation.read llm.tutor.interact llm.rag.query",
         "audience":"llm-service"}
        """;
    mockMvc.perform(post(PATH).contentType(MediaType.APPLICATION_JSON).content(body))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.scope").value("llm.evaluation.read llm.tutor.interact llm.rag.query"));
  }

  @Test
  void practiceServiceNoPuedeSolicitarScopeNoAsignado() throws Exception {
    String body = """
        {"clientId":"practice-service","clientSecret":"fixture-practice-service-secret",
         "grantType":"client_credentials","scope":"llm.generator.manage","audience":"llm-service"}
        """;
    mockMvc.perform(post(PATH).contentType(MediaType.APPLICATION_JSON).content(body))
        .andExpect(status().isForbidden())
        .andExpect(jsonPath("$.status").value(403));
  }

  @Test
  void practiceServiceConSecretoIncorrectoDevuelve401() throws Exception {
    String body = """
        {"clientId":"practice-service","clientSecret":"secreto-invalido",
         "grantType":"client_credentials","scope":"llm.evaluation.read","audience":"llm-service"}
        """;
    mockMvc.perform(post(PATH).contentType(MediaType.APPLICATION_JSON).content(body))
        .andExpect(status().isUnauthorized())
        .andExpect(jsonPath("$.status").value(401));
  }

  @Test
  void campoObligatorioVacioDevuelve400() throws Exception {
    String body = BODY_OK.replace("\"clientId\":\"llm-service\"", "\"clientId\":\" \"");
    mockMvc.perform(post(PATH).contentType(MediaType.APPLICATION_JSON).content(body))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.detail").value("clientId es obligatorio"));
  }

  @Test
  void jsonMalformadoDevuelve400() throws Exception {
    mockMvc.perform(post(PATH).contentType(MediaType.APPLICATION_JSON).content("{ no-json"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.status").value(400));
  }
}
