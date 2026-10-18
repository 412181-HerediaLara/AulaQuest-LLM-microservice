import { ChangeDetectionStrategy, Component, computed, input, output } from '@angular/core';
import { ArcadeTone, GenericBadge, GenericButton, GenericCard, GenericSpinner } from '@2026-p4-fe/ui';
import { SetupLogEntry } from '../../models/generator.models';

/**
 * Componente standalone para preparar la demo.
 * Permite asignar fake-generator a la función generator con perfil admin (llm.golden-set.manage).
 */
@Component({
  selector: 'app-generator-setup-card',
  standalone: true,
  imports: [GenericCard, GenericButton, GenericBadge, GenericSpinner],
  templateUrl: './generator-setup-card.component.html',
  styleUrl: './generator-setup-card.component.scss',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class GeneratorSetupCardComponent {
  /** True si la operación de asignación está en curso. */
  readonly isAssigning = input<boolean>(false);

  /** True si el modelo ya está asignado. */
  readonly assigned = input<boolean>(false);

  /** Registro de logs del proceso de aprovisionamiento. */
  readonly logs = input<SetupLogEntry[]>([]);

  /** Emite al solicitar la asignación de fake-generator. */
  readonly assignRequested = output<void>();

  readonly buttonText = computed(() =>
    this.isAssigning()
      ? 'Asignando modelo…'
      : this.assigned()
        ? 'Reasignar fake-generator a generator'
        : 'Asignar fake-generator a generator',
  );

  toneForKind(kind: 'ok' | 'fail' | 'run'): ArcadeTone {
    switch (kind) {
      case 'ok':
        return 'green';
      case 'fail':
        return 'red';
      case 'run':
        return 'cyan';
    }
  }
}
