/**
 * The pictures of the kinds of events of the calendar (FEATURES.md,
 * "Calendar"), in the style of Rune's avatars (avatar-pictures.ts): line
 * drawings on a 24×24 grid, stroked in the text colour (`currentColor`, so
 * they follow the theme), drawn natively at the same two sizes, not scaled.
 * The motifs are neutral and plain: a cake, a book, a fir tree, an egg, a
 * lantern, an oil lamp, a menorah. Nothing here touches the page, so it can be
 * tested.
 */
import { PICTURE_SIZES, type PictureSize } from './avatar-pictures.ts';
import type { EventType } from './features/calendar.ts';
import { own } from './own.ts';

/** The SVG's inner markup of each picture: constants of this file, never data. `other` has none. */
const PICTURES: Record<Exclude<EventType, 'other'>, string> = {
  birthday: `<path d='M4.5 20.5v-6.5h15v6.5zM7 14v-3h10v3'/><path d='M4.5 17q1.25-1.5 2.5 0t2.5 0 2.5 0 2.5 0 2.5 0 2.5 0'/><path d='M12 11V7.5M12 3.3c1 1.2 1.2 2.1 0 3.1-1.2-1-1-1.9 0-3.1z'/>`,
  anniversary: `<circle cx='9' cy='15' r='4.5'/><circle cx='15' cy='15' r='4.5'/><path d='M12 3.5l1.7 1.9L12 7.3l-1.7-1.9z'/>`,
  school: `<path d='M12 6.5C10 5 7 4.5 3.5 5v13c3.5-.5 6.5 0 8.5 1.5 2-1.5 5-2 8.5-1.5V5C17 4.5 14 5 12 6.5z'/><path d='M12 6.5v13M6 8.7c1.4-.1 2.8 0 4 .4M6 11.7c1.4-.1 2.8 0 4 .4'/>`,
  work: `<rect x='3' y='7.5' width='18' height='12' rx='2'/><path d='M9 7.5V5.5A1.5 1.5 0 0 1 10.5 4h3A1.5 1.5 0 0 1 15 5.5v2M3 13h18M11 12h2v2.5h-2z'/>`,
  travel: `<rect x='5' y='8' width='14' height='11.5' rx='2'/><path d='M9.5 8V5.5A1.5 1.5 0 0 1 11 4h2a1.5 1.5 0 0 1 1.5 1.5V8M9 8v11.5M15 8v11.5M8 19.5v1.5M16 19.5v1.5'/>`,
  visit: `<path d='M6.5 20.5V3.5h11v17M3.5 20.5h17'/><path d='M9.5 7h5v4.5h-5z'/><path d='M14.6 15.5h.01' stroke-width='2.2'/>`,
  appointment: `<rect x='4' y='5.5' width='16' height='15' rx='2'/><path d='M4 10h16M8.5 3.5v4M15.5 3.5v4M9 15.2l2.1 2.1 3.9-4.1'/>`,
  party: `<path d='M12 3.5c3 0 5 2.3 5 5.3 0 3.2-2.4 5.5-5 6.2-2.6-.7-5-3-5-6.2 0-3 2-5.3 5-5.3z'/><path d='M12 15l-1 1.5h2zM12 16.5c-1.6 1.3 1.6 2.6 0 3.9M9.6 7.8c.3-1 .9-1.6 1.7-1.9'/>`,
  sport: `<circle cx='12' cy='12' r='8.5'/><path d='M3.5 12h17M12 3.5v17M6 6c2.2 2.2 2.2 9.8 0 12M18 6c-2.2 2.2-2.2 9.8 0 12'/>`,
  call: `<path d='M5 5.5c0-1 .8-2 1.9-2h2l1.5 4-2 1.3c1 2.2 2.5 3.7 4.7 4.7l1.3-2 4 1.5v2c0 1.1-1 1.9-2 1.9C10 18.8 5.2 13.8 5 5.5z'/>`,
  christmas: `<path d='M12 3l4 5.5h-2.2l3.7 5h-2.8l4.3 6H5l4.3-6H6.5l3.7-5H8z'/><path d='M12 19.5v2'/>`,
  easter: `<path d='M12 2.8c3.4 0 6.2 5.2 6.2 9.6a6.2 6.2 0 0 1-12.4 0c0-4.4 2.8-9.6 6.2-9.6z'/><path d='M6.1 13.2l2.5-2 2.5 2 2.5-2 2.5 2 1.8-1.4'/>`,
  newyear: `<path d='M11 6l1.6 5.4L18 13l-5.4 1.6L11 20l-1.6-5.4L4 13l5.4-1.6z'/><path d='M19 3v4M17 5h4M5.5 3.5v2.6M4.2 4.8h2.6'/>`,
  eid: `<path d='M12 2.5v2M9.8 4.5h4.4l.9 2H8.9z'/><path d='M8.9 6.5c-2 1.5-2.5 4-2.5 6s.5 4.5 2.5 6h6.2c2-1.5 2.5-4 2.5-6s-.5-4.5-2.5-6'/><path d='M12 6.5v12M9.6 12.5h4.8M9.5 18.5l-.5 2.5h6l-.5-2.5'/>`,
  diwali: `<path d='M3 13.5h18c-.6 4.2-4.3 7-9 7s-8.4-2.8-9-7z'/><path d='M12 3c1.8 2.3 2.8 3.8 2.8 5.5a2.8 2.8 0 0 1-5.6 0C9.2 6.8 10.2 5.3 12 3z'/><path d='M12 11.7v1.8M8.5 22h7'/>`,
  hanukkah: `<path d='M2.8 9Q12 25 21.2 9'/><path d='M2.8 9V7M5.1 12.5V7M7.4 15V7M9.7 16.5V7M12 17V3.5M14.3 16.5V7M16.6 15V7M18.9 12.5V7M21.2 9V7'/><path d='M12 17v4M8.5 21h7'/>`,
};

/** The kinds of events which have a picture. */
export function pictureTypes(): Exclude<EventType, 'other'>[] {
  return Object.keys(PICTURES) as Exclude<EventType, 'other'>[];
}

/**
 * The markup of the picture of a kind for a size, with the widths of its
 * own strokes (the dots) in the proportion of the size's line; undefined
 * for `other` and for anything which is no kind.
 */
export function sizedEventPicture(type: string | undefined, size: PictureSize = 'small'): { px: number; stroke: number; markup: string } | undefined {
  const markup = own(PICTURES as Record<string, string>, type);
  if (!markup) {
    return undefined;
  }
  const { px, stroke } = PICTURE_SIZES[size];
  const factor = stroke / PICTURE_SIZES.small.stroke;
  return { px, stroke, markup: factor === 1 ? markup : markup.replace(/stroke-width='([\d.]+)'/g, (_, width) => `stroke-width='${+(Number(width) * factor).toFixed(3)}'`) };
}
