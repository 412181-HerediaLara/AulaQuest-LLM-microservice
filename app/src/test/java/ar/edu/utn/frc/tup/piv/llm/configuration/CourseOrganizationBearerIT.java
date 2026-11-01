package ar.edu.utn.frc.tup.piv.llm.configuration;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.CourseOrganizationRegistry;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AuditLoggingPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseOwnershipPort;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.stereotype.Controller;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ResponseBody;

@WebMvcTest(controllers = CourseOrganizationBearerIT.ScopeController.class,
    properties = {"app.security.trust-unsigned-bearer=true",
        "app.api.public-path=/api/llm/public", "llm.workbench.enabled=false"})
@Import({SecurityConfig.class, GatewayIdentityFilter.class, OrganizationReceivingFilter.class,
    CourseOrganizationGateFilter.class, OrganizationScopeContext.class,
    CourseOrganizationBearerIT.ScopeController.class})
class CourseOrganizationBearerIT {
  private static final UUID COURSE = UUID.fromString("5a0c0000-0000-4000-8000-000000000001");
  private static final UUID OWNER = UUID.fromString("00000000-0000-4000-8000-000000000002");

  @Autowired private MockMvc mvc;
  @MockitoBean private CourseOrganizationRegistry registry;
  @MockitoBean private CourseOwnershipPort ownership;
  @MockitoBean private AuditLoggingPort audit;

  @AfterEach
  void clear() {
    SecurityContextHolder.clearContext();
  }

  @Test
  void bearerBindsRegisteredCourseOwner() throws Exception {
    when(registry.find(COURSE)).thenReturn(Optional.of(OWNER));
    mvc.perform(get("/api/llm/courses/" + COURSE + "/scope")
        .header("Authorization", bearer()))
        .andExpect(status().isOk())
        .andExpect(content().string(OWNER.toString()));
    verify(ownership, never()).verify(any(), any());
    verify(registry, never()).claim(any(), any());
  }

  @Test
  void bearerGetsUniformNotFoundForUnknownCourse() throws Exception {
    when(registry.find(COURSE)).thenReturn(Optional.empty());
    mvc.perform(get("/api/llm/courses/" + COURSE + "/scope")
        .header("Authorization", bearer()))
        .andExpect(status().isNotFound())
        .andExpect(content().string(org.hamcrest.Matchers.containsString("not_found")));
    verify(ownership, never()).verify(any(), any());
    verify(registry, never()).claim(any(), any());
  }

  private static String bearer() {
    Base64.Encoder encoder = Base64.getUrlEncoder().withoutPadding();
    String header = encoder.encodeToString("{\"alg\":\"none\"}".getBytes(StandardCharsets.UTF_8));
    String payload = encoder.encodeToString(
        "{\"sub\":\"dev-user\",\"organization_id\":\"00000000-0000-4000-8000-000000000001\"}"
            .getBytes(StandardCharsets.UTF_8));
    return "Bearer " + header + "." + payload + ".x";
  }

  // Not a @RestController: CourseRouteDelegationCoverageTest walks those as
  // production routes, and this one only exposes the bound organization.
  @Controller
  static class ScopeController {
    private final OrganizationScopeContext scope;

    ScopeController(OrganizationScopeContext scope) {
      this.scope = scope;
    }

    @GetMapping("/api/llm/courses/{course}/scope")
    @ResponseBody
    String scope() {
      return scope.requireOrganizationId().toString();
    }
  }
}
