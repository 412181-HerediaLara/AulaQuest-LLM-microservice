package ar.edu.utn.frc.tup.piv.llm.moderation.api;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.LlmErrorCode;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.ApiExceptionHandler;
import ar.edu.utn.frc.tup.piv.llm.configuration.GatewayCallerDetails;
import ar.edu.utn.frc.tup.piv.llm.moderation.application.ModerationProvidersStatusService;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationRoutingMode;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationRoutingStatus;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;

class ModerationProvidersAdminControllerTest {

  private static final ModerationRoutingStatus STATUS = new ModerationRoutingStatus(
      ModerationRoutingMode.PRIORITY, List.of(
          new ModerationRoutingStatus.Provider("llama-guard", "openai/gpt-oss-safeguard-20b", 1,
            new ModerationRoutingStatus.State(true, true, "CLOSED", 1800L)),
          new ModerationRoutingStatus.Provider("omni-moderation", null, 2,
            new ModerationRoutingStatus.State(false, false, "OPEN", null))));

  @AfterEach
  void clearAuthentication() {
    SecurityContextHolder.clearContext();
  }

  @Test
  void anAdminUserFromTheGatewayReadsTheProvidersInSnakeCase() throws Exception {
    authenticateUser(Set.of("ADMIN"));
    MockMvc mvc = MockMvcBuilders.standaloneSetup(controller())
        .addPlaceholderValue("app.api.private-path", "/api/llm")
        .setControllerAdvice(new ApiExceptionHandler()).build();

    mvc.perform(MockMvcRequestBuilders.get("/api/llm/admin/moderation/providers"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.routing_mode").value("PRIORITY"))
        .andExpect(jsonPath("$.providers[0].provider").value("llama-guard"))
        .andExpect(jsonPath("$.providers[0].model").value("openai/gpt-oss-safeguard-20b"))
        .andExpect(jsonPath("$.providers[0].deciding").value(true))
        .andExpect(jsonPath("$.providers[0].timeout_ms").value(1800))
        .andExpect(jsonPath("$.providers[1].registered").value(false))
        .andExpect(jsonPath("$.providers[1].breaker").value("OPEN"))
        .andExpect(jsonPath("$.providers[1].model").doesNotExist())
        .andExpect(jsonPath("$.providers[1].timeout_ms").isEmpty());
  }

  @Test
  void aGatewayUserWithoutAdminIsForbidden() {
    authenticateUser(Set.of("PROFESSOR"));

    var error = catchThrowableOfType(() -> controller().providers(), CodedException.class);

    assertThat(LlmErrorCode.statusOf(error).value()).isEqualTo(403);
  }

  @Test
  void theAdminServiceWithTheScopeReadsTheProviders() {
    authenticateService(Set.of("llm.model-assignment.manage"), Set.of("ADMIN"));

    assertThat(controller().providers().providers()).hasSize(2);
  }

  @Test
  void aServiceWithoutTheScopeIsUnauthorized() {
    authenticateService(Set.of(), Set.of("ADMIN"));

    var error = catchThrowableOfType(() -> controller().providers(), CodedException.class);

    assertThat(LlmErrorCode.statusOf(error).value()).isEqualTo(401);
  }

  private static ModerationProvidersAdminController controller() {
    return new ModerationProvidersAdminController(
        new ModerationProvidersStatusService(() -> STATUS), "admin-service",
        "llm.model-assignment.manage", "");
  }

  private static void authenticateUser(Set<String> roles) {
    UUID userId = UUID.randomUUID();
    var auth = new UsernamePasswordAuthenticationToken(userId.toString(), "n/a",
        roles.stream().map(role -> new SimpleGrantedAuthority("ROLE_" + role)).toList());
    auth.setDetails(new GatewayCallerDetails(userId.toString(), "request", "trace", Set.of(), roles));
    SecurityContextHolder.getContext().setAuthentication(auth);
  }

  private static void authenticateService(Set<String> scopes, Set<String> roles) {
    var auth = new UsernamePasswordAuthenticationToken("admin-service", "n/a",
        scopes.stream().map(SimpleGrantedAuthority::new).toList());
    auth.setDetails(new GatewayCallerDetails(UUID.randomUUID().toString(), "request", "trace",
        Set.of(), roles));
    SecurityContextHolder.getContext().setAuthentication(auth);
  }
}
