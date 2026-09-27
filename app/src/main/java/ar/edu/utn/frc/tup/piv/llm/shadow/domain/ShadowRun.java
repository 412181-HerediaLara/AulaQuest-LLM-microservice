package ar.edu.utn.frc.tup.piv.llm.shadow.domain;

import com.fasterxml.jackson.annotation.JsonUnwrapped;
import java.time.OffsetDateTime;
import java.util.UUID;

/** Corrida shadow completa, con accessors planos para compatibilidad.
 * @param identity identidad de la corrida
 * @param configuration configuración de versiones y origen
 * @param sampling parámetros de muestreo
 * @param status estado y resultado de la corrida */
public record ShadowRun(
    @JsonUnwrapped Identity identity,
    @JsonUnwrapped Configuration configuration,
    @JsonUnwrapped Sampling sampling,
    @JsonUnwrapped Status status) {

  /** Identidad de una corrida shadow.
   * @param id identificador de la corrida
   * @param courseId curso sobre el que se corre el shadow
   * @param createdByUserId usuario que disparó la corrida
   * @param createdAt momento en que se creó la corrida */
  public record Identity(UUID id, UUID courseId, UUID createdByUserId, OffsetDateTime createdAt) { }

  /** Versiones y fuente de una corrida.
   * @param baselineRubricVersionId versión de rúbrica usada como baseline
   * @param candidateRubricVersionId versión de rúbrica candidata a comparar
   * @param source origen de las muestras a evaluar
   * @param goldenSetVersionId versión del golden set muestreado */
  public record Configuration(
      UUID baselineRubricVersionId,
      UUID candidateRubricVersionId,
      Source source,
      UUID goldenSetVersionId) { }

  /** Parámetros de muestreo de una corrida.
   * @param sampleSize cantidad de muestras evaluadas
   * @param divergenceThreshold umbral de divergencia entre baseline y candidata */
  public record Sampling(int sampleSize, double divergenceThreshold) { }

  /**
   * @param state estado actual de la corrida
   * @param progress porcentaje de avance
   * @param summary resumen de la comparación
   * @param failureCode motivo de falla
   * @param startedAt inicio de ejecución
   * @param finishedAt finalización de ejecución */
  public record Status(
      State state,
      int progress,
      ShadowMetrics.Summary summary,
      String failureCode,
      OffsetDateTime startedAt,
      OffsetDateTime finishedAt) { }

  /** @return identificador de la corrida */
  public UUID id() {
    return identity.id();
  }
  /** @return curso de la corrida */
  public UUID courseId() {
    return identity.courseId();
  }
  /** @return versión baseline */
  public UUID baselineRubricVersionId() {
    return configuration.baselineRubricVersionId();
  }
  /** @return versión candidata */
  public UUID candidateRubricVersionId() {
    return configuration.candidateRubricVersionId();
  }
  /** @return fuente de muestras */
  public Source source() {
    return configuration.source();
  }
  /** @return versión de golden set */
  public UUID goldenSetVersionId() {
    return configuration.goldenSetVersionId();
  }
  /** @return tamaño de muestra */
  public int sampleSize() {
    return sampling.sampleSize();
  }
  /** @return umbral de divergencia */
  public double divergenceThreshold() {
    return sampling.divergenceThreshold();
  }
  /** @return estado de la corrida */
  public State state() {
    return status.state();
  }
  /** @return progreso de la corrida */
  public int progress() {
    return status.progress();
  }
  /** @return resumen de la corrida */
  public ShadowMetrics.Summary summary() {
    return status.summary();
  }
  /** @return código de falla */
  public String failureCode() {
    return status.failureCode();
  }
  /** @return usuario creador */
  public UUID createdByUserId() {
    return identity.createdByUserId();
  }
  /** @return fecha de creación */
  public OffsetDateTime createdAt() {
    return identity.createdAt();
  }
  /** @return fecha de inicio */
  public OffsetDateTime startedAt() {
    return status.startedAt();
  }
  /** @return fecha de finalización */
  public OffsetDateTime finishedAt() {
    return status.finishedAt();
  }

  /** Origen de las transcripciones muestreadas para una corrida de shadow. */
  public enum Source {
    /** Muestras tomadas de un golden set publicado. */
    GOLDEN_SET,
    /** Muestras tomadas de conversaciones reales de tutoría. */
    TUTOR_CONVERSATIONS
  }

  /** Estados por los que atraviesa una corrida de shadow. */
  public enum State {
    /** Encolada, todavía no empezó a correr. */
    QUEUED,
    /** Corriendo actualmente. */
    RUNNING,
    /** Terminó de correr con éxito. */
    COMPLETED,
    /** Falló durante la corrida. */
    FAILED
  }
}
