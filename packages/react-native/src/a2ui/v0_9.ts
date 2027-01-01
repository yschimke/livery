import * as a2ui from 'a2ui-react-native-renderer/v0_9';
import type { LiverySession } from '../session';
import { liveryDefinitions, type LiveryA2uiOptions, type LiveryCatalogComponents } from './catalog';

export type { LiveryA2uiOptions } from './catalog';

type Definition = Parameters<typeof a2ui.defineA2UICatalog>[0];

export interface LiveryCatalogOptions extends LiveryA2uiOptions {
  /** The catalog id the agent names in `createSurface`. */
  catalogId: string;
  /** The app's own components, such as `Column` and `Text`: the renderer brings none. */
  components?: LiveryCatalogComponents;
  functions?: Definition['functions'];
}

/** An A2UI 0.9 and 0.9.1 catalog of the app's components and one for each card the session can draw. */
export async function liveryCatalog(session: LiverySession, { catalogId, components, functions, ...options }: LiveryCatalogOptions): Promise<a2ui.A2UICatalog> {
  const cards = await liveryDefinitions(
    session,
    {
      action: a2ui.A2UIActionSchema,
      string: a2ui.A2UIDynamicStringSchema,
      number: a2ui.A2UIDynamicNumberSchema,
      boolean: a2ui.A2UIDynamicBooleanSchema,
      value: a2ui.A2UIDynamicValueSchema,
    },
    options
  );
  return a2ui.defineA2UICatalog({ id: catalogId, components: { ...components, ...cards } as Definition['components'], functions });
}
