package ar.edu.utn.frc.tup.piv.llm.adapter.out.http;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import ar.edu.utn.frc.tup.p4.authz.AuthzProperties;
import ar.edu.utn.frc.tup.p4.authz.PermissionDeniedException;
import ar.edu.utn.frc.tup.p4.authz.PermissionEvaluator;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.configuration.GatewayCallerDetails;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

class PermissionSkillAdministrationAdapterTest {
  private final PermissionEvaluator evaluator = mock(PermissionEvaluator.class);
  private final PermissionSkillAdministrationAdapter adapter =
      new PermissionSkillAdministrationAdapter(evaluator, new AuthzProperties());

  @AfterEach
  void clearContexts() {
    SecurityContextHolder.clearContext();
    RequestContextHolder.resetRequestAttributes();
  }

  @Test
  void acceptsTheMatchingHumanPrincipalHoldingThePermission() {
    UUID userId = UUID.randomUUID();
    setPrincipal(userId.toString(), userId.toString());

    assertThat(adapter.holdsSkillAdministration(userId, new CallerIdentity("user", userId, "req", null)))
        .isTrue();
    verify(evaluator).require(any(), eq("llm.skill-admin.write"), eq(new String[] {"ADMIN"}));
  }

  @Test
  void rejectsAHumanPrincipalWithoutThePermission() {
    UUID userId = UUID.randomUUID();
    setPrincipal(userId.toString(), userId.toString());
    doThrow(new PermissionDeniedException()).when(evaluator).require(any(), eq("llm.skill-admin.write"), any());

    assertThat(adapter.holdsSkillAdministration(userId, new CallerIdentity("user", userId, "req", null)))
        .isFalse();
  }

  @Test
  void rejectsADelegatingServicePrincipalWithoutAskingTheEvaluator() {
    UUID userId = UUID.randomUUID();
    setPrincipal("calibration-service", userId.toString());

    assertThat(adapter.holdsSkillAdministration(userId, new CallerIdentity("service", userId, "req", null)))
        .isFalse();
    verifyNoInteractions(evaluator);
  }

  private void setPrincipal(String name, String authenticatedUser) {
    var auth = UsernamePasswordAuthenticationToken.authenticated(name, null, java.util.List.of());
    auth.setDetails(new GatewayCallerDetails(authenticatedUser, "req", null, Set.of("ADMIN")));
    SecurityContextHolder.getContext().setAuthentication(auth);
    RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(new MockHttpServletRequest()));
  }
}
