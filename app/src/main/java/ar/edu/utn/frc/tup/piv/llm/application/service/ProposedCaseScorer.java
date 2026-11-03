package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.CalibrationInferencePolicy;
import ar.edu.utn.frc.tup.piv.llm.application.model.CalibrationProviderInvocation;
import ar.edu.utn.frc.tup.piv.llm.application.model.CalibrationProviderReply;
import ar.edu.utn.frc.tup.piv.llm.application.model.CalibrationRunExecution;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationCredentialPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationDraftRunPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationProviderPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelDeploymentPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.authoring.DetailedPromptEnabled;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.AiCallScope;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelUnavailableException;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.InvalidAuthoringOutputException;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.ProposedGoldenCase;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.RubricDimensionSpec;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluation.ProfileHash;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderException;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Component;

/** Puntúa un caso propuesto como lo hará la calibración del curso: mismo
 * modelo, prompt, ajustes de inferencia y contrato de respuesta, para que la
 * nota sugerida sea la que el modelo pondría después. El docente puede
 * corregirla. */
@Component
@DetailedPromptEnabled
public class ProposedCaseScorer {
  /** Espera máxima por caso. */
  private static final Duration TIMEOUT = Duration.ofSeconds(60);
  /** Capacidad inicial del texto de la rúbrica. */
  private static final int RUBRIC_INITIAL_CAPACITY = 700;
  /** Estado de una credencial usable. */
  private static final String ACTIVE = "ACTIVE";

  /** Proveedor por el que llama la calibración. */
  private final CalibrationProviderPort provider;
  /** Credenciales de los modelos de calibración. */
  private final CalibrationCredentialPort credentials;
  /** Modelo y key de cada despliegue. */
  private final ModelDeploymentPort deployments;
  /** Ajustes de inferencia de la calibración (temperatura 0, semilla). */
  private final CalibrationInferencePolicy policy;
  /** Modelo con el que calibra el curso. */
  private final CalibrationDraftRunPort targets;
  /** Serializa anclas, contexto y conversación. */
  private final ObjectMapper mapper;
  /** Prompts y parser de la calibración. */
  private final CalibrationEvaluationPrompts prompts;

  /** @param providerParam proveedor de la calibración
   * @param credentialsParam credenciales de los modelos
   * @param deploymentsParam despliegues de modelo
   * @param policyParam ajustes de inferencia de la calibración
   * @param targetsParam modelo con el que calibra el curso
   * @param mapperParam serializador JSON */
  public ProposedCaseScorer(CalibrationProviderPort providerParam, CalibrationCredentialPort credentialsParam,
      ModelDeploymentPort deploymentsParam, CalibrationInferencePolicy policyParam,
      CalibrationDraftRunPort targetsParam, ObjectMapper mapperParam) {
    this.provider = providerParam;
    this.credentials = credentialsParam;
    this.deployments = deploymentsParam;
    this.policy = policyParam;
    this.targets = targetsParam;
    this.mapper = mapperParam;
    this.prompts = new CalibrationEvaluationPrompts(mapperParam);
  }

  /** @param dimensions rúbrica 1..N del docente
   * @param challengeStatement enunciado del desafío
   * @param transcript conversación a puntuar
   * @param teacherPrompt instrucciones del docente para evaluar
   * @return nota entera de 0 a 100 por clave de la rúbrica
   * @throws InvalidAuthoringOutputException si la respuesta es inválida */
  public Map<String, Integer> score(
      List<RubricDimensionSpec> dimensions, String challengeStatement,
      List<ProposedGoldenCase.Turn> transcript, String teacherPrompt) {
    List<String> keys = dimensions.stream().map(RubricDimensionSpec::key).toList();
    String rubric = rubricText(dimensions);
    String profileHash = ProfileHash.sha256(rubric);
    var item = new CalibrationRunExecution.CalibrationCase(null, mapper.valueToTree(transcript),
        mapper.createObjectNode().put("statement", challengeStatement), Map.of(), Map.of());
    UUID deploymentId = target();
    var deployment = deployments.byId(deploymentId)
        .orElseThrow(() -> new IllegalStateException("El modelo de calibración ya no existe"));
    var credential = deployments.credentialOf(deploymentId).flatMap(credentials::get)
        .filter(value -> ACTIVE.equals(value.status().state()))
        .orElseThrow(() -> new IllegalStateException("La credencial del modelo de calibración no está activa"));
    var settings = policy.resolve(provider.capabilitiesFor(deployment.provider(), deployment.modelId()), 0L);
    // Como la corrida de curso: el modelo no repite el hash (qwen lo copiaba
    // truncado) y la respuesta se valida acá contra el hash del servidor.
    // En autoría y preflight aún no existen corrida ni borrador con
    // selección de skills o perfil compilado; se usa la rúbrica y prompt.
    CalibrationProviderReply reply;
    try {
      reply = provider.invoke(deploymentId, credential, new CalibrationProviderInvocation(deployment.modelId(),
          prompts.promptModular(rubric, item, List.of(), teacherPrompt), settings.settings(), TIMEOUT));
    } catch (ProviderException failure) {
      // Sin cupo o caído: quien llama lo trata como cualquier falla del modelo.
      throw new ModelUnavailableException("Falló el modelo de calibración " + deployment.modelId(), failure);
    }
    if (reply == null) {
      throw new IllegalStateException("El proveedor devolvió un resultado vacío");
    }
    credentials.recordUsage(deploymentId, "EVALUATION", reply.inputTokens(), reply.outputTokens());
    try {
      return prompts.parseScoresModularWithServerHash(reply.text(), keys, profileHash);
    } catch (IllegalArgumentException invalid) {
      throw new InvalidAuthoringOutputException(
          "evaluator scores do not match the rubric: " + invalid.getMessage(), invalid);
    }
  }

  // El mismo modelo que elige la corrida desde un borrador: el evaluador del
  // curso o, si no tiene, el de calibración de la plataforma.
  private UUID target() {
    UUID course = AiCallScope.current().courseCohortId();
    return (course == null ? Optional.<CalibrationDraftRunPort.DeploymentTarget>empty()
        : targets.courseEvaluator(course))
        .or(targets::calibrationTarget)
        .map(CalibrationDraftRunPort.DeploymentTarget::id)
        .orElseThrow(() -> new IllegalStateException("No hay modelo de calibración disponible"));
  }

  // Mismo formato que la calibración: clave (nombre, peso): criterio Anclas: ...
  private String rubricText(List<RubricDimensionSpec> dimensions) {
    StringBuilder rubric = new StringBuilder(RUBRIC_INITIAL_CAPACITY);
    for (RubricDimensionSpec dimension : dimensions) {
      rubric.append(dimension.key()).append(" (").append(dimension.name()).append(", peso ")
          .append(dimension.weight().toPlainString()).append("): ").append(dimension.description())
          .append(" Anclas: ").append(json(dimension.anchors())).append('\n');
    }
    return rubric.toString();
  }

  private String json(Object value) {
    try {
      return mapper.writeValueAsString(value);
    } catch (JsonProcessingException e) {
      throw new IllegalStateException("No se pudieron serializar las anclas", e);
    }
  }
}
