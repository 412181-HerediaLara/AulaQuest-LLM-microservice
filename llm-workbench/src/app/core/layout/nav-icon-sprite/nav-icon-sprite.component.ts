import { ChangeDetectionStrategy, Component } from '@angular/core';

/**
 * Line icons of the shell navigation, as an SVG sprite referenced with
 * `<use href="#nav-<name>">`. Same glyphs as the redesign mock.
 *
 * TODO(ui-kit#33): replace with `GenericIcon` once it ships always-visible line icons for
 * navigation (it hides "decorative" icons in Fabio mode, and has no home/book/swords/...).
 */
@Component({
  selector: 'wb-nav-icon-sprite',
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './nav-icon-sprite.component.html',
  styles: `
    :host {
      position: absolute;
      width: 0;
      height: 0;
      overflow: hidden;
    }
  `,
})
export class NavIconSpriteComponent {}
