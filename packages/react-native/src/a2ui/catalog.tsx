import { useMemo, type ReactNode } from 'react';
import { z } from 'zod';
import { NativeCard, type CardAction } from '../NativeCard';
import type { LiveryComponentSpec, LiveryPropertySpec, LiverySession } from '../session';

export interface LiveryA2uiOptions {
  /** Theme roles as `#RRGGBB` or `#AARRGGBB`. Material 3's baseline fills the rest. */
  theme?: Record<string, string>;
  /** The system's unless set. */
  colorScheme?: 'light' | 'dark';
  /** An action of a kind in the session's `appKinds` that the agent wired nothing to. */
  onAppAction?: (kind: string, action: string, args: Record<string, string>, component: string) => void;
  /**
   * What the agent should hear about: data a contract refuses, no design that can draw, a changed
   * value it gave no path for. Send it as A2UI's `error` message.
   */
  onProblem?: (component: string, message: string) => void;
  /** Drawn when no design can. Nothing by default. */
  fallback?: (spec: LiveryComponentSpec, reason: string) => ReactNode;
}

/** Definitions from the renderer's `defineA2UIComponent`, by name, each with its own props. */
export type LiveryCatalogComponents = Record<string, { schema: z.ZodObject; description?: string; presenter: (input: any) => ReactNode }>;

/** What a version of A2UI calls its shared types: the same in 0.9 and 1.0, each from its own entry point. */
export interface A2uiSchemas {
  action: z.ZodTypeAny;
  string: z.ZodTypeAny;
  number: z.ZodTypeAny;
  boolean: z.ZodTypeAny;
  value: z.ZodTypeAny;
}

/** The part of a presenter's input Livery reads, in either version. */
interface PresenterInput {
  props: Record<string, unknown>;
  theme?: unknown;
  surfaceId: string;
  componentId: string;
  dispatch: (action: never) => void;
}

/** The same schema as Kotlin's projection (`livery-a2ui`) writes for the agent. */
export function schemaOf(spec: LiveryComponentSpec, types: A2uiSchemas): z.ZodObject {
  return z.object(
    Object.fromEntries(
      spec.properties.map((p) => {
        const schema = propertySchema(p, types);
        return [p.key, p.required ? schema : schema.optional()];
      })
    )
  );
}

function propertySchema(p: LiveryPropertySpec, types: A2uiSchemas): z.ZodTypeAny {
  switch (p.kind) {
    case 'DynamicString': return types.string;
    case 'DynamicNumber': return types.number;
    case 'DynamicBoolean': return types.boolean;
    case 'DynamicValue': return types.value;
    case 'String': return z.string();
    case 'Action': return types.action;
    case 'Actions': return z.object(Object.fromEntries((p.properties ?? []).map((name) => [name, types.action.optional()]))).strict();
    default: return z.any();
  }
}

/** One A2UI component for each contract the session can draw, by component name. */
export async function liveryDefinitions(session: LiverySession, types: A2uiSchemas, options: LiveryA2uiOptions) {
  const definitions: Record<string, { schema: z.ZodObject; description?: string; presenter: (input: PresenterInput) => ReactNode }> = {};
  for (const spec of await session.components()) {
    definitions[spec.name] = {
      schema: schemaOf(spec, types),
      ...(spec.description ? { description: spec.description } : undefined),
      presenter: (input) => <A2uiCard {...input} session={session} spec={spec} options={options} />,
    };
  }
  return definitions;
}

function A2uiCard({ session, spec, options, props, theme, surfaceId, componentId, dispatch }: PresenterInput & { session: LiverySession; spec: LiveryComponentSpec; options: LiveryA2uiOptions }) {
  // The agent's own colour, where the surface's theme carries one (A2UI 0.9).
  const primary = (theme as { primaryColor?: unknown } | undefined)?.primaryColor;
  const request = useMemo(
    () => ({
      component: spec.name,
      // The setters the renderer adds are functions, which JSON leaves out.
      props,
      theme: { ...options.theme, ...(typeof primary === 'string' ? { primary } : undefined) },
      decisionId: `a2ui:${surfaceId}/${componentId}`,
    }),
    [spec, props, options.theme, primary, surfaceId, componentId]
  );

  const send = ({ action, shadowed }: { action: Record<string, unknown>; shadowed: string[] }) => {
    if (shadowed.length > 0) options.onProblem?.(spec.name, `the event context names the template's own arguments ${JSON.stringify(shadowed)}`);
    // The renderer reads the context's paths now, and runs a function call on the device.
    dispatch(action as never);
  };
  const onAction = (action: CardAction) => {
    switch (action.route) {
      case 'agent':
        return send(action);
      case 'set': {
        const setter = props[`set${action.input.charAt(0).toUpperCase()}${action.input.slice(1)}`];
        if (typeof setter === 'function') setter(action.value);
        else options.onProblem?.(spec.name, `${spec.name}.${action.input} is not bound to a data-model path, so the card can't write it`);
        if (action.agent) send(action.agent);
        return;
      }
      case 'app':
        return options.onAppAction?.(action.kind, action.action, action.args, spec.name);
    }
  };
  return (
    <NativeCard
      session={session}
      request={request}
      colorScheme={options.colorScheme}
      onAction={onAction}
      onFallback={(reason) => options.onProblem?.(spec.name, reason)}
      fallback={options.fallback && ((reason) => options.fallback?.(spec, reason))}
    />
  );
}
