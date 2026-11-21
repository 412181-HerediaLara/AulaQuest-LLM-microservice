package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.studentkey;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.ArgumentMatchers.anyString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.ApiExceptionHandler;
import ar.edu.utn.frc.tup.piv.llm.application.studentkey.StudentAssistantKeyService;
import ar.edu.utn.frc.tup.piv.llm.application.studentkey.StudentKeyCourseViewService;
import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.env.PropertySource;
import org.springframework.core.env.PropertySourcesPropertyResolver;
import org.springframework.core.env.MutablePropertySources;
import org.springframework.core.io.FileSystemResource;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/** Fija el contrato real de la prueba de conexión sin cuerpo (H15) y los valores por defecto
 * de endurecimiento de las keys del alumno (H30, research.md R-6). */
class StudentAssistantKeyControllerTest {
  private static final String URL = "/api/llm/me/assistant-key/openai/connection-test";

  private MockMvc mvc;
  private StudentAssistantKeyService service;
  private final UUID student = UUID.randomUUID();

  @BeforeEach
  void setUp() {
    service = mock(StudentAssistantKeyService.class);
    var controller = new StudentAssistantKeyController(service, mock(StudentKeyCourseViewService.class));
    mvc = MockMvcBuilders.standaloneSetup(controller)
        .setControllerAdvice(new ApiExceptionHandler())
        .addPlaceholderValue("app.api.private-path", "/api/llm")
        .build();
    SecurityContextHolder.getContext().setAuthentication(new TestingAuthenticationToken(student.toString(), "n"));
  }

  @AfterEach
  void tearDown() {
    SecurityContextHolder.clearContext();
  }

  @Test
  void connectionTestWithoutBodyAndWithoutContentTypeTestsTheStoredKey() throws Exception {
    when(service.testStored(student, "openai", java.util.List.of())).thenReturn(42L);

    mvc.perform(post(URL))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.ok").value(true))
        .andExpect(jsonPath("$.latency_ms").value(42));

    verify(service, never()).testNew(org.mockito.ArgumentMatchers.any(), anyString(), anyString(), org.mockito.ArgumentMatchers.anyList());
  }

  @Test
  void connectionTestWithEmptyJsonObjectTestsTheStoredKey() throws Exception {
    when(service.testStored(student, "openai", java.util.List.of())).thenReturn(7L);

    mvc.perform(post(URL).contentType(MediaType.APPLICATION_JSON).content("{}"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.latency_ms").value(7));
  }

  @Test
  void connectionTestWithTextPlainContentTypeIsRejectedAs415() throws Exception {
    // Comportamiento real: aun sin contenido, un Content-Type distinto de JSON responde 415 y no prueba nada.
    mvc.perform(post(URL).contentType(MediaType.TEXT_PLAIN))
        .andExpect(status().isUnsupportedMediaType());

    verify(service, never()).testStored(org.mockito.ArgumentMatchers.any(), anyString(), org.mockito.ArgumentMatchers.anyList());
  }

  @Test
  void connectionTestWithApiKeyTestsThatKeyWithoutStoringIt() throws Exception {
    when(service.testNew(student, "openai", "sk-test", java.util.List.of())).thenReturn(9L);

    mvc.perform(post(URL).contentType(MediaType.APPLICATION_JSON).content("{\"api_key\":\"sk-test\"}"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.latency_ms").value(9));

    verify(service, never()).testStored(org.mockito.ArgumentMatchers.any(), anyString(), org.mockito.ArgumentMatchers.anyList());
  }

  @Test
  void hardeningDefaultsMatchResearchR6() throws IOException {
    Path yml = Path.of("src", "main", "resources", "application.yml");
    List<PropertySource<?>> loaded = new YamlPropertySourceLoader()
        .load("application", new FileSystemResource(yml));
    var sources = new MutablePropertySources();
    loaded.forEach(sources::addLast);
    var env = new PropertySourcesPropertyResolver(sources);

    assertThat(env.getProperty("llm.student-keys.limits.connection-tests-per-hour", Integer.class)).isEqualTo(10);
    assertThat(env.getProperty("llm.student-keys.limits.saves-per-hour", Integer.class)).isEqualTo(5);
    assertThat(env.getProperty("llm.student-keys.suspend-after-failures", Integer.class)).isEqualTo(5);
    assertThat(env.getProperty("llm.student-keys.allowed-hosts")).isEmpty();
    assertThat(env.getProperty("llm.student-keys.admitted-providers")).isEmpty();
    assertThat(env.getProperty("llm.student-keys.allow-insecure-http", Boolean.class)).isFalse();
  }
}
