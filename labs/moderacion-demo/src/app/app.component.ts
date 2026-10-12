import { ChangeDetectionStrategy, Component } from '@angular/core';
import { ModerationPage } from './moderation/moderation-page/moderation-page';

@Component({selector: 'app-root', standalone: true, imports: [ModerationPage], template: '<app-moderation-page />', changeDetection: ChangeDetectionStrategy.OnPush})
export class AppComponent {}
