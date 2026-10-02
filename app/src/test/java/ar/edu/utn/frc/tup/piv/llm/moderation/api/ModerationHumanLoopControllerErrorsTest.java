package ar.edu.utn.frc.tup.piv.llm.moderation.api;

import ar.edu.utn.frc.tup.piv.llm.configuration.IdentityHeaders;
import ar.edu.utn.frc.tup.piv.llm.moderation.api.dto.ResolveModerationIncidentRequest;
import ar.edu.utn.frc.tup.piv.llm.moderation.application.ModerationRetentionPolicyService;
import ar.edu.utn.frc.tup.piv.llm.moderation.application.port.ModerationIncidentResolveUseCase;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.ModerationIncidentRepositoryPort;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.server.ResponseStatusException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Error and access paths of the human-loop controllers (plan B, switched off by TEC-01) that the MockMvc tests do
 * not reach: resolve without identity or with an unknown incident, and the retention admin check.
 */
@SuppressWarnings("deprecation")
class ModerationHumanLoopControllerErrorsTest {

    private static final String REASON = "Motivo docente con mas de veinte caracteres";

    private final ModerationIncidentRepositoryPort incidents = mock(ModerationIncidentRepositoryPort.class);
    private final ModerationIncidentResolveController resolveController = new ModerationIncidentResolveController(
            new ModerationCourseAuthorization(), incidents, mock(ModerationIncidentResolveUseCase.class));
    private final ModerationRetentionPolicyService policies = mock(ModerationRetentionPolicyService.class);
    private final ModerationRetentionPolicyController retentionController = new ModerationRetentionPolicyController(policies);

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    private static HttpStatus statusOf(Runnable call) {
        try {
            call.run();
            return HttpStatus.OK;
        } catch (ResponseStatusException e) {
            return HttpStatus.valueOf(e.getStatusCode().value());
        }
    }

    @Test
    void resolveWithoutIdentityIsUnauthorized() {
        ResolveModerationIncidentRequest request = new ResolveModerationIncidentRequest("CONFIRMED", REASON, null);

        assertThat(statusOf(() -> resolveController.resolveIncident(UUID.randomUUID(), request, new HttpHeaders())))
                .isEqualTo(HttpStatus.UNAUTHORIZED);
    }

    @Test
    void resolveUnknownIncidentIsNotFound() {
        UUID incidentId = UUID.randomUUID();
        when(incidents.findById(incidentId)).thenReturn(Optional.empty());
        HttpHeaders headers = new HttpHeaders();
        SecurityContextHolder.getContext().setAuthentication(
                UsernamePasswordAuthenticationToken.authenticated("prof-1", null, List.of()));

        assertThatThrownBy(() -> resolveController.resolveIncident(incidentId,
                new ResolveModerationIncidentRequest("CONFIRMED", REASON, null), headers))
                .isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("Incidente no encontrado");
    }

    @Test
    void retentionUpdateInWorkbenchModeNeedsNoRoleAndDefaultsTheActor() {
        ReflectionTestUtils.setField(retentionController, "workbench", true);
        when(policies.updatePolicies(anyMap(), eq("ADMIN"))).thenReturn(Map.of("BLOCK_CONFIRMED", 30));

        assertThat(retentionController.updateRetentionPolicies(Map.of("BLOCK_CONFIRMED", 30)).getBody())
                .containsEntry("BLOCK_CONFIRMED", 30);
    }

    @Test
    void retentionUpdateAcceptsAnAdminAuthorityFromSpringSecurity() {
        SecurityContextHolder.getContext().setAuthentication(UsernamePasswordAuthenticationToken.authenticated(
                "admin-7", null, List.of(new SimpleGrantedAuthority("ROLE_STUDENT"), new SimpleGrantedAuthority("ROLE_ADMIN"))));
        when(policies.updatePolicies(anyMap(), eq("admin-7"))).thenReturn(Map.of());

        assertThat(statusOf(() -> retentionController.updateRetentionPolicies(Map.of())))
                .isEqualTo(HttpStatus.OK);
    }

    @Test
    void retentionUpdateWithoutAdminIsForbidden() {
        SecurityContextHolder.getContext().setAuthentication(UsernamePasswordAuthenticationToken.authenticated(
                "student-1", null, List.of(new SimpleGrantedAuthority("ROLE_STUDENT"))));
        assertThat(statusOf(() -> retentionController.updateRetentionPolicies(Map.of())))
                .isEqualTo(HttpStatus.FORBIDDEN);
        SecurityContextHolder.clearContext();
        assertThat(statusOf(() -> retentionController.updateRetentionPolicies(Map.of())))
                .isEqualTo(HttpStatus.FORBIDDEN);
    }
}
