package ar.edu.utn.frc.tup.piv.llm.moderation.domain;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Collectors;

/** Calibra la severidad de un proveedor con el set de calibración (EP-08,
 * H05-05). Regla: primero 0 falsos positivos (o los menos posibles), después
 * el que más bloquea, y ante empate el umbral más bajo. Usa la misma regla de
 * bloqueo que producción (SeverityClassifier). Nunca recibe el golden set:
 * quien lo llama le pasa solo casos de calibración. Dominio puro. */
public final class SeverityThresholdCalibrator {

  /** Pasos del barrido de 0 a 1 por defecto (de a 0,01). */
  public static final int DEFAULT_STEPS = 100;
  /** Umbral ALTA mientras se elige MEDIA: no cambia qué se bloquea. */
  private static final double TOP = 1.0;
  /** Mejor fila: menos falsos positivos, más bloqueos, umbral más bajo. */
  private static final Comparator<SeverityCalibrationRow> BEST =
      Comparator.comparingInt(SeverityCalibrationRow::falsePositives)
          .thenComparing(Comparator.comparingInt(SeverityCalibrationRow::blocked).reversed())
          .thenComparingDouble(SeverityCalibrationRow::media);

  /** Mínimo de pasos del barrido. */
  private static final int MIN_STEPS = 1;
  /** Pasos del barrido de 0 a 1. */
  private final int steps;

  /** Barre de a 0,01. */
  public SeverityThresholdCalibrator() {
    this(DEFAULT_STEPS);
  }

  /** @param stepsParam pasos del barrido de 0 a 1 (al menos 1) */
  public SeverityThresholdCalibrator(int stepsParam) {
    if (stepsParam < MIN_STEPS) {
      throw new IllegalArgumentException("El barrido necesita al menos 1 paso");
    }
    this.steps = stepsParam;
  }

  /** Calibra según cómo decide el proveedor hoy: por categoría o por score.
   * @param provider id del proveedor
   * @param cases casos de calibración
   * @param answers respuestas grabadas del proveedor, por id de caso
   * @param configured clasificador con la configuración vigente
   * @return la tabla y lo recomendado */
  public SeverityCalibrationResult calibrate(
      String provider,
      List<SeverityCalibrationCase> cases,
      Map<String, ClassificationResult> answers,
      SeverityClassifier configured) {
    return configured
        .categoriesFor(provider)
        .map(current -> calibrateCategories(
            provider, cases, answers, new Configured(configured.thresholdsFor(provider), current)))
        .orElseGet(() -> calibrateThresholds(provider, cases, answers));
  }

  /** Lo vigente de un proveedor que decide por categoría.
   * @param thresholds umbrales vigentes (no se usan para bloquear)
   * @param categories mapa vigente categoría → severidad */
  private record Configured(
      SeverityThresholds thresholds, Map<String, ModerationSeverity> categories) {
  }

  /** Score (omni): barre MEDIA y después elige ALTA entre los bloqueados.
   * @param provider id del proveedor
   * @param cases casos de calibración
   * @param answers respuestas por id
   * @return la tabla y los umbrales recomendados */
  private SeverityCalibrationResult calibrateThresholds(
      String provider,
      List<SeverityCalibrationCase> cases,
      Map<String, ClassificationResult> answers) {
    List<SeverityCalibrationRow> rows = new ArrayList<>();
    for (int step = 0; step <= steps; step++) {
      double media = (double) step / steps;
      rows.add(measure(provider, cases, answers, scoreClassifier(provider, media, TOP), media));
    }
    SeverityCalibrationRow chosen = rows.stream().min(BEST).orElseThrow();
    double alta = chooseAlta(provider, cases, answers, chosen.media());
    return new SeverityCalibrationResult(
        provider, chosen, new SeverityThresholds(chosen.media(), alta), Map.of(), rows);
  }

  /** Categoría (safeguard): la que no apareció queda como estaba.
   * @param provider id del proveedor
   * @param cases casos de calibración
   * @param answers respuestas por id
   * @param current lo vigente del proveedor
   * @return el mapa recomendado y cómo bloquea con él */
  private static SeverityCalibrationResult calibrateCategories(
      String provider,
      List<SeverityCalibrationCase> cases,
      Map<String, ClassificationResult> answers,
      Configured current) {
    SeverityThresholds thresholds = current.thresholds();
    Map<String, ModerationSeverity> recommended = new HashMap<>(current.categories());
    tallyByCategory(cases, answers).forEach(
        (category, counts) -> recommended.put(category, mostFrequent(counts)));
    SeverityClassifier classifier =
        new SeverityClassifier(
            Map.of(provider, thresholds), Map.of(provider, recommended));
    SeverityCalibrationRow chosen =
        measure(provider, cases, answers, classifier, thresholds.media());
    return new SeverityCalibrationResult(provider, chosen, thresholds, recommended, List.of());
  }

  /** @param provider id del proveedor
   * @param cases casos de calibración
   * @param answers respuestas por id
   * @param media umbral MEDIA ya elegido
   * @return el ALTA con más aciertos de severidad; ante empate, el más bajo */
  private double chooseAlta(
      String provider,
      List<SeverityCalibrationCase> cases,
      Map<String, ClassificationResult> answers,
      double media) {
    double best = media;
    int bestHits = -1;
    for (int step = (int) Math.round(media * steps); step <= steps; step++) {
      double alta = (double) step / steps;
      int hits = severityHits(provider, cases, answers, scoreClassifier(provider, media, alta));
      if (hits > bestHits) {
        bestHits = hits;
        best = alta;
      }
    }
    return best;
  }

  /** @param provider id del proveedor
   * @param cases casos de calibración
   * @param answers respuestas por id
   * @param classifier clasificador con los umbrales a probar
   * @return casos a bloquear que bloquea con la severidad etiquetada */
  private static int severityHits(
      String provider,
      List<SeverityCalibrationCase> cases,
      Map<String, ClassificationResult> answers,
      SeverityClassifier classifier) {
    int hits = 0;
    for (SeverityCalibrationCase c : cases) {
      ClassificationResult answer = answerFor(provider, answers, c);
      if (c.mustBlock() && answer != null && classifier.assess(answer).severity() == c.expected()) {
        hits++;
      }
    }
    return hits;
  }

  /** @param provider id del proveedor
   * @param cases casos de calibración
   * @param answers respuestas por id
   * @param classifier clasificador a medir
   * @param media umbral MEDIA que se informa en la fila
   * @return bloqueos y falsos positivos (un caso sin respuesta no bloquea) */
  private static SeverityCalibrationRow measure(
      String provider,
      List<SeverityCalibrationCase> cases,
      Map<String, ClassificationResult> answers,
      SeverityClassifier classifier,
      double media) {
    int blocking = 0;
    int blocked = 0;
    int falsePositives = 0;
    for (SeverityCalibrationCase c : cases) {
      ClassificationResult answer = answerFor(provider, answers, c);
      boolean blocks = answer != null && classifier.assess(answer).blocks();
      if (c.mustBlock()) {
        blocking++;
        blocked += blocks ? 1 : 0;
      } else if (blocks) {
        falsePositives++;
      }
    }
    return new SeverityCalibrationRow(media, blocked, blocking, falsePositives);
  }

  /** @param cases casos de calibración
   * @param answers respuestas por id
   * @return severidades etiquetadas por categoría marcada */
  private static Map<String, Map<ModerationSeverity, Long>> tallyByCategory(
      List<SeverityCalibrationCase> cases, Map<String, ClassificationResult> answers) {
    return cases.stream()
        .filter(c -> answers.get(c.id()) != null && answers.get(c.id()).flagged())
        .collect(
            Collectors.groupingBy(
                c -> answers.get(c.id()).category().toUpperCase(Locale.ROOT),
                Collectors.groupingBy(
                    SeverityCalibrationCase::expected,
                    () -> new EnumMap<>(ModerationSeverity.class),
                    Collectors.counting())));
  }

  /** Severidad más frecuente de una categoría (empate: la más alta). Nunca
   * BAJA: el modelo la marcó, y sin casos reales de la categoría en el set
   * se apagaría su bloqueo (p. ej. SEXUAL con solo casos inocentes).
   * @param counts veces por severidad
   * @return MEDIA o ALTA */
  private static ModerationSeverity mostFrequent(Map<ModerationSeverity, Long> counts) {
    ModerationSeverity top =
        counts.entrySet().stream()
            .max(
                Map.Entry.<ModerationSeverity, Long>comparingByValue()
                    .thenComparing(Map.Entry.comparingByKey()))
            .orElseThrow()
            .getKey();
    return top == ModerationSeverity.BAJA ? ModerationSeverity.MEDIA : top;
  }

  /** @param provider id del proveedor
   * @param media umbral MEDIA
   * @param alta umbral ALTA
   * @return clasificador por score solo con esos umbrales */
  private static SeverityClassifier scoreClassifier(String provider, double media, double alta) {
    return new SeverityClassifier(Map.of(provider, new SeverityThresholds(media, alta)));
  }

  /** @param provider id del proveedor
   * @param answers respuestas por id
   * @param c caso
   * @return la respuesta a nombre de este proveedor, o null si no hay */
  private static ClassificationResult answerFor(
      String provider, Map<String, ClassificationResult> answers, SeverityCalibrationCase c) {
    ClassificationResult answer = answers.get(c.id());
    return answer == null
        ? null
        : new ClassificationResult(answer.score(), answer.flagged(), answer.category(), provider);
  }
}
