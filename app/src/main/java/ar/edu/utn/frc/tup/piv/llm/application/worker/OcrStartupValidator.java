package ar.edu.utn.frc.tup.piv.llm.application.worker;

import ar.edu.utn.frc.tup.piv.llm.application.service.RagMetrics;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.OcrPort;
import jakarta.annotation.PostConstruct;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** Valida al arrancar que el OCR pueda ejecutarse sin arriesgar un fallo nativo
 * (HU OCR). Si está habilitado y no hay tessdata válido, con
 * {@code llm.rag.ocr.fail-fast=true} aborta el arranque con un mensaje accionable
 * —sin loguear la ruta—; con {@code false} deja el OCR degradado (las imágenes se
 * rechazan sin invocar Tesseract). */
@Component
public final class OcrStartupValidator {

  /** Diagnóstico del chequeo de disponibilidad del OCR. */
  private static final Logger LOG = LoggerFactory.getLogger(OcrStartupValidator.class);

  /** OCR a validar. */
  private final OcrPort ocr;

  /** Métrica de indisponibilidad del OCR. */
  private final RagMetrics metrics;

  /** Si un OCR no disponible debe abortar el arranque. */
  private final boolean failFast;

  /** @param ocrParam OCR a validar
   * @param metricsParam métrica de indisponibilidad
   * @param failFastParam si un OCR no disponible aborta el arranque */
  public OcrStartupValidator(
      OcrPort ocrParam,
      RagMetrics metricsParam,
      @Value("${llm.rag.ocr.fail-fast:true}") boolean failFastParam) {
    this.ocr = ocrParam;
    this.metrics = metricsParam;
    this.failFast = failFastParam;
  }

  /** Valida la disponibilidad del OCR al crear el bean.
   * @throws IllegalStateException si el OCR está habilitado sin tessdata y
   *     {@code fail-fast=true} */
  @PostConstruct
  void validate() {
    if (!ocr.isEnabled()) {
      return;
    }
    String reason = ocr.unavailableReason();
    if (reason == null) {
      return;
    }
    metrics.recordOcrUnavailable(reason);
    LOG.warn(
        "OCR habilitado pero no disponible ({}): revisá llm.rag.ocr.data-path o TESSDATA_PREFIX",
        reason);
    if (failFast) {
      throw new IllegalStateException(
          "OCR habilitado pero sin tessdata válido ("
              + reason
              + "): configurá llm.rag.ocr.data-path o apagá LLM_RAG_OCR_ENABLED");
    }
    LOG.warn("llm.rag.ocr.fail-fast=false: las imágenes se rechazarán sin invocar Tesseract");
  }
}
