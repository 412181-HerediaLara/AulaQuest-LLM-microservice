package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.LlmErrorCode;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import java.util.Map;
import org.springframework.http.HttpStatus;

/** Aserciones compartidas para las fallas codificadas del catálogo. */
public final class CodedAssertions {

  private CodedAssertions() {
  }

  /** Verifica el código, el estado HTTP resultante y los params de la falla.
   * @param error falla lanzada
   * @param code código esperado del catálogo
   * @param status estado HTTP que responde la API
   * @param params params esperados
   * @return la falla, para seguir verificando */
  public static CodedException assertCoded(
      Throwable error, String code, HttpStatus status, Map<String, Object> params) {
    assertThat(error).isInstanceOf(CodedException.class);
    CodedException coded = (CodedException) error;
    assertThat(coded.code()).isEqualTo(code);
    assertThat(LlmErrorCode.statusOf(coded)).isEqualTo(status);
    assertThat(coded.params()).isEqualTo(params);
    return coded;
  }

  /** Verifica una validación 422 con un error por campo obligatorio ausente.
   * @param error falla lanzada
   * @param field campo señalado en {@code errors[]}
   * @return la falla, para seguir verificando */
  public static CodedException assertFieldRequired(Throwable error, String field) {
    CodedException coded = assertCoded(error, "VALIDATION_ERROR", HttpStatus.UNPROCESSABLE_ENTITY);
    assertThat(coded.errors()).containsExactly(
        Map.of("field", field, "code", "VALIDATION_REQUIRED", "params", Map.of()));
    return coded;
  }

  /** Igual que {@link #assertCoded(Throwable, String, HttpStatus, Map)} sin params.
   * @param error falla lanzada
   * @param code código esperado del catálogo
   * @param status estado HTTP que responde la API
   * @return la falla, para seguir verificando */
  public static CodedException assertCoded(Throwable error, String code, HttpStatus status) {
    return assertCoded(error, code, status, Map.of());
  }
}
