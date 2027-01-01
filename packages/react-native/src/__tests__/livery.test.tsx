import { act, render, screen } from '@testing-library/react-native';
import { Text } from 'react-native';
import * as v09 from 'a2ui-react-native-renderer/v0_9';
import * as v1 from 'a2ui-react-native-renderer/v1';
import { LiveryCard, LiverySession, type LiveryAction } from '..';
import { forgetHeights } from '../NativeCard';
import * as livery09 from '../a2ui/v0_9';
import * as livery1 from '../a2ui/v1';
import { calls, emit } from './native';

jest.mock('../NativeLivery', () => jest.requireActual('./native'));
jest.mock('../LiveryViewNativeComponent', () => {
  const { View } = jest.requireActual('react-native');
  return { __esModule: true, default: (props: object) => <View {...props} testID="native" /> };
});

const open = () => LiverySession.open({ catalog: 'https://example.com/livery/', keys: [{ keyId: 'k', publicKey: 'AAAA' }] });
const native = () => screen.getByTestId('native', { includeHiddenElements: true });
const request = () => JSON.parse(native().props.request);
/** The native card says something. */
const say = (message: object) => act(async () => native().props.onLiveryMessage({ nativeEvent: { message: JSON.stringify(message) } }));
const heightOf = () => Object.assign({}, ...native().props.style.flat()).height;

beforeEach(() => {
  calls.length = 0;
  forgetHeights();
});

describe('a session', () => {
  it('opens its catalog and asks by number', async () => {
    const session = await open();
    await session.catalogSchema('https://example.com/c');
    expect(await session.refresh()).toBe('Updated');
    expect(calls).toEqual([
      { method: 'open', args: { config: { catalog: 'https://example.com/livery/', keys: [{ keyId: 'k', publicKey: 'AAAA' }] } } },
      { method: 'catalogSchema', args: { session: session.id, catalogId: 'https://example.com/c' } },
      { method: 'refresh', args: { session: session.id } },
    ]);
  });

  it('keeps its own events until the app listens', async () => {
    const session = await open();
    const other = await open();
    emit(session.id, { type: 'Impression' });
    emit(other.id, { type: 'Viewable' });
    const heard: string[] = [];
    const stop = session.onEvent((e) => heard.push(e.type));
    emit(session.id, { type: 'Action' });
    stop();
    expect(heard).toEqual(['Impression', 'Action']);
  });

  it('closes once', async () => {
    const session = await open();
    await session.close();
    await session.close();
    expect(calls.filter((c) => c.method === 'close')).toHaveLength(1);
  });
});

describe('a card', () => {
  it('sends its data and takes the height its card has', async () => {
    const session = await open();
    await render(<LiveryCard session={session} contract="promo/banner@1" data={{ headline: 'Hi' }} design="bold" colorScheme="dark" estimatedHeight={90} />);
    expect(native().props.session).toBe(session.id);
    expect(request()).toEqual({ contract: 'promo/banner@1', props: { headline: 'Hi', design: 'bold' }, colorScheme: 'dark' });
    expect(heightOf()).toBe(90);
    await say({ type: 'size', heightDp: 132 });
    expect(heightOf()).toBe(132);
    await screen.unmount();
    // The next of its kind starts at that height.
    await render(<LiveryCard session={session} contract="promo/banner@1" data={{ headline: 'Two' }} design="bold" />);
    expect(heightOf()).toBe(132);
  });

  it('shows the fallback when nothing can draw, and the card when it can again', async () => {
    const session = await open();
    await render(<LiveryCard session={session} contract="promo/banner@1" data={{}} fallback={(reason) => <Text>{`plain: ${reason}`}</Text>} />);
    await say({ type: 'fallback', reason: 'fetching', pending: true });
    expect(screen.queryByText(/plain/)).toBeNull();
    await say({ type: 'fallback', reason: 'headline: missing', pending: false });
    expect(screen.getByText('plain: headline: missing')).toBeTruthy();
    await say({ type: 'shown', design: 'banner-classic' });
    expect(screen.queryByText(/plain/)).toBeNull();
  });

  it('keeps the height it fills under its fallback, to choose a design again', async () => {
    const session = await open();
    await render(<LiveryCard session={session} contract="promo/banner@1" data={{}} fillHeight fallback={<Text>plain</Text>} />);
    await say({ type: 'fallback', reason: 'headline: missing', pending: false });
    expect(screen.getByText('plain')).toBeTruthy();
    expect(Object.assign({}, ...native().props.style.flat())).toMatchObject({ position: 'absolute', top: 0, bottom: 0, opacity: 0 });
    expect(heightOf()).toBeUndefined();
  });

  it('gives an action and a change to the handlers of the latest render', async () => {
    const session = await open();
    const old = jest.fn();
    const actions: LiveryAction[] = [];
    const changes: unknown[] = [];
    await render(<LiveryCard session={session} contract="shop/quantity@1" data={{}} onAction={old} />);
    await screen.rerender(<LiveryCard session={session} contract="shop/quantity@1" data={{}} onAction={(a) => actions.push(a)} onChange={(...c) => changes.push(c)} />);
    await say({ type: 'action', route: 'app', kind: 'navigate', action: 'open', args: { id: '7' } });
    await say({ type: 'action', route: 'set', input: 'quantity', value: 3 });
    expect(old).not.toHaveBeenCalled();
    expect(actions).toEqual([{ kind: 'navigate', action: 'open', args: { id: '7' } }]);
    expect(changes).toEqual([['quantity', 3]]);
  });
});

/** What a test needs of either version of the renderer, whose types differ and whose calls don't. */
const versions = [
  { version: '0.9', wire: 'v0.9', at: 'path', livery: livery09, a2ui: v09, sent: (m: any) => m },
  { version: '1.0', wire: '1.0', at: '@path', livery: livery1, a2ui: v1, sent: (m: any) => m.action },
] as any[];

describe.each(versions)('A2UI $version', ({ wire, at, livery, a2ui, sent }) => {
  const problems: string[] = [];
  const actions: any[] = [];

  /** One surface with one card, its quantity bound to the data model or not. */
  const show = async (quantity: unknown, appAction?: jest.Mock) => {
    problems.length = actions.length = 0;
    const session = await open();
    const catalog = await livery.liveryCatalog(session, {
      catalogId: 'https://example.com/c',
      theme: { primary: '#112233' },
      onProblem: (component: string, message: string) => problems.push(`${component}: ${message}`),
      onAppAction: appAction,
      fallback: () => <Text>plain</Text>,
    });
    const root = {
      id: 'root', component: 'ShopQuantity', name: { [at]: '/item/name' }, quantity,
      actions: { setQuantity: { event: { name: 'openItem', context: { id: { [at]: '/item/id' } } } } },
    };
    const engine = a2ui.createA2UIEngine({
      catalogs: [catalog],
      onAction: (a: unknown) => actions.push(a),
      onRendererMessage: (m: unknown) => actions.push(m),
      onError: (e: { message: string }) => problems.push(e.message),
    });
    engine.applyMessages(
      wire === 'v0.9'
        ? [
            { version: wire, createSurface: { surfaceId: 'chat', catalogId: 'https://example.com/c' } },
            { version: wire, updateDataModel: { surfaceId: 'chat', path: '/', value: { item: { id: 'i1', name: 'Oats', quantity: 2 } } } },
            { version: wire, updateComponents: { surfaceId: 'chat', components: [root] } },
          ]
        : [{ version: wire, createSurface: { surfaceId: 'chat', catalogId: 'https://example.com/c', dataModel: { item: { id: 'i1', name: 'Oats', quantity: 2 } }, components: [root] } }]
    );
    await render(<a2ui.A2UIRenderer engine={engine} />);
    return engine;
  };

  it('draws a component with its values resolved', async () => {
    await show({ [at]: '/item/quantity' });
    expect(problems).toEqual([]);
    expect(request()).toMatchObject({
      component: 'ShopQuantity', props: { name: 'Oats', quantity: 2 }, theme: { primary: '#112233' }, decisionId: 'a2ui:chat/root',
    });
  });

  it("sends the agent's event with its context read now", async () => {
    const engine = await show({ [at]: '/item/quantity' });
    await act(async () => engine.applyMessage({ version: wire, updateDataModel: { surfaceId: 'chat', path: '/item/id', value: 'i2' } }));
    const { event } = request().props.actions.setQuantity;
    await say({ type: 'action', route: 'agent', name: 'setQuantity', action: { event: { ...event, context: { ...event.context, row: '4' } } }, shadowed: [] });
    expect(actions.map(sent)).toMatchObject([{ name: 'openItem', surfaceId: 'chat', sourceComponentId: 'root', context: { id: 'i2', row: '4' } }]);
  });

  it('writes a changed value back to its path', async () => {
    await show({ [at]: '/item/quantity' });
    await say({ type: 'action', route: 'set', input: 'quantity', value: 3 });
    expect(request().props.quantity).toBe(3);
    expect(problems).toEqual([]);
  });

  it('tells the agent what it got wrong', async () => {
    await show(2);
    await say({ type: 'action', route: 'set', input: 'quantity', value: 3 });
    await say({ type: 'fallback', reason: 'invalid data: name: 99 chars', pending: false });
    expect(screen.getByText('plain')).toBeTruthy();
    expect(problems).toEqual([
      "ShopQuantity: ShopQuantity.quantity is not bound to a data-model path, so the card can't write it",
      'ShopQuantity: invalid data: name: 99 chars',
    ]);
  });

  it('gives the app the actions the agent left alone', async () => {
    const appAction = jest.fn();
    await show(2, appAction);
    await say({ type: 'action', route: 'app', kind: 'navigate', action: 'open', args: {} });
    expect(appAction).toHaveBeenCalledWith('navigate', 'open', {}, 'ShopQuantity');
  });
});
