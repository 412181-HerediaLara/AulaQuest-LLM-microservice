import { ChangeDetectionStrategy, Component, input } from '@angular/core';
import { CandidateView } from '../../core/models';
import { candidateRole, STATUS_MESSAGES } from '../../core/human-messages';

@Component({
  selector: 'app-candidate-chain', standalone: true, templateUrl: './candidate-chain.component.html', styleUrl: './candidate-chain.component.scss',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class CandidateChainComponent { readonly candidates = input.required<CandidateView[]>(); readonly evaluator = input(false); protected readonly role = candidateRole; protected readonly messages = STATUS_MESSAGES; }
