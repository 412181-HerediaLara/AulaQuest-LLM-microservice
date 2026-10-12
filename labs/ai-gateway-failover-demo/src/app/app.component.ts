import { ChangeDetectionStrategy, Component } from '@angular/core';
import { DemoPageComponent } from './features/failover-demo/demo-page.component';
@Component({selector: 'app-root', standalone: true, imports: [DemoPageComponent], template: '<app-failover-demo-page />', changeDetection: ChangeDetectionStrategy.OnPush})
export class AppComponent {}
