import components from '../../../test-data/components.json';
import type { NativeLiveryEvent } from '../NativeLivery';
import type { LiveryComponentSpec } from '../session';

/** livery-embed's side of the bridge, as the tests see it. */
export const calls: { method: string; args: Record<string, unknown> }[] = [];
const listeners = new Set<(event: NativeLiveryEvent) => void>();
let sessions = 0;

/** What livery-embed answers for the sample catalog's quantity stepper. */
export const COMPONENTS: LiveryComponentSpec[] = components;

export const emit = (session: number, event: object) => listeners.forEach((l) => l({ session, event: JSON.stringify(event) }));

export default {
  call: async (method: string, text: string) => {
    calls.push({ method, args: JSON.parse(text) });
    switch (method) {
      case 'open': return String(++sessions);
      case 'components': return JSON.stringify(COMPONENTS);
      case 'refresh': return 'Updated';
      default: return '{}';
    }
  },
  onLiveryEvent: (listener: (event: NativeLiveryEvent) => void) => {
    listeners.add(listener);
    return { remove: () => void listeners.delete(listener) };
  },
};
