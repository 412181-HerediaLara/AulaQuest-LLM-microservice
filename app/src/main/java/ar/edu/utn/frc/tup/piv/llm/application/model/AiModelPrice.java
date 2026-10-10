package ar.edu.utn.frc.tup.piv.llm.application.model;

import java.math.BigDecimal;

/** Precio vigente de un modelo, en USD cada 1000 tokens.
 * @param usdPer1kInput precio por 1000 tokens de entrada
 * @param usdPer1kOutput precio por 1000 tokens de salida */
public record AiModelPrice(BigDecimal usdPer1kInput, BigDecimal usdPer1kOutput) { }
