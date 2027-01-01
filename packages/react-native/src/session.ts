import Native from './NativeLivery';

/** A key whose signature on a catalog this app trusts. */
export interface LiveryKey {
  keyId: string;
  /** The raw Ed25519 public key, in base64. */
  publicKey: string;
  /** The contracts it may sign for, as globs; any when left out. */
  contracts?: string[];
}

export interface LiveryConfig {
  /** The catalog's base URL. */
  catalog: string;
  keys?: LiveryKey[];
  /** Accept an unsigned catalog. For development only. */
  unsigned?: boolean;
  /**
   * A catalog built into the app, drawn before any download: a folder of the Android app's assets
   * and of the iOS app's bundle.
   */
  bundled?: string;
  /** What the app knows of itself and its user, for designs with an audience. An agent never sets these. */
  facts?: Record<string, string>;
  /** Documents an agent may send inside a message, and for which contracts. Refused unless set. */
  agentBytes?: { contracts: string[]; maxBytes?: number; allowedKinds?: string[] };
  /** Hosts whose images may be fetched directly. */
  imageHosts?: string[];
  /** URL prefixes an `open-url` action may open. */
  urlAllowlist?: string[];
  /** Action kinds the app handles itself when an agent wired nothing to them (`navigate`, `dismiss`, `app:…`). */
  appKinds?: string[];
  /** A decision server for an agent's `{"query": …}` templates, and what it is told. */
  decisionEndpoint?: string;
  decisionContext?: Record<string, unknown>;
}

export interface LiveryPropertySpec {
  key: string;
  kind: 'DynamicString' | 'DynamicNumber' | 'DynamicBoolean' | 'DynamicValue' | 'String' | 'Action' | 'Actions' | (string & {});
  required: boolean;
  /** The actions' names, of an `Actions` property. */
  properties?: string[];
}

/** One contract as an A2UI component, which this device has a design for. */
export interface LiveryComponentSpec {
  name: string;
  contract: string;
  description: string;
  schema: Record<string, unknown>;
  properties: LiveryPropertySpec[];
  setInputs: string[];
}

/** An impression, a view, an action or an error: Livery's `TemplateEvent`. */
export interface LiveryEvent {
  type: string;
  atEpochMs: number;
  decisionId?: string;
  designId?: string;
  sha256?: string;
  action?: string;
  detail?: string;
  [key: string]: unknown;
}

const MAX_KEPT = 256;

/**
 * One catalog, opened on the device: downloaded, checked against the app's keys and kept. Share one
 * between every card of the catalog.
 */
export class LiverySession {
  private readonly listeners = new Set<(event: LiveryEvent) => void>();
  // What cards said before the app listened.
  private kept: LiveryEvent[] = [];
  private closed = false;
  private readonly subscription: { remove(): void };

  private constructor(
    /** The native session's number. */
    readonly id: number
  ) {
    this.subscription = Native.onLiveryEvent(({ session, event }) => {
      if (session !== this.id) return;
      const parsed = JSON.parse(event) as LiveryEvent;
      if (this.listeners.size > 0) this.listeners.forEach((listener) => listener(parsed));
      else this.kept = [...this.kept, parsed].slice(-MAX_KEPT);
    });
  }

  /**
   * Opens a catalog. A device that has it already opens at once and refreshes it in the background;
   * the first start waits for the download. With no network it opens with what there is, which may
   * be nothing: {@link components} is then empty until a {@link refresh}.
   */
  static async open(config: LiveryConfig): Promise<LiverySession> {
    return new LiverySession(Number(await Native.call('open', JSON.stringify({ config }))));
  }

  /** The components an agent can be offered: one for each contract this device has a design for. */
  async components(): Promise<LiveryComponentSpec[]> {
    return JSON.parse(await this.call('components'));
  }

  /** The A2UI catalog document of {@link components}, to tell an agent about. */
  async catalogSchema(catalogId: string): Promise<Record<string, unknown>> {
    return JSON.parse(await this.call('catalogSchema', { catalogId }));
  }

  /** Asks for a newer catalog. Cards on screen take what changed. */
  async refresh(): Promise<'Updated' | 'NotModified' | (string & {})> {
    return this.call('refresh');
  }

  /** Livery's events, for the app's analytics. Returns what stops it. */
  onEvent(listener: (event: LiveryEvent) => void): () => void {
    this.listeners.add(listener);
    const kept = this.kept;
    this.kept = [];
    kept.forEach(listener);
    return () => void this.listeners.delete(listener);
  }

  /** Cards still on screen show their fallback. */
  async close(): Promise<void> {
    if (this.closed) return;
    this.closed = true;
    this.subscription.remove();
    await this.call('close');
  }

  private call(method: string, args: Record<string, unknown> = {}): Promise<string> {
    return Native.call(method, JSON.stringify({ session: this.id, ...args }));
  }
}
