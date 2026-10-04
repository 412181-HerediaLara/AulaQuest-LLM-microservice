package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.provider;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ProviderCredentialRepository.Usage;
import com.fasterxml.jackson.annotation.JsonProperty;

// DTO de frontera HTTP para Usage; componentes en snake_case.
public record UsageResponse(
    @JsonProperty("input_tokens") long inputTokens,
    @JsonProperty("output_tokens") long outputTokens,
    @JsonProperty("admin_tests") long adminTests,
    long evaluations) {

  /**
   * @param usage consumo acumulado de tokens de un modelo desplegado.
   * @return el DTO de frontera con los nombres de cable en snake_case.
   */
  public static UsageResponse from(Usage usage) {
    return new UsageResponse(
        usage.inputTokens(), usage.outputTokens(), usage.adminTests(), usage.evaluations());
  }
}
