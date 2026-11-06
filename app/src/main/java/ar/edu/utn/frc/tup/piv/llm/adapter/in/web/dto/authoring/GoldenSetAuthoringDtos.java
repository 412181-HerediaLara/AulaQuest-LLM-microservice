package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.authoring;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.authoring.RubricAssistDtos.JobResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.authoring.RubricAuthoringDtos.ErrorItem;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.authoring.RubricAuthoringDtos.ExternalTemplateResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.authoring.RubricAuthoringDtos.ExternalValidationResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.authoring.RubricAuthoringDtos.PromptPreviewResponse;
import ar.edu.utn.frc.tup.piv.llm.application.service.authoring.ExternalBundleService.ExternalTemplate;
import ar.edu.utn.frc.tup.piv.llm.application.service.authoring.ExternalBundleService.ExternalValidation;
import ar.edu.utn.frc.tup.piv.llm.application.service.authoring.GoldenCasesAuthoringService.Preview;
import ar.edu.utn.frc.tup.piv.llm.application.service.authoring.GoldenCasesAuthoringService.Proposal;
import ar.edu.utn.frc.tup.piv.llm.application.service.authoring.RubricBundleJson;
import com.fasterxml.jackson.annotation.JsonProperty;

/** Cuerpos HTTP de los casos de prueba nuevos de una rúbrica publicada, en
 * snake_case. Piden solo los casos: la rúbrica sale de la ruta. */
public final class GoldenSetAuthoringDtos {

  private GoldenSetAuthoringDtos() {
  }

  /** @param proposal trabajo y, si terminó, los casos propuestos
   * @return el estado para el cable; los casos con la forma de la confirmación */
  public static JobResponse response(Proposal proposal) {
    var job = proposal.job();
    return new JobResponse(job.id(), job.status().name(), job.attempts(), job.payload().failureCode(),
        proposal.bundle() == null ? null : RubricBundleJson.writeCases(proposal.bundle(), proposal.keys()));
  }

  /** @param preview prompt por defecto con la rúbrica cargada
   * @return el cuerpo para el cable */
  public static PromptPreviewResponse response(Preview preview) {
    return new PromptPreviewResponse(preview.userPrompt(), preview.templateVersion(), preview.caseCount());
  }

  /** @param template instrucciones y plantilla JSON solo de casos
   * @return el cuerpo para el cable */
  public static ExternalTemplateResponse response(ExternalTemplate template) {
    return new ExternalTemplateResponse(template.schemaVersion(), template.instructionsText(),
        template.jsonTemplate());
  }

  /** @param result resultado de validar el texto pegado
   * @return el cuerpo para el cable */
  public static ExternalValidationResponse response(ExternalValidation result) {
    return new ExternalValidationResponse(result.valid(), result.errors().stream().map(ErrorItem::from).toList(),
        result.bundle());
  }

  /** @param caseCount casos a pedir, de 3 a 5 (por defecto, el configurado) */
  public record PromptPreviewRequest(@JsonProperty("case_count") Integer caseCount) { }

  /** @param userPrompt user prompt aceptado
   * @param caseCount casos a pedir, de 3 a 5 (por defecto, el configurado) */
  public record ExternalTemplateRequest(@JsonProperty("user_prompt") String userPrompt,
      @JsonProperty("case_count") Integer caseCount) { }

  /** @param pastedText lo que devolvió la IA externa */
  public record ExternalValidationRequest(@JsonProperty("pasted_text") String pastedText) { }

  /** @param userPrompt user prompt aceptado
   * @param caseCount casos a proponer, de 3 a 5 (por defecto, el configurado)
   * @param challengeContext enunciado del desafío, optativo */
  public record ProposalRequest(@JsonProperty("user_prompt") String userPrompt,
      @JsonProperty("case_count") Integer caseCount,
      @JsonProperty("challenge_context") ChallengeContext challengeContext) {

    /** @return el enunciado, o {@code null} si no vino */
    public String statement() {
      return challengeContext == null ? null : challengeContext.statement();
    }
  }

  /** @param statement enunciado del desafío, sin la solución */
  public record ChallengeContext(String statement) { }
}
