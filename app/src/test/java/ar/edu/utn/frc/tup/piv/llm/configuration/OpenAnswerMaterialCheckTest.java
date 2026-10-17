package ar.edu.utn.frc.tup.piv.llm.configuration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.service.openanswer.OpenAnswerCorrectionEnabled;
import ar.edu.utn.frc.tup.piv.llm.application.service.openanswer.ReferenceMaterialService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class OpenAnswerMaterialCheckTest {

  private final ReferenceMaterialService references = mock(ReferenceMaterialService.class);
  private final OpenAnswerMaterialCheck check = new OpenAnswerMaterialCheck(references);

  @ParameterizedTest
  @ValueSource(booleans = {true, false})
  void checksTheMaterialWithoutStoppingTheStartup(boolean available) {
    when(references.materialAvailable()).thenReturn(available);

    check.check();

    verify(references).materialAvailable();
  }

  @Test
  void isOnlyRegisteredWithTheCorrectorOn() {
    assertThat(OpenAnswerMaterialCheck.class.isAnnotationPresent(OpenAnswerCorrectionEnabled.class))
        .isTrue();
  }
}
