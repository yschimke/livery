import { TurboModuleRegistry, type CodegenTypes, type TurboModule } from 'react-native';

export type NativeLiveryEvent = Readonly<{
  session: CodegenTypes.Int32;
  /** A Livery `TemplateEvent` as JSON. */
  event: string;
}>;

/** livery-embed's `LiveryEmbedSessions`: one call, so both platforms only forward text. */
export interface Spec extends TurboModule {
  call(method: string, args: string): Promise<string>;
  readonly onLiveryEvent: CodegenTypes.EventEmitter<NativeLiveryEvent>;
}

export default TurboModuleRegistry.getEnforcing<Spec>('Livery');
