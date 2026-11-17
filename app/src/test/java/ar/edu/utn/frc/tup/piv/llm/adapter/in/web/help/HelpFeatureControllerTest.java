package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.help;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.service.help.HelpFeatureDetail;
import ar.edu.utn.frc.tup.piv.llm.application.service.help.HelpFeatureIndex;
import ar.edu.utn.frc.tup.piv.llm.application.service.help.HelpFeatureQueryService;
import ar.edu.utn.frc.tup.piv.llm.application.service.help.HelpItem;
import ar.edu.utn.frc.tup.piv.llm.application.service.help.HelpManualInfo;
import ar.edu.utn.frc.tup.piv.llm.configuration.GatewayCallerDetails;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext.OrganizationScopeUnavailableException;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpAudience;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpAudienceForbiddenException;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpBlockType;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpInvalidParameterException;
import jakarta.servlet.http.HttpServletRequest;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

class HelpFeatureControllerTest {

  private static final Instant ACTIVATED = Instant.parse("2026-11-08T14:02:11Z");

  private HelpFeatureQueryService queryService;
  private HelpAudienceResolver audienceResolver;
  private OrganizationScopeContext organizationScope;
  private HelpFeatureController controller;
  private HttpServletRequest request;
  private final UUID organizationId = UUID.randomUUID();

  @BeforeEach
  void setUp() {
    queryService = mock(HelpFeatureQueryService.class);
    audienceResolver = mock(HelpAudienceResolver.class);
    organizationScope = mock(OrganizationScopeContext.class);
    request = mock(HttpServletRequest.class);
    controller = new HelpFeatureController(queryService, audienceResolver, organizationScope);
    when(organizationScope.assertedOrganization(request)).thenReturn(Optional.of(organizationId));
    when(audienceResolver.resolveAudience()).thenReturn(HelpAudience.ADMIN);
    UUID userId = UUID.randomUUID();
    var token = UsernamePasswordAuthenticationToken.authenticated(userId.toString(), null, List.of());
    token.setDetails(new GatewayCallerDetails(userId.toString(), "req-1", null, Set.of(), Set.of()));
    SecurityContextHolder.getContext().setAuthentication(token);
  }

  @AfterEach
  void clear() {
    SecurityContextHolder.clearContext();
  }

  @Test
  void indexReturnsOkWithTheManualAndTheGroups() {
    when(queryService.index(HelpAudience.ADMIN, organizationId)).thenReturn(new HelpFeatureIndex(
        new HelpManualInfo(HelpAudience.ADMIN, 3, ACTIVATED),
        List.of(new HelpFeatureIndex.Group(12, "Monitoreo",
            List.of(new HelpFeatureIndex.Feature("12.3", "Alertas", "Lista alertas."))))));

    ResponseEntity<HelpFeatureIndexResponse> response = controller.index(request);

    assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
    HelpFeatureIndexResponse body = response.getBody();
    assertThat(body.manual()).isEqualTo(new HelpFeatureIndexResponse.ManualInfo("ADMIN", 3, ACTIVATED));
    assertThat(body.groups().get(0).features().get(0))
        .isEqualTo(new HelpFeatureIndexResponse.Feature("12.3", "Alertas", "Lista alertas."));
  }

  @Test
  void indexWithoutAnActiveManualHasANullManualAndNoGroups() {
    when(queryService.index(HelpAudience.ADMIN, organizationId)).thenReturn(new HelpFeatureIndex(null, List.of()));

    HelpFeatureIndexResponse body = controller.index(request).getBody();

    assertThat(body.manual()).isNull();
    assertThat(body.groups()).isEmpty();
  }

  @Test
  void detailReturnsOkWithBlocksItemsAndReferences() {
    when(queryService.detail(HelpAudience.ADMIN, organizationId, "12.3")).thenReturn(new HelpFeatureDetail(
        "12.3", "Alertas", "/admin/alerts", "Lista alertas.", new HelpFeatureDetail.Group(12, "Monitoreo"),
        new HelpManualInfo(HelpAudience.ADMIN, 3, ACTIVATED), List.of("Menú lateral", "«Monitoreo»"),
        List.of(new HelpFeatureDetail.Block(HelpBlockType.LOGICA, 4,
            List.of(new HelpItem("Reglas", "", List.of(new HelpItem(null, "a", List.of())))))),
        List.of(new HelpFeatureDetail.Reference("12.2", "Umbrales"))));

    ResponseEntity<HelpFeatureDetailResponse> response = controller.detail("12.3", request);

    assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
    HelpFeatureDetailResponse body = response.getBody();
    assertThat(body.number()).isEqualTo("12.3");
    assertThat(body.route()).isEqualTo("/admin/alerts");
    assertThat(body.group()).isEqualTo(new HelpFeatureDetailResponse.Group(12, "Monitoreo"));
    assertThat(body.manual()).isEqualTo(new HelpFeatureDetailResponse.ManualInfo("ADMIN", 3, ACTIVATED));
    assertThat(body.location()).containsExactly("Menú lateral", "«Monitoreo»");
    assertThat(body.blocks().get(0).type()).isEqualTo("LOGICA");
    assertThat(body.blocks().get(0).label()).isEqualTo("Cómo funciona");
    assertThat(body.blocks().get(0).page()).isEqualTo(4);
    assertThat(body.blocks().get(0).items().get(0).children().get(0).text()).isEqualTo("a");
    assertThat(body.references()).containsExactly(new HelpFeatureDetailResponse.Reference("12.2", "Umbrales"));
  }

  @Test
  void aMalformedNumberIs400BeforeTouchingTheService() {
    for (String bad : new String[] {"12", "abc", "1234.1", "12.3.4", "12.", ".3", "12.3 "}) {
      assertThatThrownBy(() -> controller.detail(bad, request)).as(bad)
          .isInstanceOf(HelpInvalidParameterException.class);
    }
    verify(queryService, never()).detail(HelpAudience.ADMIN, organizationId, "12");
  }

  @Test
  void withoutAnyHelpPermissionIs403BeforeTheOrganizationError() {
    when(audienceResolver.resolveAudience()).thenThrow(new HelpAudienceForbiddenException("sin permiso"));
    when(organizationScope.assertedOrganization(request)).thenReturn(Optional.empty());
    when(organizationScope.organizationId()).thenReturn(Optional.empty());

    assertThatThrownBy(() -> controller.index(request)).isInstanceOf(HelpAudienceForbiddenException.class);
    assertThatThrownBy(() -> controller.detail("12.3", request)).isInstanceOf(HelpAudienceForbiddenException.class);
  }

  @Test
  void withoutOrganizationFailsWithTheOrganizationError() {
    when(organizationScope.assertedOrganization(request)).thenReturn(Optional.empty());
    when(organizationScope.organizationId()).thenReturn(Optional.empty());

    assertThatThrownBy(() -> controller.index(request)).isInstanceOf(OrganizationScopeUnavailableException.class);
    assertThatThrownBy(() -> controller.detail("12.3", request))
        .isInstanceOf(OrganizationScopeUnavailableException.class);
  }

  @Test
  void aServiceAccountIsRejected() {
    SecurityContextHolder.getContext().setAuthentication(
        UsernamePasswordAuthenticationToken.authenticated("servicio", null, List.of()));

    assertThatThrownBy(() -> controller.index(request)).isInstanceOf(CodedException.class);
    assertThatThrownBy(() -> controller.detail("12.3", request)).isInstanceOf(CodedException.class);
    verify(audienceResolver, never()).resolveAudience();
  }
}
