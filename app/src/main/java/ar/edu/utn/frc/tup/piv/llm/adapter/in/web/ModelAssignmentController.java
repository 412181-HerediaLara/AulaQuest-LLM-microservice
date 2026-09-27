package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GoldenSetAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.FunctionModelConfigRepository;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import java.util.Locale;
import java.util.UUID;
import org.springframework.util.MultiValueMap;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Consulta y edición de qué modelo atiende a cada función de IA. */
@RestController
@RequestMapping("${app.api.private-path}/model-assignments")
public class ModelAssignmentController {
  /** Modelo asignado a cada función del gateway (tutor, evaluador, etc.). */
  private final FunctionModelConfigRepository configs;

  /** Resuelve la identidad del llamador a partir de las cabeceras. */
  private final GoldenSetAuthorization authorization;

  /** @param configsParam repositorio de asignaciones de modelo por función.
   * @param authorizationParam resolución de identidad del llamador. */
  public ModelAssignmentController(
      FunctionModelConfigRepository configsParam, GoldenSetAuthorization authorizationParam) {
    this.configs = configsParam;
    this.authorization = authorizationParam;
  }

  /** Obtiene el modelo asignado a una función del gateway.
   * @param function nombre de la función (p. ej. "tutor", "evaluator").
   * @param headers cabeceras HTTP con la identidad del llamador.
   * @return la asignación vigente para la función.
   * @throws IllegalStateException si la función no tiene modelo asignado.
   * @throws IllegalArgumentException si {@code function} no es una función */
  @GetMapping("/{function}")
  public Assignment get(@PathVariable String function, @RequestHeader MultiValueMap<String, String> headers) {
    authorization.require(headers);
    var config =
        configs
            .find(parse(function))
            .orElseThrow(() -> new IllegalStateException("La función no tiene modelo asignado"));
    return new Assignment(config.modelDeploymentId());
  }

  /** @param function nombre de la función a asignar.
   * @param body modelo a asignar.
   * @param idempotencyKey clave de idempotencia para evitar asignaciones
   * @param headers cabeceras HTTP con la identidad del llamador.
   * @return la asignación aplicada.
   * @throws IllegalArgumentException si {@code function} no es una función */
  @PutMapping("/{function}")
  public Assignment put(
      @PathVariable String function,
      @RequestBody Assignment body,
      @RequestHeader("Idempotency-Key") UUID idempotencyKey,
      @RequestHeader MultiValueMap<String, String> headers) {
    var actor = authorization.require(headers);
    if (body.modelDeploymentId() == null) {
      throw new IllegalArgumentException("modelDeploymentId es obligatorio");
    }
    configs.upsert(parse(function), body.modelDeploymentId(), actor);
    return body;
  }

  private ModelFunction parse(String raw) {
    String normalized = raw.toUpperCase(Locale.ROOT);
    return java.util.Arrays.stream(ModelFunction.values())
        .filter(function -> function.name().equals(normalized))
        .findFirst()
        .orElseThrow(() -> new IllegalArgumentException("Función desconocida: " + raw));
  }

  public record Assignment(UUID modelDeploymentId) { }
}
