import { ChangeDetectionStrategy, Component, input, output } from '@angular/core';
import { GenericBadge, GenericButton, GenericCard, GenericEmptyState } from '@2026-p4-fe/ui';
import type { EligibleInteraction } from '../models/golden-set.models';

@Component({
  selector: 'wb-interaction-mining-panel',
  standalone: true,
  imports: [GenericBadge, GenericButton, GenericCard, GenericEmptyState],
  templateUrl: './interaction-mining-panel.component.html',
  styleUrl: './interaction-mining-panel.component.css',
  changeDetection: ChangeDetectionStrategy.OnPush
})
export class InteractionMiningPanelComponent {
  readonly interactions = input.required<readonly EligibleInteraction[]>();
  readonly promote = output<EligibleInteraction>();
}
