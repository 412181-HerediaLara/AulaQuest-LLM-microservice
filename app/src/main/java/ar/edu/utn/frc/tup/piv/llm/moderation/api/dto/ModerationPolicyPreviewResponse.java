package ar.edu.utn.frc.tup.piv.llm.moderation.api.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonUnwrapped;
import java.util.List;

/** Diferencia con la política vigente y examen contra el golden pareado.
 * @param identity versión, golden y cuál rige
 * @param diff qué cambia contra la que rige
 * @param exams un examen por proveedor que se pudo examinar, sin textos
 * @param meetsTarget true si todos los que deciden alcanzan el piso */
public record ModerationPolicyPreviewResponse(
    @JsonUnwrapped Identity identity,
    @JsonProperty("diff") List<Change> diff,
    @JsonProperty("exams") List<Exam> exams,
    @JsonProperty("meets_target") boolean meetsTarget) {

  /** @param version versión examinada
   * @param goldenVersion golden con el que está pareada
   * @param activeVersion la que rige, ausente si rige el application.yml */
  @JsonInclude(JsonInclude.Include.NON_NULL)
  public record Identity(
      @JsonProperty("version") int version,
      @JsonProperty("golden_version") int goldenVersion,
      @JsonProperty("active_version") Integer activeVersion) {
  }

  /** @param kind THRESHOLD, PROVIDER_CATEGORY o CORPUS_CATEGORY
   * @param key clave, por ejemplo omni-moderation.media
   * @param from valor vigente, ausente si la clave es nueva
   * @param to valor de la versión, ausente si la clave sale */
  @JsonInclude(JsonInclude.Include.NON_NULL)
  public record Change(
      @JsonProperty("kind") String kind,
      @JsonProperty("key") String key,
      @JsonProperty("from") String from,
      @JsonProperty("to") String to) {
  }

  /** @param provider id del proveedor
   * @param decides true si decide y por eso bloquea la activación
   * @param tally las cuentas del examen
   * @param falsePositives case_ref de los casos BAJA que se bloquearon
   * @param missedBlocks case_ref de los casos a bloquear que no se bloquearon */
  public record Exam(
      @JsonProperty("provider") String provider,
      @JsonProperty("decides") boolean decides,
      @JsonUnwrapped Tally tally,
      @JsonProperty("false_positives") List<String> falsePositives,
      @JsonProperty("missed_blocks") List<String> missedBlocks) {
  }

  /** @param cases casos del golden
   * @param blocking casos que deben bloquearse
   * @param blocked de esos, los bloqueados
   * @param severityHits casos bloqueados con la severidad esperada */
  public record Tally(
      @JsonProperty("cases") int cases,
      @JsonProperty("blocking") int blocking,
      @JsonProperty("blocked") int blocked,
      @JsonProperty("severity_hits") int severityHits) {
  }
}
