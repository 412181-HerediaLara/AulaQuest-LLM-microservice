package ar.edu.utn.frc.tup.piv.llm.domain.rag;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class MaterialIndexingFailureReasonTest {

  @Test
  void mapsEachInternalCodeToItsContractReason() {
    assertThat(MaterialIndexingFailureReason.fromDetails("OBJECT_NOT_FOUND"))
        .isEqualTo(MaterialIndexingFailureReason.OBJECT_NOT_FOUND);
    assertThat(MaterialIndexingFailureReason.fromDetails("SOURCE_UNREACHABLE"))
        .isEqualTo(MaterialIndexingFailureReason.OBJECT_NOT_FOUND);
    assertThat(MaterialIndexingFailureReason.fromDetails("GATEWAY_UNREACHABLE"))
        .isEqualTo(MaterialIndexingFailureReason.OBJECT_NOT_FOUND);
    assertThat(MaterialIndexingFailureReason.fromDetails("OBJECT_ACCESS_DENIED"))
        .isEqualTo(MaterialIndexingFailureReason.OBJECT_ACCESS_DENIED);
    assertThat(MaterialIndexingFailureReason.fromDetails("SOURCE_REJECTED"))
        .isEqualTo(MaterialIndexingFailureReason.OBJECT_ACCESS_DENIED);
    assertThat(MaterialIndexingFailureReason.fromDetails("GATEWAY_REJECTED"))
        .isEqualTo(MaterialIndexingFailureReason.OBJECT_ACCESS_DENIED);
    assertThat(MaterialIndexingFailureReason.fromDetails("HASH_MISMATCH"))
        .isEqualTo(MaterialIndexingFailureReason.HASH_MISMATCH);
    assertThat(MaterialIndexingFailureReason.fromDetails("SIZE_LIMIT_EXCEEDED"))
        .isEqualTo(MaterialIndexingFailureReason.SIZE_LIMIT_EXCEEDED);
    assertThat(MaterialIndexingFailureReason.fromDetails("UNSUPPORTED_MEDIA_TYPE"))
        .isEqualTo(MaterialIndexingFailureReason.UNSUPPORTED_MEDIA_TYPE);
    assertThat(MaterialIndexingFailureReason.fromDetails("INVALID_FILE"))
        .isEqualTo(MaterialIndexingFailureReason.INVALID_FILE);
    assertThat(MaterialIndexingFailureReason.fromDetails("INVALID_SOURCE"))
        .isEqualTo(MaterialIndexingFailureReason.INVALID_FILE);
    assertThat(MaterialIndexingFailureReason.fromDetails("TRANSCRIPT_UNAVAILABLE"))
        .isEqualTo(MaterialIndexingFailureReason.INVALID_FILE);
    assertThat(MaterialIndexingFailureReason.fromDetails("VIDEO_DISABLED"))
        .isEqualTo(MaterialIndexingFailureReason.INVALID_FILE);
    assertThat(MaterialIndexingFailureReason.fromDetails("QUALITY_BELOW_THRESHOLD"))
        .isEqualTo(MaterialIndexingFailureReason.QUALITY_CHECK_FAILED);
    assertThat(MaterialIndexingFailureReason.fromDetails("QUALITY_CHECK_FAILED"))
        .isEqualTo(MaterialIndexingFailureReason.QUALITY_CHECK_FAILED);
  }

  @Test
  void aBlockedTranscriptIsAPlatformFailureNotAnInvalidMaterial() {
    // El bloqueo/rate-limit del proveedor de captions es republicable: no es INVALID_FILE.
    assertThat(MaterialIndexingFailureReason.fromDetails("TRANSCRIPT_BLOCKED"))
        .isEqualTo(MaterialIndexingFailureReason.EMBEDDING_UNAVAILABLE);
  }

  @Test
  void anUnknownOrMissingCodeIsAPlatformFailure() {
    assertThat(MaterialIndexingFailureReason.fromDetails(null))
        .isEqualTo(MaterialIndexingFailureReason.EMBEDDING_UNAVAILABLE);
    assertThat(MaterialIndexingFailureReason.fromDetails("CODIGO_RARO"))
        .isEqualTo(MaterialIndexingFailureReason.EMBEDDING_UNAVAILABLE);
  }
}
