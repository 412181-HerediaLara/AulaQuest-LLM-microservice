import { ChangeDetectionStrategy, Component, computed, input, output } from '@angular/core';
import { GenericBadge, GenericButton, GenericCard } from '@2026-p4-fe/ui';
import { PipelineStep, ScenarioDefinition, ScenarioResult, WorkState } from '../../models/evaluador.models';
import { HttpExchangeListComponent } from '../http-exchange-list/http-exchange-list.component';
import { WorkStatusBadgeComponent } from '../work-status-badge/work-status-badge.component';

/**
 * Tarjeta de un escenario: qué se prueba, qué se espera y el resultado de la última ejecución.
 * No ejecuta nada: emite `run` y la pantalla decide. Mientras corre, el botón queda deshabilitado
 * para que no se dupliquen publicaciones.
 */
@Component({
  selector: 'app-scenario-card',
  standalone: true,
  imports: [GenericCard, GenericBadge, GenericButton, WorkStatusBadgeComponent, HttpExchangeListComponent],
  templateUrl: './scenario-card.component.html',
  styleUrl: './scenario-card.component.scss',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class ScenarioCardComponent {
  /** Escenario a mostrar. */
  readonly scenario = input.required<ScenarioDefinition>();
  /** Posición (desde 0) para numerarlo. */
  readonly index = input<number>(0);
  /** Estado de la última ejecución. */
  readonly state = input<WorkState>('idle');
  /** Resultado de la última ejecución, o null. */
  readonly result = input<ScenarioResult | null>(null);
  /** Paso del pipeline que decide este escenario, para enlazarlo. */
  readonly step = input<PipelineStep | null>(null);
  /** Posición (desde 1) del paso en el pipeline. */
  readonly stepNumber = input<number>(0);
  /** El usuario pidió ejecutar el escenario. */
  readonly run = output<void>();
  /** El usuario quiere ver el paso que decidió. */
  readonly stepSelected = output<string>();

  readonly running = computed(() => this.state() === 'running');

  readonly mainStatus = computed(() => {
    const main = this.result()?.main ?? this.result()?.calls[0];
    return main ? (main.status || 'sin respuesta') : '—';
  });

  readonly mainLatency = computed(() => {
    const main = this.result()?.main ?? this.result()?.calls[0];
    return main ? `${main.ms} ms` : '—';
  });

  requestRun(): void {
    if (!this.running()) {
      this.run.emit();
    }
  }
}
