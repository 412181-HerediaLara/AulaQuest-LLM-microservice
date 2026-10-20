package ar.edu.utn.frc.tup.piv.llm.domain.rag;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/** HU #4008 — cardinalidad cerrada de la causa raíz de un fallo de ingesta. */
class RagFailureReasonTest {

  @Test
  void aMissingWorkerDetailFallsBackToUnknown() {
    assertThat(RagFailureReason.fromDetails(null)).isEqualTo(RagFailureReason.UNKNOWN);
  }

  @Test
  void anUnrecognizedWorkerCodeAlsoFallsBackToUnknown() {
    assertThat(RagFailureReason.fromDetails("CODIGO_NO_MAPEADO")).isEqualTo(RagFailureReason.UNKNOWN);
  }

  @Test
  void everyTagExposesItsClosedPrometheusValue() {
    assertThat(RagFailureReason.DOWNLOAD_ERROR.tag()).isEqualTo("download_error");
    assertThat(RagFailureReason.CORRUPTED_DOCUMENT.tag()).isEqualTo("corrupted_document");
    assertThat(RagFailureReason.QUALITY_BELOW_THRESHOLD.tag()).isEqualTo("quality_threshold");
    assertThat(RagFailureReason.OCR_ERROR.tag()).isEqualTo("ocr_error");
    assertThat(RagFailureReason.STORAGE_ERROR.tag()).isEqualTo("storage_error");
    assertThat(RagFailureReason.UNKNOWN.tag()).isEqualTo("unknown");
  }
}
