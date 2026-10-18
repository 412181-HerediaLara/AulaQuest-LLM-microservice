import { ChangeDetectionStrategy, Component, computed, input, model } from '@angular/core';
import { GenericBadge, GenericCallout, GenericProgress } from '@2026-p4-fe/ui';
import type { ContextBudgetEstimate } from '../../skills/models/skill.models';

/** Semáforo de presupuesto de contexto (D-153). */
export type TokenBudgetTone = 'ok' | 'warning' | 'danger';

/** Línea del desglose de tokens por componente del perfil. */
export interface TokenBudgetLine {
  readonly key: string;
  readonly label: string;
  readonly tokens: number;
}

const TOKEN_FORMATTER = new Intl.NumberFormat('es-AR');

/**
 * Estimación visible del presupuesto de contexto (D-153).
 *
 * Suma el prompt de sistema, el caso de prueba del Golden Set y las skills
 * adjuntas. Entre el límite de advertencia (8k por defecto) y el máximo (16k)
 * muestra advertencia; por encima del máximo marca exceso. Es un apoyo de UX:
 * la validación autoritativa final vive en el backend y el AI Gateway.
 */
@Component({
  selector: 'wb-token-estimate',
  standalone: true,
  imports: [GenericBadge, GenericCallout, GenericProgress],
  templateUrl: './token-estimate.component.html',
  styleUrl: './token-estimate.component.css',
  changeDetection: ChangeDetectionStrategy.OnPush
})
export class TokenEstimateComponent {
  readonly estimate = input<ContextBudgetEstimate | null>(null);
  readonly systemPromptTokens = model(0);
  readonly testCaseTokens = model(0);
  readonly skillTokens = model<readonly number[]>([]);
  readonly warningLimitTokens = model(8000);
  readonly hardLimitTokens = model(16000);

  /** Tokens aportados por las skills adjuntas. */
  readonly skillsTotalTokens = computed(() =>
    this.skillTokens().reduce((total, value) => total + value, 0)
  );

  /** Tokens estimados totales del perfil. */
  readonly totalTokens = computed(
    () => this.estimate()?.estimatedTokens ?? this.systemPromptTokens() + this.testCaseTokens() + this.skillsTotalTokens()
  );

  /** Semáforo del presupuesto. */
  readonly tone = computed<TokenBudgetTone>(() => {
    const total = this.totalTokens();
    if (total > this.hardLimitTokens()) {
      return 'danger';
    }
    if (total > this.warningLimitTokens()) {
      return 'warning';
    }
    return 'ok';
  });

  /** La estimación entra dentro del límite máximo. */
  readonly withinLimit = computed(() => this.estimate()?.withinLimit ?? this.totalTokens() <= this.hardLimitTokens());

  /** La estimación supera el límite de advertencia. */
  readonly exceedsWarning = computed(() => this.totalTokens() > this.warningLimitTokens());

  /** Margen restante hasta el límite máximo (nunca negativo). */
  readonly headroomTokens = computed(() =>
    Math.max(0, this.hardLimitTokens() - this.totalTokens())
  );

  /** Proporción usada respecto del límite de advertencia (0..1). */
  readonly usedRatio = computed(() => {
    const limit = this.warningLimitTokens();
    if (limit <= 0) {
      return 0;
    }
    const ratio = this.totalTokens() / limit;
    return Math.min(1, Math.max(0, ratio));
  });

  /** Porcentaje entero usado para la barra visual. */
  readonly percentUsed = computed(() => Math.round(this.usedRatio() * 100));

  /** Etiqueta humana del semáforo. */
  readonly statusLabel = computed(() => {
    switch (this.tone()) {
      case 'danger':
        return 'Excede el límite de contexto';
      case 'warning':
        return 'Cerca del límite de contexto';
      default:
        return 'Dentro del presupuesto de contexto';
    }
  });

  /** Desglose de tokens por componente del perfil. */
  readonly components = computed<readonly TokenBudgetLine[]>(() => {
    const estimate = this.estimate();
    if (estimate !== null) {
      return Object.entries(estimate.components).map(([key, tokens]) => ({
        key,
        label: key === 'golden_set_cases' ? 'Casos del Golden Set' : key.startsWith('skill_') ? `Skill: ${key.slice(6)}` : key,
        tokens
      }));
    }
    return [
      { key: 'system', label: 'Prompt de sistema', tokens: this.systemPromptTokens() },
      { key: 'case', label: 'Caso de prueba', tokens: this.testCaseTokens() },
      { key: 'skills', label: 'Skills adjuntas', tokens: this.skillsTotalTokens() }
    ];
  });

  /** Formatea un conteo de tokens en es-AR. */
  formatTokens(value: number): string {
    return TOKEN_FORMATTER.format(value);
  }
}
