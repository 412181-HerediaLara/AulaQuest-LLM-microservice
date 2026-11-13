package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.help;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.service.help.HelpFeatureRouteService;
import ar.edu.utn.frc.tup.piv.llm.configuration.GatewayCallerDetails;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpAudience;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpInvalidParameterException;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

class HelpFeatureRouteControllerTest {

  private HelpFeatureRouteService service;
  private HelpFeatureRouteController controller;
  private final UUID userId = UUID.randomUUID();

  @BeforeEach
  void setUp() {
    service = mock(HelpFeatureRouteService.class);
    controller = new HelpFeatureRouteController(service);
    var token = UsernamePasswordAuthenticationToken.authenticated(userId.toString(), null, List.of());
    token.setDetails(new GatewayCallerDetails(userId.toString(), "req-1", null, Set.of(), Set.of()));
    SecurityContextHolder.getContext().setAuthentication(token);
  }

  @AfterEach
  void clear() {
    SecurityContextHolder.clearContext();
  }

  private static HelpFeatureRouteService.Listing listing() {
    return new HelpFeatureRouteService.Listing(HelpAudience.ADMIN, 3,
        List.of(new HelpFeatureRouteService.Item("12.3", "Alertas", "/admin/alerts"),
            new HelpFeatureRouteService.Item("12.4", "Enviar", null)),
        List.of(new HelpFeatureRouteService.Orphan("Vieja", "/admin/viejo")));
  }

  @Test
  void listReturnsOkWithItemsAndOrphans() {
    when(service.list(HelpAudience.ADMIN, null, null)).thenReturn(listing());

    var response = controller.list("admin", new HelpRoutePageParameters(null, null, null, null));

    assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
    assertThat(response.getBody().manualVersion()).isEqualTo(3);
    assertThat(response.getBody().items().get(1).route()).isNull();
    assertThat(response.getBody().orphans().get(0).featureTitle()).isEqualTo("Vieja");
    assertThat(response.getBody().itemsPage()).isNull();
    assertThat(response.getBody().orphansPage()).isNull();
  }

  @Test
  void pageParametersReachTheServiceAndTheResponseCarriesThePageData() {
    var base = listing();
    when(service.list(HelpAudience.ADMIN, new HelpFeatureRouteService.Paging(1, 10),
        new HelpFeatureRouteService.Paging(0, 50)))
        .thenReturn(new HelpFeatureRouteService.Listing(base.audience(), 3, base.items(), base.orphans(),
            new HelpFeatureRouteService.PageInfo(1, 10, 12, 2), new HelpFeatureRouteService.PageInfo(0, 50, 1, 1)));

    var body = controller.list("ADMIN", new HelpRoutePageParameters(1, 10, 0, null)).getBody();

    assertThat(body.itemsPage()).isEqualTo(new HelpFeatureRouteResponse.Page(1, 10, 12, 2));
    assertThat(body.orphansPage()).isEqualTo(new HelpFeatureRouteResponse.Page(0, 50, 1, 1));
  }

  @Test
  void aNegativePageOrOutOfRangeSizeIs400BeforeTheService() {
    assertThatThrownBy(() -> controller.list("ADMIN", new HelpRoutePageParameters(-1, 10, null, null)))
        .isInstanceOf(HelpInvalidParameterException.class);
    assertThatThrownBy(() -> controller.list("ADMIN", new HelpRoutePageParameters(0, 0, null, null)))
        .isInstanceOf(HelpInvalidParameterException.class);
    assertThatThrownBy(() -> controller.list("ADMIN", new HelpRoutePageParameters(null, null, 0, 201)))
        .isInstanceOf(HelpInvalidParameterException.class);
    verify(service, never()).list(HelpAudience.ADMIN, null, null);
  }

  @Test
  void saveReturnsTheResultingListingAndRecordsTheUser() {
    when(service.save(HelpAudience.ADMIN,
        List.of(new HelpFeatureRouteService.Entry("12.3", "/admin/alerts")), userId, 3)).thenReturn(listing());

    var response = controller.save("ADMIN", new HelpFeatureRouteRequest(
        List.of(new HelpFeatureRouteRequest.Entry("12.3", "/admin/alerts"))), 3);

    assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
    assertThat(response.getBody().items()).hasSize(2);
  }

  @Test
  void deleteReturns204() {
    var response = controller.delete("ADMIN", "12.3", 3);

    assertThat(response.getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);
    verify(service).delete(HelpAudience.ADMIN, "12.3", 3);
  }

  @Test
  void unknownAudienceOrMalformedNumberIs400BeforeTheService() {
    assertThatThrownBy(() -> controller.list("NOPE", new HelpRoutePageParameters(null, null, null, null)))
        .isInstanceOf(HelpInvalidParameterException.class);
    assertThatThrownBy(() -> controller.save("NOPE", new HelpFeatureRouteRequest(List.of()), 3))
        .isInstanceOf(HelpInvalidParameterException.class);
    assertThatThrownBy(() -> controller.delete("NOPE", "12.3", 3)).isInstanceOf(HelpInvalidParameterException.class);
    assertThatThrownBy(() -> controller.delete("ADMIN", "12", 3)).isInstanceOf(HelpInvalidParameterException.class);
    verify(service, never()).delete(HelpAudience.ADMIN, "12", 3);
  }
}
