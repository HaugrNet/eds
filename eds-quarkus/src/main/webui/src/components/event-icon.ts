import { drawing } from '../avatars';
import { h } from '../dom';
import { t } from '../i18n';
import { sizedEventPicture } from '../event-icons';
import type { PictureSize } from '../avatar-pictures';
import type { EventType } from '../features/calendar';

/** The name of a kind of event, in the chosen language. */
export function typeName(type: EventType): string {
  switch (type) {
    case 'birthday': return t('Birthday');
    case 'anniversary': return t('Anniversary');
    case 'school': return t('School');
    case 'work': return t('Work');
    case 'travel': return t('Travel');
    case 'visit': return t('Visit');
    case 'appointment': return t('Appointment');
    case 'party': return t('Party');
    case 'sport': return t('Sport');
    case 'call': return t('Call');
    case 'christmas': return t('Christmas');
    case 'easter': return t('Easter');
    case 'newyear': return t('New Year');
    case 'eid': return t('Eid');
    case 'diwali': return t('Diwali');
    case 'hanukkah': return t('Hanukkah');
    case 'other': return t('Other');
  }
}

/**
 * The picture of a kind of event, drawn natively at a size (small 24 px for
 * a chip, large 48 px for the picker and the focus), stroked in the text
 * colour. It is decoration for the eyes: the name of the kind is in the text
 * for screen readers (`label`, the name of the kind unless another is
 * given; '' where the text around it already says it). Null for no kind, and for `other`, which has no picture.
 */
export function eventIcon(type: EventType | undefined, size: PictureSize, label?: string): HTMLElement | null {
  const picture = sizedEventPicture(type, size);
  if (!type || !picture) {
    return null;
  }
  return h('span', { class: `event-icon ${size}` }, drawing(picture), label === '' ? null : h('span', { class: 'sr-only' }, `${label ?? typeName(type)}: `));
}
