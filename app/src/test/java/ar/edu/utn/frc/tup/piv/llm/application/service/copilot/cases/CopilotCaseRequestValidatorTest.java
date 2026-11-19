package ar.edu.utn.frc.tup.piv.llm.application.service.copilot.cases;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.domain.copilot.CopilotSession;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.CopilotStage;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Reglas de etapa, cantidad y objetivos de los pedidos de generación y de ensayo. */
class CopilotCaseRequestValidatorTest {

  private final ObjectMapper mapper = new ObjectMapper();

  @Test
  void unPedidoCorrectoPasa() {
    assertThatCode(() -> CopilotCaseRequestValidator.validateCases(session(CopilotStage.CASES, 0), bundle(0),
        List.of(Map.of("a", 0, "b", 100)))).doesNotThrowAnyException();
  }

  @Test
  void rechazaEtapaCantidadClavesYNotasInvalidas() {
    List<Map<String, Integer>> ok = List.of(Map.of("a", 50, "b", 50));
    assertRejected(() -> CopilotCaseRequestValidator.validateCases(session(CopilotStage.CRITERIA, 0), bundle(0), ok));
    assertRejected(() -> CopilotCaseRequestValidator.validateCases(session(CopilotStage.CASES, 0), bundle(0), null));
    assertRejected(() -> CopilotCaseRequestValidator.validateCases(session(CopilotStage.CASES, 0), bundle(0),
        List.of()));
    assertThatCode(() -> CopilotCaseRequestValidator.validateCases(session(CopilotStage.CASES, 0), bundle(0),
        java.util.Collections.nCopies(12, Map.of("a", 1, "b", 1)))).doesNotThrowAnyException();
    assertRejected(() -> CopilotCaseRequestValidator.validateCases(session(CopilotStage.CASES, 0), bundle(0),
        java.util.Collections.nCopies(13, Map.of("a", 1, "b", 1))));
    assertRejected(() -> CopilotCaseRequestValidator.validateCases(session(CopilotStage.CASES, 11), bundle(11),
        java.util.Collections.nCopies(2, Map.of("a", 1, "b", 1))));
    assertRejected(() -> CopilotCaseRequestValidator.validateCases(session(CopilotStage.CASES, 0), bundle(0),
        List.of(Map.of("a", 1))));
    assertRejected(() -> CopilotCaseRequestValidator.validateCases(session(CopilotStage.CASES, 0), bundle(0),
        List.of(Map.of("a", 1, "b", 101))));
    assertRejected(() -> CopilotCaseRequestValidator.validateCases(session(CopilotStage.CASES, 0), bundle(0),
        List.of(Map.of("a", 1, "b", -1))));
  }

  @Test
  void unBorradorSinDimensionesNoAdmiteCasos() {
    assertRejected(() -> CopilotCaseRequestValidator.validateCases(session(CopilotStage.CASES, 0),
        mapper.createObjectNode(), List.of(Map.of("a", 1))));
  }

  @Test
  void elEnsayoSePideConCasosEnLaEtapaYConUnIndiceExistente() {
    assertThatCode(() -> CopilotCaseRequestValidator.validateRehearsal(session(CopilotStage.REHEARSAL, 2), null))
        .doesNotThrowAnyException();
    assertThatCode(() -> CopilotCaseRequestValidator.validateRehearsal(session(CopilotStage.CASES, 2), 1))
        .doesNotThrowAnyException();
    assertRejected(() -> CopilotCaseRequestValidator.validateRehearsal(session(CopilotStage.CRITERIA, 2), null));
    assertRejected(() -> CopilotCaseRequestValidator.validateRehearsal(session(CopilotStage.CASES, 0), null));
    assertRejected(() -> CopilotCaseRequestValidator.validateRehearsal(session(CopilotStage.CASES, 2), 2));
    assertRejected(() -> CopilotCaseRequestValidator.validateRehearsal(session(CopilotStage.CASES, 2), -1));
  }

  private static void assertRejected(Runnable call) {
    assertThatThrownBy(call::run).isInstanceOfSatisfying(CopilotCaseException.class,
        e -> assertThat(e.code()).isEqualTo(CopilotCaseService.VALIDATION));
  }

  private CopilotSession session(CopilotStage stage, int cases) {
    Instant now = Instant.parse("2026-11-16T12:00:00Z");
    return new CopilotSession(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), null, UUID.randomUUID(),
        stage, bundle(cases), new ObjectMapper().createObjectNode(), 1, 0, now, now, now.plusSeconds(60));
  }

  private ObjectNode bundle(int cases) {
    ObjectNode bundle = mapper.createObjectNode();
    var dimensions = bundle.putArray("dimensions");
    dimensions.addObject().put("key", "a");
    dimensions.addObject().put("key", "b");
    var golden = bundle.putArray("golden_cases");
    for (int i = 0; i < cases; i++) {
      golden.addObject();
    }
    return bundle;
  }
}
