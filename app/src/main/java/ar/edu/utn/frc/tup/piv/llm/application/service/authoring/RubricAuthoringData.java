package ar.edu.utn.frc.tup.piv.llm.application.service.authoring;

import ar.edu.utn.frc.tup.piv.llm.domain.authoring.RubricAuthoringInput;

/** Datos del docente para los prompts del modo A, siempre delimitados como
 * dato, y la huella que ata una propuesta a su validación previa. */
final class RubricAuthoringData {

  private RubricAuthoringData() {
  }

  /** @param request pedido del modo A
   * @param json serializador
   * @return pedido, dimensiones y claves, delimitados */
  static String of(RubricAuthoringInput request, AuthoringJson json) {
    return AuthoringPrompts.delimit("prompt_docente", request.userPrompt())
        + AuthoringPrompts.delimit("rubrica", json.write(request.dimensions()))
        + "CLAVES: " + String.join(",", request.keys()) + "\n";
  }

  /** @param request pedido del modo A
   * @param json serializador
   * @return SHA-256 del user prompt, las dimensiones y el modelo (no de los casos) */
  static String fingerprint(RubricAuthoringInput request, AuthoringJson json) {
    return EvaluatorAuthoringService.sha256(json.write(new RubricAuthoringInput(request.userPrompt(),
        request.dimensions(), 0, request.deploymentId())));
  }
}
