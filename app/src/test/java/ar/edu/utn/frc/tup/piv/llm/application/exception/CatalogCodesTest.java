package ar.edu.utn.frc.tup.piv.llm.application.exception;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.LlmErrorCode;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class CatalogCodesTest {

  @Test
  void everyConstantIsAnExistingCatalogCode() {
    List<Field> constants =
        Arrays.stream(CatalogCodes.class.getDeclaredFields())
            .filter(field -> Modifier.isPublic(field.getModifiers()))
            .toList();

    assertThat(constants).isNotEmpty();
    assertThat(constants)
        .allSatisfy(
            field ->
                assertThat(LlmErrorCode.from((String) field.get(null)))
                    .as(field.getName())
                    .isPresent());
    assertThat(constants).allSatisfy(field -> assertThat(field.get(null)).isEqualTo(field.getName()));
  }

  @Test
  void invalidBuildsAValidationErrorWithOptionalFieldErrors() {
    CodedException plain = CatalogCodes.invalid("dato inválido");
    CodedException field =
        CatalogCodes.invalid(
            "page inválida", "page", CatalogCodes.VALIDATION_OUT_OF_RANGE, Map.of("min", 0));

    assertThat(plain.code()).isEqualTo("VALIDATION_ERROR");
    assertThat(plain.errors()).isEmpty();
    assertThat(field.code()).isEqualTo("VALIDATION_ERROR");
    assertThat(field.errors())
        .containsExactly(
            Map.of("field", "page", "code", "VALIDATION_OUT_OF_RANGE", "params", Map.of("min", 0)));
  }
}
