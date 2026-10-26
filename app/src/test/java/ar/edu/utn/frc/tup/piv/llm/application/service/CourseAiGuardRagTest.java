package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatNoException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallAttribution;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CalibrationPermission;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CourseAiDisabledException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CourseAiMode;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** El RAG corre sin IA solo si los embeddings del curso son ONNX local. */
class CourseAiGuardRagTest {

  private static final UUID COHORT = UUID.randomUUID();

  private static CourseAiGuard guard(CourseAiMode mode, boolean local) {
    InProcessEmbeddings inProcess = mock(InProcessEmbeddings.class);
    when(inProcess.forCourse(COHORT)).thenReturn(local);
    return new CourseAiGuard(id -> mode, id -> CalibrationPermission.DENIED, inProcess);
  }

  @Test
  void ragCorreSinIaConEmbeddingsLocales() {
    CourseAiGuard guard = guard(CourseAiMode.NO_AI, true);

    assertThat(guard.allows(COHORT)).isFalse();
    assertThat(guard.allowsRag(COHORT)).isTrue();
    assertThatNoException().isThrownBy(() -> guard.requireRag(COHORT));
  }

  @Test
  void ragCorreConIaAunqueLosEmbeddingsSeanExternos() {
    assertThat(guard(CourseAiMode.AI_ENABLED, false).allowsRag(COHORT)).isTrue();
  }

  @Test
  void unCursoConIaConEmbeddingsLocalesSigueUsandoElCaminoConIa() {
    CourseAiGuard guard = guard(CourseAiMode.AI_ENABLED, true);

    assertThat(guard.ragAccess(COHORT)).isEqualTo(CourseAiGuard.RagAccess.AI_ENABLED);
    assertThat(guard.allows(COHORT)).isTrue();
  }

  @Test
  void ragSinIaConEmbeddingsExternosLanza() {
    CourseAiGuard guard = guard(CourseAiMode.UNKNOWN, false);

    assertThat(guard.allowsRag(COHORT)).isFalse();
    assertThatThrownBy(() -> guard.requireRag(COHORT))
        .isInstanceOf(CourseAiDisabledException.class)
        .satisfies(ex -> assertThat(((CourseAiDisabledException) ex).domain()).isEqualTo(AiCallDomain.RAG));
  }

  @Test
  void sinDetectorElRagSigueElModoDelCurso() {
    assertThat(new CourseAiGuard(id -> CourseAiMode.NO_AI).allowsRag(COHORT)).isFalse();
  }

  @Test
  void unknownConEmbeddingsLocalesNoBloqueaElRag() {
    CourseAiGuard guard = guard(CourseAiMode.UNKNOWN, true);

    assertThat(guard.ragAccess(COHORT)).isEqualTo(CourseAiGuard.RagAccess.IN_PROCESS);
    assertThat(guard.allowsRag(COHORT)).isTrue();
    assertThatNoException().isThrownBy(() -> guard.requireRag(COHORT));
    assertThat(guard.allows(COHORT)).isFalse();
  }

  @Test
  void fallaDelPuertoDeModoNoHabilitaElRagConEmbeddingsExternos() {
    InProcessEmbeddings inProcess = mock(InProcessEmbeddings.class);
    when(inProcess.forCourse(COHORT)).thenReturn(false);
    CourseAiGuard guard = new CourseAiGuard(
        id -> {
          throw new IllegalStateException("courses caído");
        },
        id -> CalibrationPermission.DENIED,
        inProcess);

    assertThat(guard.allowsRag(COHORT)).isFalse();
    assertThat(guard.allows(COHORT)).isFalse();
  }

  @Test
  void fallaDelPuertoDeModoNoBloqueaElRagConEmbeddingsLocales() {
    InProcessEmbeddings inProcess = mock(InProcessEmbeddings.class);
    when(inProcess.forCourse(COHORT)).thenReturn(true);
    CourseAiGuard guard = new CourseAiGuard(
        id -> {
          throw new IllegalStateException("courses caído");
        },
        id -> CalibrationPermission.DENIED,
        inProcess);

    assertThat(guard.ragAccess(COHORT)).isEqualTo(CourseAiGuard.RagAccess.IN_PROCESS);
    assertThat(guard.allows(COHORT)).isFalse();
  }

  @Test
  void elGatewayDejaPasarSoloEmbeddingsRagEnProceso() {
    CourseAiGuard guard = guard(CourseAiMode.NO_AI, true);
    AiCallAttribution rag = new AiCallAttribution(AiCallDomain.RAG, COHORT, null);
    AiCallAttribution tutor = new AiCallAttribution(AiCallDomain.TUTOR, COHORT, null);

    assertThatNoException().isThrownBy(() -> guard.requireForCall(rag, InProcessEmbeddings.PROVIDER));
    assertThatThrownBy(() -> guard.requireForCall(rag, "gemini"))
        .isInstanceOf(CourseAiDisabledException.class);
    assertThatThrownBy(() -> guard.requireForCall(tutor, InProcessEmbeddings.PROVIDER))
        .isInstanceOf(CourseAiDisabledException.class);
    assertThatThrownBy(() -> guard.requireForCall(rag))
        .isInstanceOf(CourseAiDisabledException.class);
  }

  @Test
  void elGatewayDejaPasarEmbeddingsRagEnProcesoConModoDesconocido() {
    CourseAiGuard guard = guard(CourseAiMode.UNKNOWN, true);
    AiCallAttribution rag = new AiCallAttribution(AiCallDomain.RAG, COHORT, null);
    AiCallAttribution tutor = new AiCallAttribution(AiCallDomain.TUTOR, COHORT, null);

    // ONNX local no gasta: el RAG sigue aun si Courses no respondió.
    assertThatNoException().isThrownBy(
        () -> guard.requireForCall(rag, InProcessEmbeddings.PROVIDER));
    // El resto de las capacidades sigue fail-closed.
    assertThatThrownBy(() -> guard.requireForCall(tutor, InProcessEmbeddings.PROVIDER))
        .isInstanceOf(CourseAiDisabledException.class);
    assertThatThrownBy(() -> guard.requireForCall(rag, "gemini"))
        .isInstanceOf(CourseAiDisabledException.class);
  }
}
