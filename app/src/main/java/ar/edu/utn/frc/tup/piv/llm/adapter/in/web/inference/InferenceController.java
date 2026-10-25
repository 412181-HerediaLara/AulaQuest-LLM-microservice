package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.inference;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.PracticalInferenceAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.inference.PracticalInferenceLimits;
import ar.edu.utn.frc.tup.piv.llm.application.inference.PracticalInferenceEnabled;
import ar.edu.utn.frc.tup.piv.llm.application.inference.PracticalInferenceService;
import ar.edu.utn.frc.tup.piv.llm.domain.inference.InferenceKey;
import ar.edu.utn.frc.tup.piv.llm.domain.inference.InferenceOperation.Payload;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.net.URI;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Inferencia para Desafíos Prácticos (contrato 0.2.0): acepta y guarda antes
 * de despachar (202, o 200 si el cuerpo es idéntico), consulta sin ejecutar y
 * cancela lo no despachado. Solo el servicio de Practical con su scope.
 */
@RestController
@PracticalInferenceEnabled
@RequestMapping("${app.api.private-path}/v1/courses/{course_cohort_id}/inferences")
public class InferenceController {
  /** Casos de uso del endpoint. */
  private final PracticalInferenceService service;
  /** Identidad del servicio llamador. */
  private final PracticalInferenceAuthorization authorization;
  /** Lector y validador del cuerpo exacto. */
  private final InferenceRequestReader reader;
  /** Armado de la respuesta. */
  private final InferenceResponses responses;
  /** Prefijo de las rutas privadas, para el {@code Location}. */
  private final String privatePath;

  /** @param serviceParam casos de uso
   * @param authorizationParam identidad del llamador
   * @param mapper lector JSON
   * @param limits cotas de ejecución vigentes
   * @param maxBytes tamaño máximo del cuerpo
   * @param privatePathParam prefijo de las rutas privadas */
  public InferenceController(PracticalInferenceService serviceParam,
      PracticalInferenceAuthorization authorizationParam, ObjectMapper mapper, PracticalInferenceLimits limits,
      @Value("${llm.inference.practical.max-request-bytes:4718592}") int maxBytes,
      @Value("${app.api.private-path}") String privatePathParam) {
    this.service = serviceParam;
    this.authorization = authorizationParam;
    this.reader = new InferenceRequestReader(mapper, limits, maxBytes);
    this.responses = new InferenceResponses(mapper);
    this.privatePath = privatePathParam;
  }

  /** @param courseCohortId curso-cohorte
   * @param idempotencyKey igual a {@code inference_id}
   * @param requestId correlación del pedido
   * @param body cuerpo exacto
   * @return 202 con la operación nueva, o 200 si es una repetición */
  @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE)
  public ResponseEntity<InferenceResponse> create(@PathVariable("course_cohort_id") UUID courseCohortId,
      @RequestHeader("Idempotency-Key") UUID idempotencyKey, @RequestHeader("X-Request-Id") String requestId,
      @RequestBody byte[] body) {
    var caller = authorization.require();
    var request = reader.read(body, idempotencyKey);
    var key = new InferenceKey(caller.serviceId(), courseCohortId, request.inferenceId());
    var bounds = request.bounds();
    var payload = new Payload(request.messages(), request.outputSchema(), bounds.maxOutputTokens(),
        bounds.timeoutMs(), BigDecimal.ZERO, bounds.externalReference());
    var submitted = service.submit(key, request.requestSha256(), request.evaluatorEnabled(), payload);
    var response = responses.of(submitted.view());
    if (!submitted.created()) {
      return ResponseEntity.ok(response);
    }
    URI location = URI.create(privatePath + "/v1/courses/" + courseCohortId + "/inferences/" + key.inferenceId());
    return ResponseEntity.status(HttpStatus.ACCEPTED).location(location).body(response);
  }

  /** @param courseCohortId curso-cohorte
   * @param inferenceId operación
   * @param requestId correlación del pedido
   * @return la operación en su estado actual; nunca dispara una ejecución */
  @GetMapping("/{inference_id}")
  public InferenceResponse get(@PathVariable("course_cohort_id") UUID courseCohortId,
      @PathVariable("inference_id") UUID inferenceId, @RequestHeader("X-Request-Id") String requestId) {
    var caller = authorization.require();
    return service.find(new InferenceKey(caller.serviceId(), courseCohortId, inferenceId)).map(responses::of)
        .orElseThrow(InferenceController::notFound);
  }

  /** @param courseCohortId curso-cohorte
   * @param inferenceId operación
   * @param requestId correlación del pedido
   * @return la operación cancelada (o que ya lo estaba) */
  @PostMapping("/{inference_id}/cancellation")
  public InferenceResponse cancel(@PathVariable("course_cohort_id") UUID courseCohortId,
      @PathVariable("inference_id") UUID inferenceId, @RequestHeader("X-Request-Id") String requestId) {
    var caller = authorization.require();
    return service.cancel(new InferenceKey(caller.serviceId(), courseCohortId, inferenceId)).map(responses::of)
        .orElseThrow(InferenceController::notFound);
  }

  private static InferenceRequestException notFound() {
    return new InferenceRequestException(HttpStatus.NOT_FOUND, "not_found", "inference not found");
  }
}
