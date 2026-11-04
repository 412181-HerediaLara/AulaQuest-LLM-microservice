package ar.edu.utn.frc.tup.piv.llm.application.service.authoring;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/** Armado simplificado de rúbrica ({@code llm.evaluation.rubric-authoring.*}):
 * validación previa, bloqueo, casos por defecto y tope del JSON pegado. */
@Component
@DetailedPromptEnabled
@ConfigurationProperties(prefix = "llm.evaluation.rubric-authoring")
public class RubricAuthoringProperties {
  /** Validaciones previas insuficientes seguidas que bloquean, por defecto. */
  private static final int DEFAULT_MAX_ATTEMPTS = 3;
  /** Minutos de bloqueo, por defecto. */
  private static final int DEFAULT_LOCK_MINUTES = 10;
  /** Largo mínimo del user prompt, por defecto. */
  private static final int DEFAULT_MIN_PROMPT_CHARS = 80;
  /** Largo mínimo de cada descripción, por defecto. */
  private static final int DEFAULT_MIN_DESCRIPTION_CHARS = 15;
  /** Minutos en que vale una validación previa suficiente, por defecto. */
  private static final int DEFAULT_PREFLIGHT_TTL_MINUTES = 30;
  /** Casos de golden set por defecto. */
  private static final int DEFAULT_CASE_COUNT = 3;
  /** Caracteres máximos del JSON pegado (modo C), por defecto. */
  private static final int DEFAULT_MAX_PASTE_CHARS = 100_000;
  /** Tokens de salida de la validación previa, por defecto. */
  private static final int DEFAULT_PREFLIGHT_MAX_OUTPUT_TOKENS = 2048;

  /** Validaciones previas insuficientes seguidas que bloquean. */
  private int maxAttempts;
  /** Minutos de bloqueo desde la última insuficiente. */
  private int lockMinutes;
  /** Largo mínimo del user prompt. */
  private int minPromptChars;
  /** Largo mínimo de cada descripción. */
  private int minDescriptionChars;
  /** Minutos en que vale una validación previa suficiente. */
  private int preflightTtlMinutes;
  /** Casos de golden set por defecto. */
  private int defaultCaseCount;
  /** Caracteres máximos del JSON pegado. */
  private int maxPasteChars;
  /** Tokens de salida de la validación previa. */
  private int preflightMaxOutputTokens;

  /** Valores por defecto del plan; los cambia {@code application.yml}. */
  public RubricAuthoringProperties() {
    this.maxAttempts = DEFAULT_MAX_ATTEMPTS;
    this.lockMinutes = DEFAULT_LOCK_MINUTES;
    this.minPromptChars = DEFAULT_MIN_PROMPT_CHARS;
    this.minDescriptionChars = DEFAULT_MIN_DESCRIPTION_CHARS;
    this.preflightTtlMinutes = DEFAULT_PREFLIGHT_TTL_MINUTES;
    this.defaultCaseCount = DEFAULT_CASE_COUNT;
    this.maxPasteChars = DEFAULT_MAX_PASTE_CHARS;
    this.preflightMaxOutputTokens = DEFAULT_PREFLIGHT_MAX_OUTPUT_TOKENS;
  }

  /** @return validaciones insuficientes seguidas que bloquean */
  public int getMaxAttempts() {
    return maxAttempts;
  }

  /** @param value validaciones insuficientes seguidas que bloquean */
  public void setMaxAttempts(int value) {
    this.maxAttempts = value;
  }

  /** @return minutos de bloqueo */
  public int getLockMinutes() {
    return lockMinutes;
  }

  /** @param value minutos de bloqueo */
  public void setLockMinutes(int value) {
    this.lockMinutes = value;
  }

  /** @return largo mínimo del user prompt */
  public int getMinPromptChars() {
    return minPromptChars;
  }

  /** @param value largo mínimo del user prompt */
  public void setMinPromptChars(int value) {
    this.minPromptChars = value;
  }

  /** @return largo mínimo de cada descripción */
  public int getMinDescriptionChars() {
    return minDescriptionChars;
  }

  /** @param value largo mínimo de cada descripción */
  public void setMinDescriptionChars(int value) {
    this.minDescriptionChars = value;
  }

  /** @return minutos en que vale una validación previa suficiente */
  public int getPreflightTtlMinutes() {
    return preflightTtlMinutes;
  }

  /** @param value minutos en que vale una validación previa suficiente */
  public void setPreflightTtlMinutes(int value) {
    this.preflightTtlMinutes = value;
  }

  /** @return casos de golden set por defecto */
  public int getDefaultCaseCount() {
    return defaultCaseCount;
  }

  /** @param value casos de golden set por defecto */
  public void setDefaultCaseCount(int value) {
    this.defaultCaseCount = value;
  }

  /** @return caracteres máximos del JSON pegado */
  public int getMaxPasteChars() {
    return maxPasteChars;
  }

  /** @param value caracteres máximos del JSON pegado */
  public void setMaxPasteChars(int value) {
    this.maxPasteChars = value;
  }

  /** @return tokens de salida de la validación previa */
  public int getPreflightMaxOutputTokens() {
    return preflightMaxOutputTokens;
  }

  /** @param value tokens de salida de la validación previa */
  public void setPreflightMaxOutputTokens(int value) {
    this.preflightMaxOutputTokens = value;
  }
}
