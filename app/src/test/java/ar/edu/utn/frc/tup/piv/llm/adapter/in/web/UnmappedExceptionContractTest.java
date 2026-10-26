package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.empty;
import static org.hamcrest.Matchers.matchesPattern;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.dao.InvalidDataAccessApiUsageException;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.converter.json.Jackson2ObjectMapperBuilder;
import org.springframework.mock.web.MockServletContext;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.context.support.AnnotationConfigWebApplicationContext;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;

/** Sin comodines de IAE/ISE: lo que no tiene manejador propio sale como 500 sin detalle interno. */
class UnmappedExceptionContractTest {
  private static final String LEAK =
      "LLM_CREDENTIALS_MASTER_KEY 3f2b8c1e-aaaa-bbbb-cccc-1234567890ab java.lang.IllegalStateException";
  private static final AtomicReference<RuntimeException> THROWN = new AtomicReference<>();

  private AnnotationConfigWebApplicationContext context;
  private MockMvc mvc;

  @BeforeEach
  void setUp() {
    context = new AnnotationConfigWebApplicationContext();
    context.setServletContext(new MockServletContext());
    context.register(Config.class);
    context.refresh();
    mvc = MockMvcBuilders.webAppContextSetup(context).build();
  }

  @AfterEach
  void tearDown() {
    context.close();
  }

  @Test
  void aBareIllegalArgumentIsAnInternalErrorWithoutItsMessage() throws Exception {
    THROWN.set(new IllegalArgumentException(LEAK));

    assertInternalError();
  }

  @Test
  void aBareIllegalStateIsAnInternalErrorWithoutItsMessage() throws Exception {
    THROWN.set(new IllegalStateException(LEAK));

    assertInternalError();
  }

  @Test
  void aPersistenceWrapperAroundAnIllegalStateIsAnInternalError() throws Exception {
    THROWN.set(new InvalidDataAccessApiUsageException(LEAK, new IllegalStateException(LEAK)));

    assertInternalError();
  }

  @Test
  void aResponseStatusExceptionKeepsItsOwnHandler() throws Exception {
    THROWN.set(new ResponseStatusException(HttpStatus.NOT_FOUND, "No existe"));

    mvc.perform(get("/boom"))
        .andExpect(status().isNotFound())
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));
  }

  private void assertInternalError() throws Exception {
    mvc.perform(get("/boom"))
        .andExpect(status().isInternalServerError())
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
        .andExpect(jsonPath("$.status").value(500))
        .andExpect(jsonPath("$.code").value("INTERNAL_ERROR"))
        .andExpect(jsonPath("$.params").isMap())
        .andExpect(jsonPath("$.params").isEmpty())
        .andExpect(jsonPath("$.errors").value(empty()))
        .andExpect(jsonPath("$.timestamp")
            .value(matchesPattern("\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}:\\d{2}(\\.\\d+)?Z")))
        .andExpect(jsonPath("$.detail").value(not(containsString("LLM_CREDENTIALS"))))
        .andExpect(jsonPath("$.detail").value(not(containsString("3f2b8c1e"))))
        .andExpect(jsonPath("$.detail").value(not(containsString("Exception"))));
  }

  @RestController
  static class Boom {
    @GetMapping("/boom")
    String boom() {
      throw THROWN.get();
    }
  }

  @Configuration
  @EnableWebMvc
  static class Config {
    @Bean
    Boom boom() {
      return new Boom();
    }

    @Bean
    ApiExceptionHandler apiExceptionHandler() {
      return new ApiExceptionHandler();
    }

    @Bean
    ObjectMapper objectMapper() {
      return Jackson2ObjectMapperBuilder.json().build();
    }

    @Bean
    UnexpectedErrorResolver unexpectedErrorResolver(ObjectMapper objectMapper) {
      return new UnexpectedErrorResolver(objectMapper);
    }
  }
}
