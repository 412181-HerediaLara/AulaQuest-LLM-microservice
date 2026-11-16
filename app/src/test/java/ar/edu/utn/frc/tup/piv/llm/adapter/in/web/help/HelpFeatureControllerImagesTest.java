package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.help;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.service.help.HelpFeatureDetail;
import ar.edu.utn.frc.tup.piv.llm.application.service.help.HelpFeatureQueryService;
import ar.edu.utn.frc.tup.piv.llm.application.service.help.HelpItem;
import ar.edu.utn.frc.tup.piv.llm.application.service.help.HelpManualInfo;
import ar.edu.utn.frc.tup.piv.llm.configuration.GatewayCallerDetails;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpAudience;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpBlockType;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpHighlightZone;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpStepImage;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

class HelpFeatureControllerImagesTest {

  private final ObjectMapper mapper = new ObjectMapper().findAndRegisterModules()
      .setSerializationInclusion(JsonInclude.Include.NON_NULL);

  private HelpFeatureQueryService queryService;
  private HelpFeatureController controller;
  private HttpServletRequest request;
  private final UUID organizationId = UUID.randomUUID();

  @BeforeEach
  void setUp() {
    queryService = mock(HelpFeatureQueryService.class);
    HelpAudienceResolver audienceResolver = mock(HelpAudienceResolver.class);
    OrganizationScopeContext organizationScope = mock(OrganizationScopeContext.class);
    request = mock(HttpServletRequest.class);
    when(organizationScope.assertedOrganization(request)).thenReturn(Optional.of(organizationId));
    when(audienceResolver.resolveAudience()).thenReturn(HelpAudience.STUDENT);
    UUID userId = UUID.randomUUID();
    var token = UsernamePasswordAuthenticationToken.authenticated(userId.toString(), null, List.of());
    token.setDetails(new GatewayCallerDetails(userId.toString(), "req-1", null, Set.of(), Set.of()));
    SecurityContextHolder.getContext().setAuthentication(token);
    controller = new HelpFeatureController(queryService, audienceResolver, organizationScope);
  }

  @AfterEach
  void clear() {
    SecurityContextHolder.clearContext();
  }

  private JsonNode detail(HelpBlockType type, List<HelpItem> items) {
    when(queryService.detail(HelpAudience.STUDENT, organizationId, "15.20")).thenReturn(new HelpFeatureDetail(
        "15.20", "Título", null, "Propósito.", new HelpFeatureDetail.Group(15, "Tu cuenta"),
        new HelpManualInfo(HelpAudience.STUDENT, 3, Instant.parse("2026-11-13T10:00:00Z")), List.of(),
        List.of(new HelpFeatureDetail.Block(type, 0, items)), List.of()));
    return mapper.valueToTree(controller.detail("15.20", request).getBody());
  }

  @Test
  void stepAndLocationItemsCarryTheirImage() {
    UUID imageId = UUID.randomUUID();
    HelpStepImage image = new HelpStepImage(imageId, "Menú abierto",
        List.of(new HelpHighlightZone(76.8, 13.6, 20.8, 5.9)), 800, 500);
    HelpItem step = new HelpItem(null, "Abrí el menú.", List.of(), null, image);

    for (HelpBlockType type : List.of(HelpBlockType.UBICACION, HelpBlockType.PROCEDIMIENTO)) {
      JsonNode item = detail(type, List.of(step)).get("blocks").get(0).get("items").get(0);

      assertThat(item.get("image").get("id").asText()).isEqualTo(imageId.toString());
      assertThat(item.get("image").get("alt").asText()).isEqualTo("Menú abierto");
      assertThat(item.get("image").get("zones")).hasSize(1);
      assertThat(item.has("rich_text")).isFalse();
    }
  }

  @Test
  void aBoldStepKeepsPlainTextAndAddsRichText() {
    HelpItem step = new HelpItem(null, "Tocá Guardar.", List.of(), "Tocá **Guardar**.", null);

    JsonNode item = detail(HelpBlockType.PROCEDIMIENTO, List.of(step)).get("blocks").get(0).get("items").get(0);

    assertThat(item.get("text").asText()).isEqualTo("Tocá Guardar.");
    assertThat(item.get("rich_text").asText()).isEqualTo("Tocá **Guardar**.");
    assertThat(item.has("image")).isFalse();
  }

  @Test
  void aGuideWithoutImagesSerializesAsBefore() throws Exception {
    HelpItem step = new HelpItem(null, "Tocá Guardar.", List.of(), null, null);

    JsonNode item = detail(HelpBlockType.PROCEDIMIENTO, List.of(step)).get("blocks").get(0).get("items").get(0);

    assertThat(mapper.writeValueAsString(item)).isEqualTo("{\"label\":null,\"text\":\"Tocá Guardar.\",\"children\":[]}");
  }
}
