package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.inference;

import ar.edu.utn.frc.tup.piv.llm.application.inference.PracticalInferenceService.View;
import ar.edu.utn.frc.tup.piv.llm.domain.inference.InferenceCost;
import ar.edu.utn.frc.tup.piv.llm.domain.inference.InferenceOperation;
import ar.edu.utn.frc.tup.piv.llm.domain.inference.InferenceStatus;
import ar.edu.utn.frc.tup.piv.llm.domain.inference.ModelRun;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/** Arma la respuesta del contrato a partir de la operación guardada. La salida
 * original va siempre que exista; {@code parsed} solo si es válida. */
final class InferenceResponses {
  /** Única versión de contrato. */
  private static final int CONTRACT_VERSION = 1;

  /** Lector de la salida válida. */
  private final ObjectMapper mapper;

  /** @param mapperParam lector JSON */
  InferenceResponses(ObjectMapper mapperParam) {
    this.mapper = mapperParam;
  }

  /** @param view operación y fechas
   * @return la respuesta del contrato */
  InferenceResponse of(View view) {
    var operation = view.operation();
    var detail = operation.detail();
    var key = operation.key();
    var identity = new InferenceResponse.Identity(CONTRACT_VERSION, key.inferenceId().toString(),
        operation.requestHash(), operation.status().name());
    String waiting = operation.status() == InferenceStatus.WAITING && detail.waitReason() != null
        ? detail.waitReason().name() : null;
    var holdUntil = operation.status() == InferenceStatus.WAITING ? detail.aiHoldUntil() : null;
    var failure = operation.status() == InferenceStatus.FAILED
        ? new InferenceResponse.Failure(detail.failureReason().name(), detail.failureMessage()) : null;
    var timeline = view.timeline();
    return new InferenceResponse(identity, waiting, holdUntil, failure, output(operation), run(operation),
        new InferenceResponse.Timeline(timeline.createdAt(), timeline.dispatchedAt(), timeline.completedAt(),
            timeline.outputPurgedAt()));
  }

  private InferenceResponse.Output output(InferenceOperation operation) {
    var detail = operation.detail();
    if (detail.output() == null) {
      return null;
    }
    boolean valid = operation.status() == InferenceStatus.COMPLETED;
    var errors = detail.violations().stream()
        .map(v -> new InferenceResponse.SchemaError(v.pointer(), v.message())).toList();
    return new InferenceResponse.Output(detail.output(), valid ? parse(detail.output()) : null, valid, errors);
  }

  private static InferenceResponse.Run run(InferenceOperation operation) {
    ModelRun run = operation.detail().run();
    InferenceCost cost = operation.cost();
    var measurement = cost.measurement() == null ? InferenceCost.Measurement.ESTIMATED : cost.measurement();
    return new InferenceResponse.Run(model(run), usage(run),
        new InferenceResponse.Cost(cost.state().name(), cost.estimatedUsd(), measurement.name()), finish(run),
        credential(run));
  }

  private static InferenceResponse.CredentialUse credential(ModelRun run) {
    if (run == null || run.credential() == null) {
      return null;
    }
    var fallback = run.credential().fallbackReason();
    return new InferenceResponse.CredentialUse(run.credential().scope().name(),
        fallback == null ? null : fallback.name());
  }

  private static InferenceResponse.Model model(ModelRun run) {
    if (run == null || run.model() == null) {
      return null;
    }
    return new InferenceResponse.Model(run.model().provider(), run.model().modelId(),
        run.model().configurationVersion());
  }

  private static InferenceResponse.Usage usage(ModelRun run) {
    if (run == null || run.usage() == null) {
      return null;
    }
    return new InferenceResponse.Usage(run.usage().inputTokens(), run.usage().outputTokens(),
        run.usage().providerReported() ? "PROVIDER_REPORTED" : "ESTIMATED");
  }

  private static String finish(ModelRun run) {
    if (run == null || run.finish() == null) {
      return null;
    }
    return run.finish().name();
  }

  private JsonNode parse(String text) {
    try {
      return mapper.readTree(text);
    } catch (JsonProcessingException e) {
      return null;
    }
  }
}
