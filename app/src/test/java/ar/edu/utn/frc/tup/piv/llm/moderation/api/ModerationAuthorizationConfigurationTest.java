package ar.edu.utn.frc.tup.piv.llm.moderation.api;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.ApiExceptionHandler;
import ar.edu.utn.frc.tup.piv.llm.moderation.application.port.ModerationCandidateDecisionUseCase;
import ar.edu.utn.frc.tup.piv.llm.moderation.application.port.ModerationDecisionUseCase;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import static org.mockito.Mockito.mock;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** El scope se exige antes de validar el body: sin identidad es 401, no 400. */
class ModerationAuthorizationConfigurationTest {

    private static final String DECISIONS = "/api/llm/moderation/v1/decisions";
    private static final String INVALID_BODY = "{\"idempotency_key\":\"\",\"candidate\":\"\"}";

    private MockMvc mvc(boolean workbench) {
        var authorization = new ModerationGatewayAuthorization("chat-service", "llm.moderation.decide", workbench);
        var controller = new ModerationDecisionController(
                authorization, mock(ModerationCandidateDecisionUseCase.class), mock(ModerationDecisionUseCase.class));
        return MockMvcBuilders.standaloneSetup(controller)
                .setControllerAdvice(new ApiExceptionHandler())
                .addMappedInterceptors(new String[] {DECISIONS + "/**"},
                        new ModerationAuthorizationConfiguration.ScopeInterceptor(authorization))
                .build();
    }

    @Test
    void withoutScopeAnInvalidBodyIsStill401() throws Exception {
        mvc(false).perform(post(DECISIONS).contentType(MediaType.APPLICATION_JSON).content(INVALID_BODY))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void withScopeAnInvalidBodyIs400() throws Exception {
        mvc(true).perform(post(DECISIONS).contentType(MediaType.APPLICATION_JSON).content(INVALID_BODY))
                .andExpect(status().isBadRequest());
    }
}
