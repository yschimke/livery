// The parts of the TypeScript Remote Compose player (vendor/PROVENANCE.md) @yschimke/livery-a2ui uses.
export type HostValue = number | string | number[];

export interface HostApi {
  variables(): Record<string, string>;
  get(name: string): HostValue | undefined;
  set(name: string, value: HostValue): boolean;
  onAction(name: string, handler: (value: unknown, name: string) => void): () => void;
  onChange(name: string, handler: (value: HostValue | undefined, name: string) => void): () => void;
  dispose(): void;
}

export interface RcdPlayer {
  setDensity(density: number): void;
  repaint(): void;
  /** Holds drawing until the returned function is called, then draws once. Absent before rc-players' next release. */
  holdFrames?(): () => void;
  measureSize(): { width: number; height: number } | null;
  resize(width: number, height: number): void;
  setTheme(theme: 'light' | 'dark' | 'auto'): void;
}

export interface RcPlayerHandle {
  loadFromArrayBuffer(buffer: ArrayBuffer): Promise<unknown>;
  resize(width: number, height: number): void;
  destroy(): void;
  player: RcdPlayer;
  canvas: HTMLCanvasElement;
}

export function createPlayer(container: HTMLElement, options?: { width?: number; height?: number; theme?: 'light' | 'dark' | 'auto'; background?: string }): RcPlayerHandle;
export function createHostApi(player: RcdPlayer): HostApi;

/** What one card of a prepared document shows; sizes are physical pixels. */
export interface CardFrame {
  values: Readonly<Record<string, HostValue>>;
  bitmaps?: Readonly<Record<string, HTMLImageElement | ImageBitmap>>;
  width: number;
  height: number;
  density: number;
  fitHeight?: boolean;
  minHeight?: number;
}

export interface PreparedCard {
  readonly canvas: HTMLCanvasElement;
  show(frame: CardFrame): Promise<boolean>;
  resize(width: number, height: number, density: number): void;
  measureSize(): { width: number; height: number } | null;
  destroy(): void;
}

export interface PreparedDocument {
  variables(): Record<string, string>;
  createCard(canvas: HTMLCanvasElement, options?: { onAction?(name: string, value: unknown): void }): PreparedCard;
  destroy(): void;
}

/** One parsed document that draws many cards. Undefined before rc-players' next release. */
export const prepareDocument: ((data: ArrayBuffer) => PreparedDocument) | undefined;
