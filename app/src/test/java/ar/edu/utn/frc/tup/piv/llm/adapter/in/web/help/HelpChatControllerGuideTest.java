package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.help;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.service.help.HelpChatGuide;
import ar.edu.utn.frc.tup.piv.llm.application.service.help.HelpChatResult;
import ar.edu.utn.frc.tup.piv.llm.application.service.help.HelpChatService;
import ar.edu.utn.frc.tup.piv.llm.configuration.GatewayCallerDetails;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpAudience;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpHighlightZone;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpStepImage;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

class HelpChatControllerGuideTest {

  // Misma regla global que application.yml: no se serializan los nulos.
  private final ObjectMapper mapper = new ObjectMapper().setSerializationInclusion(JsonInclude.Include.NON_NULL);

  private final UUID sessionId = UUID.randomUUID();
  private HelpChatService chatService;
  private HelpChatController controller;
  private HttpServletRequest request;

  @BeforeEach
  void setUp() {
    chatService = mock(HelpChatService.class);
    HelpAudienceResolver audienceResolver = mock(HelpAudienceResolver.class);
    OrganizationScopeContext organizationScope = mock(OrganizationScopeContext.class);
    request = mock(HttpServletRequest.class);
    UUID organizationId = UUID.randomUUID();
    UUID userId = UUID.randomUUID();
    when(organizationScope.assertedOrganization(request)).thenReturn(Optional.of(organizationId));
    when(audienceResolver.resolveAudience()).thenReturn(HelpAudience.STUDENT);
    var token = UsernamePasswordAuthenticationToken.authenticated(userId.toString(), null, List.of());
    token.setDetails(new GatewayCallerDetails(userId.toString(), "req-1", null, Set.of(), Set.of()));
    SecurityContextHolder.getContext().setAuthentication(token);
    controller = new HelpChatController(chatService, audienceResolver, organizationScope);
  }

  @AfterEach
  void clear() {
    SecurityContextHolder.clearContext();
  }

  private JsonNode post(HelpChatResult result) {
    when(chatService.chat(any(), any(), any())).thenReturn(result);
    return mapper.valueToTree(controller.chat(new HelpChatRequest(sessionId, "hola"), request).getBody());
  }

  @Test
  void aReplyWithoutGuideIsExactlySessionIdAndReply() throws Exception {
    JsonNode body = post(new HelpChatResult(sessionId, "Listo"));

    assertThat(mapper.writeValueAsString(body))
        .isEqualTo("{\"session_id\":\"" + sessionId + "\",\"reply\":\"Listo\"}");
  }

  @Test
  void aGuideTravelsInSnakeCaseWithTheImageAndOmitsWhatIsMissing() {
    UUID imageId = UUID.randomUUID();
    HelpStepImage image = new HelpStepImage(imageId, "Botón", List.of(new HelpHighlightZone(76.8, 13.6, 20.8, 5.9),
        new HelpHighlightZone(1, 2, 3, 4)), 800, 500);
    HelpChatGuide guide = new HelpChatGuide("15.20", "Título", null, 2, List.of("Menú", "«Mi perfil»"), "/profile",
        "Una nota.", List.of(
            new HelpChatGuide.Step("LOCATION", 1, "Abrí el menú.", null, image),
            new HelpChatGuide.Step("STEP", 1, "Tocá **Guardar**.", List.of("Un detalle."), null)),
        List.of(new HelpChatGuide.Suggestion("¿Qué es?", "¿Qué es?")));

    JsonNode body = post(new HelpChatResult(sessionId, "reply", guide));

    JsonNode node = body.get("guide");
    assertThat(node.get("feature_number").asText()).isEqualTo("15.20");
    assertThat(node.get("step_count").asInt()).isEqualTo(2);
    assertThat(node.has("purpose")).isFalse();
    assertThat(node.get("route").asText()).isEqualTo("/profile");
    assertThat(node.get("note").asText()).isEqualTo("Una nota.");
    assertThat(node.get("location")).hasSize(2);
    JsonNode first = node.get("steps").get(0);
    assertThat(first.get("kind").asText()).isEqualTo("LOCATION");
    assertThat(first.has("details")).isFalse();
    assertThat(first.get("image").get("id").asText()).isEqualTo(imageId.toString());
    assertThat(first.get("image").get("alt").asText()).isEqualTo("Botón");
    assertThat(first.get("image").get("width").asInt()).isEqualTo(800);
    assertThat(first.get("image").get("height").asInt()).isEqualTo(500);
    assertThat(first.get("image").get("zones")).hasSize(2);
    assertThat(first.get("image").get("zones").get(0).get("x").asDouble()).isEqualTo(76.8);
    JsonNode second = node.get("steps").get(1);
    assertThat(second.get("text").asText()).isEqualTo("Tocá **Guardar**.");
    assertThat(second.get("details").get(0).asText()).isEqualTo("Un detalle.");
    assertThat(second.has("image")).isFalse();
    assertThat(node.get("suggestions").get(0).get("message").asText()).isEqualTo("¿Qué es?");
  }
}
