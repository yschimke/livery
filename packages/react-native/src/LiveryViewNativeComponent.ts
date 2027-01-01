import { codegenNativeComponent, type CodegenTypes, type ViewProps } from 'react-native';

export type NativeMessageEvent = Readonly<{
  /** What the card says, as JSON: livery-embed's `LiveryEmbedCard`. */
  message: string;
}>;

export interface NativeProps extends ViewProps {
  session: CodegenTypes.Int32;
  /** livery-embed's `EmbedRequest`, as JSON. */
  request: string;
  onLiveryMessage?: CodegenTypes.DirectEventHandler<NativeMessageEvent>;
}

export default codegenNativeComponent<NativeProps>('LiveryView');
