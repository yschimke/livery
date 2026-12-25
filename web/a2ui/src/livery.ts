/**
 * Livery's web session: Kotlin's own pipeline (`livery-web`, compiled to Wasm), behind a typed
 * API. Nothing here selects, trusts or binds: it passes JSON across and back.
 */
export interface LiveryConfig {
  /** The catalog's base URL; `manifest.json` is fetched from beside it. */
  catalog: string;
  /** App-configured HTTPS POST endpoint for contract decisions (§8.3); never supplied by the agent. */
  decisionEndpoint?: string;
  decisionContext?: { nowEpochMs?: number; platform: string; locale: string; appVersion: number; bucketingId: string; segments?: string[] };
  /** Trusted Ed25519 keys, the public key as base64 of its raw 32 bytes. */
  keys?: { keyId: string; publicKey: string; contracts?: string[] }[];
  /** Accept an unsigned catalog: development only. */
  unsigned?: boolean;
  /** Persist catalog state and blobs in IndexedDB (default true); false uses session memory. */
  persistentCache?: boolean;
  /** Documents an agent sends with a message (`template.inline`): refused unless set. */
  agentBytes?: { contracts: string[]; maxBytes?: number; allowedKinds?: string[] };
  /** Risky features a signed inline document may use (`shaders`, …). */
  signedFeatures?: string[];
  /** Hosts images are fetched from directly. */
  imageHosts?: string[];
  /** URL prefixes an `open-url` action may open. */
  urlAllowlist?: string[];
  /** Action kinds the page handles itself when the agent didn't wire them. */
  appKinds?: string[];
}

export interface LiveryPropertySpec {
  key: string;
  kind: 'DynamicString' | 'DynamicNumber' | 'DynamicBoolean' | 'DynamicValue' | 'String' | 'Action' | 'Actions' | 'Any';
  required: boolean;
  /** For `Actions`: the contract's action names. */
  properties?: string[];
}

export interface LiveryComponentSpec {
  name: string;
  contract: string;
  description: string;
  /** The component's JSON schema, as A2UI advertises it. */
  schema: Record<string, unknown>;
  properties: LiveryPropertySpec[];
  /** Inputs the contract's `set` actions write back. */
  setInputs: string[];
}

export interface LiverySpace {
  widthDp?: number;
  heightDp?: number;
  density?: number;
  colorScheme?: string;
  /** Theme roles (`primary`, `surface`, `onSurface`, …) as `#RRGGBB` or `#AARRGGBB`. */
  theme?: Record<string, string>;
  /** What the render's events carry as `decisionId`: `a2ui:<surfaceId>/<componentId>` for an A2UI component. */
  decisionId?: string;
  /** The player takes images beside the document: [Rendered.images] has them, for [LiverySession.images]. */
  separateImages?: boolean;
}

export type Rendered =
  | {
      ok: true;
      render: number;
      /** The document to play; load it only when [documentKey] changes, otherwise set [values]. */
      document: Uint8Array;
      documentKey: string;
      /** Impression identity; a new decision can reuse the same documentKey. */
      presentationKey: string;
      /** Its named values: strings, numbers (booleans as 1 or 0), colours as `#AARRGGBB`. */
      values: Record<string, string | number>;
      design: string;
      sha256: string;
      /** The template's own height in dp: what to draw it at when the page gives the component none. */
      heightDp?: number;
      pending?: boolean;
      /** An authored target minimum, retained when sizing to the measured root. */
      minHeightDp?: number;
      /** With `separateImages`, each URL the document draws an image from, with that image's SHA-256. */
      images?: Record<string, string>;
    }
  | { ok: false; reason: string; waiting?: boolean; pending?: boolean };

export type Routed =
  | { route: 'agent'; action: Record<string, unknown>; shadowed: string[] }
  | { route: 'set'; input: string; value: unknown; agent?: { action: Record<string, unknown>; shadowed: string[] } }
  | { route: 'app'; kind: string; action: string; args: Record<string, string> }
  | { route: 'dropped'; reason: string };

/** The `livery-web` module's exports (`livery-livery-web.mjs`). */
export interface LiveryWebModule {
  liveryOpen(config: string): Promise<unknown>;
  liveryClose(session: number): void;
  liveryRefresh(session: number): Promise<unknown>;
  liveryComponents(session: number): Promise<unknown>;
  liveryCatalogSchema(session: number, catalogId: string): Promise<unknown>;
  liveryRender(session: number, name: string, props: string, space: string): Promise<unknown>;
  liveryShown(session: number, render: number): void;
  liveryRelease(session: number, render: number): void;
  liveryImage(session: number, render: number, sha256: string): string | null | undefined;
  liveryAction(session: number, render: number, name: string, valueType: string, value: string | null): Promise<unknown>;
  liveryEvents(session: number): string;
  liveryFetchPending(session: number): Promise<unknown>;
  liveryFetchImages(session: number): Promise<unknown>;
}

/** Loads the Wasm module shipped in this package (`dist/livery-web/`). */
export async function loadLiveryWeb(): Promise<LiveryWebModule> {
  // The path is computed so a bundler leaves it alone: the module fetches its .wasm beside itself.
  const url = new URL('./livery-web/livery-livery-web.mjs', import.meta.url).href;
  return (await import(/* @vite-ignore */ url)) as LiveryWebModule;
}

export class LiverySession {
  private constructor(private readonly lib: LiveryWebModule, readonly id: number) {}

  /** Opens [config]'s catalog (fetching it once) with [lib], or the module this package ships. */
  static async open(config: LiveryConfig, lib?: LiveryWebModule): Promise<LiverySession> {
    const m = lib ?? (await loadLiveryWeb());
    return new LiverySession(m, Number(await m.liveryOpen(JSON.stringify(config))));
  }

  /** Close after removing the session's components. Cancels pending work and clears listeners. */
  close(): void { this.waiting.clear(); this.decoded.clear(); this.lib.liveryClose(this.id); }

  async refresh(): Promise<string> {
    return String(await this.lib.liveryRefresh(this.id));
  }

  /** The components to register: one per contract the catalog can play here now. */
  async components(): Promise<LiveryComponentSpec[]> {
    return JSON.parse(String(await this.lib.liveryComponents(this.id)));
  }

  /** The A2UI catalog JSON of those components, to prompt an agent with. */
  async catalogSchema(catalogId: string): Promise<Record<string, unknown>> {
    return JSON.parse(String(await this.lib.liveryCatalogSchema(this.id, catalogId)));
  }

  async render(name: string, props: Record<string, unknown>, space: LiverySpace = {}): Promise<Rendered> {
    const r = JSON.parse(String(await this.lib.liveryRender(this.id, name, JSON.stringify(props), JSON.stringify(space))));
    return r.ok ? { ...r, document: base64ToBytes(r.document) } : r;
  }

  /** Decoded images by hash, last used last: cards showing one photo share it. */
  private readonly decoded = new Map<string, Promise<HTMLImageElement | undefined>>();

  /**
   * The pictures of render [render], decoded, by the URL its document draws them from. One that
   * can't be decoded is left out, and the document draws nothing there. Call before [release].
   */
  async images(render: number, images: Record<string, string>): Promise<Record<string, HTMLImageElement>> {
    const found = await Promise.all(Object.entries(images).map(async ([url, hash]) => {
      let picture = this.decoded.get(hash);
      if (!picture) {
        const bytes = this.lib.liveryImage(this.id, render, hash);
        picture = bytes ? decode(base64ToBytes(bytes)) : Promise.resolve(undefined);
        // Not kept when it failed: the next card asks again.
        void picture.then((p) => { if (!p) this.decoded.delete(hash); });
      }
      this.decoded.delete(hash);
      this.decoded.set(hash, picture);
      if (this.decoded.size > MAX_IMAGES) this.decoded.delete(this.decoded.keys().next().value!);
      return [url, await picture] as const;
    }));
    return Object.fromEntries(found.filter((entry): entry is [string, HTMLImageElement] => entry[1] !== undefined));
  }

  private pendingFetch: Promise<void> = Promise.resolve();

  /** Run after rendering an answer marked pending, then render again. */
  fetchPending(): Promise<void> {
    this.pendingFetch = this.pendingFetch.then(async () => { await this.lib.liveryFetchPending(this.id); }).catch(() => {});
    return this.pendingFetch;
  }

  private fetching: Promise<unknown> = Promise.resolve();
  private readonly waiting = new Set<(arrived: boolean) => void>();

  /**
   * Fetches the images renders were waiting for (`waiting: true`), off the render path, then calls
   * every [whenImagesArrive] callback, whichever render asked: the session's misses are one queue,
   * so one fetch can bring another component's image. Fetches run one after another. `arrived` is
   * false when one of them could not be fetched: render again, and a render still waiting has
   * failed.
   */
  fetchImages(): Promise<void> {
    this.fetching = this.fetching.then(async () => {
      let arrived = false;
      try { arrived = String(await this.lib.liveryFetchImages(this.id)) === 'true'; } catch { /* as a miss */ }
      const callbacks = [...this.waiting];
      this.waiting.clear();
      callbacks.forEach((c) => c(arrived));
    }).catch(() => {});
    return this.fetching as Promise<void>;
  }

  /** [callback] runs once, when the next fetch ends: render again then. */
  whenImagesArrive(callback: (arrived: boolean) => void): void {
    this.waiting.add(callback);
  }

  shown(render: number): void {
    this.lib.liveryShown(this.id, render);
  }

  release(render: number): void {
    this.lib.liveryRelease(this.id, render);
  }

  async action(render: number, name: string, valueType: string, value: unknown): Promise<Routed> {
    const text = value === null || value === undefined ? null : String(value);
    return JSON.parse(String(await this.lib.liveryAction(this.id, render, name, valueType, text)));
  }

  /** Livery's events since the last call: impressions, actions, fallbacks, errors. */
  events(): Record<string, unknown>[] {
    return JSON.parse(this.lib.liveryEvents(this.id));
  }
}

/** Images a session keeps decoded. */
const MAX_IMAGES = 64;

async function decode(bytes: Uint8Array): Promise<HTMLImageElement | undefined> {
  const url = URL.createObjectURL(new Blob([bytes as Uint8Array<ArrayBuffer>]));
  try {
    const image = new Image();
    image.src = url;
    await image.decode();
    return image;
  } catch (e) {
    console.warn('Livery: an image could not be decoded', e);
    return undefined;
  } finally { URL.revokeObjectURL(url); }
}

function base64ToBytes(b64: string): Uint8Array {
  const s = atob(b64);
  const out = new Uint8Array(s.length);
  for (let i = 0; i < s.length; i++) out[i] = s.charCodeAt(i);
  return out;
}
