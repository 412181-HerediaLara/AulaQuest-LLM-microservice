import { ChangeDetectionStrategy, Component, HostListener, computed, input, output, signal } from '@angular/core';

export interface TourStep {
  target: string;
  title: string;
  description: string;
}

@Component({
  selector: 'app-guided-tour',
  standalone: true,
  templateUrl: './guided-tour.component.html',
  styleUrl: './guided-tour.component.scss',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class GuidedTourComponent {
  readonly steps = input.required<readonly TourStep[]>();
  readonly closed = output<void>();
  readonly stepChanged = output<number>();
  readonly step = signal(0);
  readonly current = computed(() => this.steps()[this.step()]);
  readonly last = computed(() => this.step() === this.steps().length - 1);

  next(): void { this.step.update(value => Math.min(value + 1, this.steps().length - 1)); this.stepChanged.emit(this.step()); }
  previous(): void { this.step.update(value => Math.max(value - 1, 0)); this.stepChanged.emit(this.step()); }
  close(): void { this.closed.emit(); }

  @HostListener('document:keydown.escape')
  onEscape(): void { this.close(); }

  @HostListener('document:keydown.arrowright')
  onRight(): void { this.next(); }

  @HostListener('document:keydown.arrowleft')
  onLeft(): void { this.previous(); }
}
