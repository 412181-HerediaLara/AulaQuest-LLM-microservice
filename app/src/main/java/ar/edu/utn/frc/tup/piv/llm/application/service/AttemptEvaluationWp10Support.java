package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.EvaluationProfileSnapshotPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelInvocationEvidencePort;
import ar.edu.utn.frc.tup.piv.llm.configuration.TraceContext;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.InvalidModelResponseException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelInvocationResult;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluation.ModelInvocationEvidence;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.HexFormat;
import java.util.UUID;
import org.slf4j.MDC;

/** Owns WP10-B profile serialization and privacy-safe evidence persistence. */
final class AttemptEvaluationWp10Support {
  /** Shared Jackson mapper for the canonical profile. */
  private final ObjectMapper mapper;
  /** Profile snapshot persistence adapter. */
  private final EvaluationProfileSnapshotPort snapshots;
  /** Hash-only invocation evidence adapter. */
  private final ModelInvocationEvidencePort evidencePort;

  AttemptEvaluationWp10Support(ObjectMapper mapperParam, EvaluationEvidencePorts ports) {
    mapper = mapperParam;
    snapshots = ports.profileSnapshots();
    evidencePort = ports.invocationEvidence();
  }

  boolean isAvailable() {
    return snapshots != null && evidencePort != null;
  }

  EvaluationProfileSnapshotPort.RubricIdentity readRubricIdentity(UUID rubricVersionId) {
    return snapshots.readRubricIdentity(rubricVersionId);
  }

  UUID persist(UUID courseCohortId, EvaluationProfileSnapshotAssembler.CanonicalProfile profile) {
    return snapshots.persist(courseCohortId, profile);
  }

  String canonicalProfile(EffectiveRubric rubric, String familyScope, String rubricKind) {
    ObjectNode profile = mapper.createObjectNode();
    profile.put("rubricVersionId", rubric.rubricVersionId().toString());
    profile.put("familyScope", familyScope);
    profile.put("rubricKind", rubricKind);
    var dimensions = profile.putArray("dimensions");
    rubric.dimensions().stream().sorted(java.util.Comparator.comparing(
        EffectiveRubricResolver.EffectiveDimension::key)).forEach(dimension -> {
          var node = dimensions.addObject();
          node.put("dimensionKey", dimension.key());
          node.put("label", dimension.label());
          node.put("criterion", dimension.criterion());
          node.put("weight", dimension.weight());
          if (dimension.anchors() == null) {
            node.putNull("anchors");
          } else {
            node.set("anchors", mapper.valueToTree(dimension.anchors()));
          }
        });
    try {
      return mapper.writeValueAsString(profile);
    } catch (JsonProcessingException failure) {
      throw new IllegalStateException("No se pudo serializar el perfil efectivo", failure);
    }
  }

  void saveRejected(AttemptEvaluationService.ClosedAttempt attempt, UUID snapshotId, String profileHash,
      String deploymentId, String systemPrompt, String userPrompt,
      InvalidModelResponseException rejected) {
    var context = new EvidenceContext(UUID.randomUUID().toString(), snapshotId, profileHash,
        deploymentId, systemPrompt, userPrompt,
        rejected.responseHash() == null ? "" : rejected.responseHash());
    var validation = new ModelInvocationEvidence.Validation("REJECTED", failureCode(rejected.getCause()));
    evidencePort.save(evidence(attempt, context, validation));
  }

  void recordValidated(AttemptEvaluationService.ClosedAttempt attempt,
      ModelInvocationResult result, UUID snapshotId) {
    var context = new EvidenceContext(result.invocationId().toString(), snapshotId,
        result.profileHash(), result.deploymentId().toString(), result.systemPrompt(),
        result.userPrompt(), result.text());
    evidencePort.save(evidence(attempt, context,
        new ModelInvocationEvidence.Validation("VALIDATED", null)));
  }

  private ModelInvocationEvidence evidence(AttemptEvaluationService.ClosedAttempt attempt,
      EvidenceContext context, ModelInvocationEvidence.Validation validation) {
    return new ModelInvocationEvidence(
        new ModelInvocationEvidence.Identity(UUID.fromString(context.invocationId()), attempt.courseCohortId()),
        new ModelInvocationEvidence.InvocationTarget(attempt.attemptId(), null),
        new ModelInvocationEvidence.Profile(context.snapshotId(), context.profileHash(), "1.0",
            context.deploymentId()),
        new ModelInvocationEvidence.Hashes(profileHash(context.systemPrompt() + context.userPrompt()),
            hashResponse(context.response())), validation,
        new ModelInvocationEvidence.Trace(Instant.now(), requestId(),
            MDC.get(TraceContext.TRACEPARENT_MDC_KEY)));
  }

  private static String hashResponse(String response) {
    return response != null && response.matches("[0-9a-f]{64}") ? response : profileHash(response);
  }

  private static String requestId() {
    String requestId = MDC.get(TraceContext.REQUEST_ID_MDC_KEY);
    return requestId == null || requestId.isBlank() ? UUID.randomUUID().toString() : requestId;
  }

  private static String failureCode(Throwable failure) {
    String message = failure == null ? "MODEL_RESPONSE_INVALID" : failure.getMessage();
    return message != null && message.matches("MODEL_RESPONSE_[A-Z_]+")
        ? message : "MODEL_RESPONSE_INVALID";
  }

  static String profileHash(String text) {
    try {
      byte[] digest = MessageDigest.getInstance("SHA-256")
          .digest(text.getBytes(StandardCharsets.UTF_8));
      return HexFormat.of().formatHex(digest);
    } catch (NoSuchAlgorithmException unavailable) {
      throw new IllegalStateException("SHA-256 no disponible", unavailable);
    }
  }

  private record EvidenceContext(String invocationId, UUID snapshotId, String profileHash,
      String deploymentId, String systemPrompt, String userPrompt, String response) { }
}
