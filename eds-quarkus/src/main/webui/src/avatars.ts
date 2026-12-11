/**
 * Rune's avatars: creatures of the sagas for users, places and things for
 * rooms. EDS stores only the ID (e.g. "raven"); the pictures are Rune's own
 * line drawings (24×24, stroke in the text colour, cut-outs in the avatar's
 * background), so they follow the theme. Without an avatar, or with an ID
 * Rune doesn't know, the initial of the name is shown, as before. Runes and
 * symbols used by extremists (valknut, Othala, …) are left out on purpose.
 */
import { h } from './dom';
import { t } from './i18n';
import { pictureIds, sizedPicture, type AvatarKind, type PictureSize } from './avatar-pictures.ts';
import { own } from './own';

export type { AvatarKind } from './avatar-pictures.ts';


/** The name of each picture and who or what it is, in the chosen language. */
const NAMES: Record<string, () => [string, string]> = {
  raven: () => [t('Raven'), t('Huginn and Muninn, Odin\'s ravens')],
  wolf: () => [t('Wolf'), t('Geri and Freki')],
  bear: () => [t('Bear'), t('The berserkers\' bear')],
  eagle: () => [t('Eagle'), t('In the crown of Yggdrasil')],
  serpent: () => [t('Serpent'), t('Jörmungandr, around the world')],
  horse: () => [t('Horse'), t('Sleipnir, with eight legs')],
  boar: () => [t('Boar'), t('Gullinbursti, Freyr\'s golden boar')],
  stag: () => [t('Stag'), t('Eikthyrnir, on Valhalla\'s roof')],
  goat: () => [t('Goat'), t('Tanngrisnir, Thor\'s goat')],
  cat: () => [t('Cat'), t('Freyja\'s cats')],
  squirrel: () => [t('Squirrel'), t('Ratatoskr, on the world tree')],
  salmon: () => [t('Salmon'), t('Loki as a salmon')],
  tree: () => [t('World tree'), t('Yggdrasil')],
  longship: () => [t('Longship'), t('Over the sea')],
  longhouse: () => [t('Longhouse'), t('The hall')],
  mountain: () => [t('Mountain'), t('Jotunheim\'s peaks')],
  fjord: () => [t('Fjord'), t('Between the cliffs')],
  bridge: () => [t('Rainbow bridge'), t('Bifröst')],
  hearth: () => [t('Hearth'), t('The fire in the hall')],
  shield: () => [t('Shield'), t('The round shield')],
  horn: () => [t('Drinking horn'), t('For the feast')],
  helmet: () => [t('Helmet'), t('With eye guards, no horns')],
  sun: () => [t('Sun'), t('Sól')],
  moon: () => [t('Moon'), t('Máni')],
};

export function pictures(kind: AvatarKind): string[] {
  return pictureIds(kind);
}

export function describe(id: string): [string, string] {
  return own(NAMES, id)?.() ?? [id, ''];
}

/** The SVG of a picture; its markup is a constant above, never text from EDS. */
export function pictureSvg(kind: AvatarKind, id: string | undefined, size: PictureSize = 'small'): SVGSVGElement | null {
  const picture = sizedPicture(kind, id, size);
  return picture ? drawing(picture) : null;
}

/** The SVG of a picture of a size (`sizedPicture`, or `sizedEventPicture` of the pictures of events): stroked in the text colour, its pixels explicit. */
export function drawing(picture: { px: number; stroke: number; markup: string }): SVGSVGElement {
  const svg = document.createElementNS('http://www.w3.org/2000/svg', 'svg');
  for (const [name, value] of Object.entries({
    viewBox: '0 0 24 24', width: String(picture.px), height: String(picture.px), fill: 'none', stroke: 'currentColor', 'stroke-width': String(picture.stroke),
    'stroke-linecap': 'round', 'stroke-linejoin': 'round', 'aria-hidden': 'true', focusable: 'false',
  })) {
    svg.setAttribute(name, value);
  }
  svg.innerHTML = picture.markup;
  return svg;
}

/**
 * An avatar: the picture, or the initial of the name. The size is a class:
 * '' (30 px), 'small' (24 px), 'large' (44 px) or 'double' (64 px, with
 * the picture drawn natively at the large size, 48 px, not scaled up).
 */
export function avatar(kind: AvatarKind, id: string | undefined, name: string, size: '' | 'small' | 'large' | 'double' = ''): HTMLElement {
  const svg = pictureSvg(kind, id, size === 'double' ? 'large' : 'small');
  const element = h('span', { class: ['avatar', size, svg ? 'picture' : ''].filter(Boolean).join(' '), 'aria-hidden': 'true' });
  if (svg) {
    element.title = describe(id as string)[0];
    element.append(svg);
  } else {
    element.textContent = (name || '?').substring(0, 1).toUpperCase();
  }
  return element;
}
