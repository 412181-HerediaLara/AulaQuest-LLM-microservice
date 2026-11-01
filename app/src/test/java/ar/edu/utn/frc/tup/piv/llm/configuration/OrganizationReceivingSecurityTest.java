package ar.edu.utn.frc.tup.piv.llm.configuration;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.junit.jupiter.web.SpringJUnitWebConfig;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;
import org.springframework.beans.factory.ObjectProvider;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.CourseOrganizationRegistry;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseOwnershipPort;
import org.springframework.context.annotation.Import;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.context.WebApplicationContext;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.setup.MockMvcBuilders.webAppContextSetup;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@SpringJUnitWebConfig(OrganizationReceivingSecurityTest.Config.class)
@TestPropertySource(properties = "app.api.public-path=/api/llm/public")
class OrganizationReceivingSecurityTest {
  private static final String ORG = "aaaaaaaa-0000-4000-8000-00000000000a";
  private static final String OTHER = "bbbbbbbb-0000-4000-8000-00000000000b";
  private static final String PATH = "/api/llm/v1/organization-probe";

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
    @Bean ProbeController probeController() { return new ProbeController(); }
  }

  @RestController
  static class ProbeController {
    @GetMapping(PATH)
    String probe() {
      return "reached";
    }
  }

  @Test
  void serviceOrganizationRulesRunInsideSecurityChain() throws Exception {
    mvc.perform(get(PATH).header(IdentityHeaders.PRINCIPAL_TYPE, "service")
        .header(IdentityHeaders.SERVICE_ID, "caller"))
        .andExpect(status().isForbidden())
        .andExpect(jsonPath("$.type").value("https://tpi.utn.frc/errors/organization-required"));
    mvc.perform(get(PATH).header(IdentityHeaders.PRINCIPAL_TYPE, "service")
        .header(IdentityHeaders.SERVICE_ID, "caller").header(IdentityHeaders.ORGANIZATION_ID, ORG)
        .param("organization_id", OTHER))
        .andExpect(status().isForbidden())
        .andExpect(jsonPath("$.type").value("https://tpi.utn.frc/errors/organization-mismatch"));
    mvc.perform(get(PATH).header(IdentityHeaders.PRINCIPAL_TYPE, "service")
        .header(IdentityHeaders.SERVICE_ID, "caller").header(IdentityHeaders.ORGANIZATION_ID, ORG)
        .param("organization_id", "invalid"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.type").value("https://tpi.utn.frc/errors/organization-malformed"));
    mvc.perform(get(PATH).header(IdentityHeaders.PRINCIPAL_TYPE, "service")
        .header(IdentityHeaders.SERVICE_ID, "caller").header(IdentityHeaders.ORGANIZATION_ID, ORG)
        .param("organization_id", ORG))
        .andExpect(status().isOk()).andExpect(content().string("reached"));
  }
}
