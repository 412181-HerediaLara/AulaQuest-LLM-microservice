package ar.edu.utn.frc.tup.piv.llm.configuration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.setup.MockMvcBuilders.webAppContextSetup;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.CourseOrganizationRegistry;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseOwnershipPort;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.junit.jupiter.web.SpringJUnitWebConfig;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/** The async dispatch that finishes an SSE response must not be authorized again
 * without the security context (it logged AccessDenied after a 200). */
@SpringJUnitWebConfig(AsyncDispatchSecurityTest.Config.class)
@TestPropertySource(properties = "app.api.public-path=/api/llm/public")
class AsyncDispatchSecurityTest {
  private static final String ORG = "aaaaaaaa-0000-4000-8000-00000000000a";
  private static final String PATH = "/api/llm/v1/stream-probe";

  @Autowired private WebApplicationContext context;
  private MockMvc mvc;

  @BeforeEach
  void setUp() {
    mvc = webAppContextSetup(context).apply(springSecurity()).build();
  }

  @Configuration
  @EnableWebMvc
  @EnableWebSecurity
  @Import(SecurityConfig.class)
  static class Config {
    @Bean ObjectMapper mapper() { return new ObjectMapper(); }
    @Bean GatewayIdentityFilter identity() { return new GatewayIdentityFilter(); }
    @Bean OrganizationReceivingFilter receiving(ObjectMapper mapper) {
      return new OrganizationReceivingFilter(mapper);
    }
    @Bean CourseOrganizationGateFilter gate(ObjectProvider<OrganizationScopeContext> scope,
        ObjectProvider<CourseOrganizationRegistry> registry, ObjectProvider<CourseOwnershipPort> ownership,
        ObjectMapper mapper) {
      return new CourseOrganizationGateFilter(scope, registry, ownership, mapper);
    }
    @Bean StreamProbe streamProbe() { return new StreamProbe(); }
  }

  @RestController
  static class StreamProbe {
    @GetMapping(path = PATH, produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    SseEmitter stream() {
      SseEmitter emitter = new SseEmitter(5000L);
      Thread.ofVirtual().start(() -> {
        try {
          emitter.send("hello");
          emitter.complete();
        } catch (IOException e) {
          emitter.completeWithError(e);
        }
      });
      return emitter;
    }
  }

  @Test
  void asyncDispatchOfAnAuthorizedStreamIsNotDenied() throws Exception {
    MvcResult started = mvc.perform(get(PATH).accept(MediaType.TEXT_EVENT_STREAM)
        .header(IdentityHeaders.PRINCIPAL_TYPE, "service").header(IdentityHeaders.SERVICE_ID, "caller")
        .header(IdentityHeaders.ORGANIZATION_ID, ORG))
        .andExpect(request().asyncStarted()).andReturn();
    started.getAsyncResult(5000);

    MvcResult done = mvc.perform(asyncDispatch(started)).andExpect(status().isOk()).andReturn();

    assertThat(done.getResponse().getContentAsString()).contains("hello");
  }

  @Test
  void aStreamWithoutIdentityIsStillRejectedOnTheRequestDispatch() throws Exception {
    mvc.perform(get(PATH).accept(MediaType.TEXT_EVENT_STREAM)).andExpect(status().isUnauthorized());
  }
}
