// Livery templates as components of an A2UI surface, in React Native.
import { useEffect, useState, type ReactNode } from 'react';
import { ScrollView, StyleSheet, Text, View } from 'react-native';
import { LiverySession } from '@yschimke/livery-react-native';
import { liveryCatalog } from '@yschimke/livery-react-native/a2ui/v0_9';
import { A2UIChildListSchema, A2UIDynamicStringSchema, A2UIRenderer, createA2UIEngine, defineA2UIComponent, type A2UIEngine } from 'a2ui-react-native-renderer/v0_9';
import { z } from 'zod';
import messages from '../messages.json';

const CATALOG_ID = 'https://livery.coo.ee/samples/a2ui/catalog/v1';

// The basic components the agent uses: this renderer leaves them to the app.
const components = {
  Column: defineA2UIComponent({
    schema: z.object({ children: A2UIChildListSchema }),
    presenter: ({ props, renderChild }) => (
      <View style={styles.column}>{props.children.map((child): ReactNode => renderChild(child.id, child.basePath))}</View>
    ),
  }),
  Text: defineA2UIComponent({
    schema: z.object({ text: A2UIDynamicStringSchema }),
    presenter: ({ props }) => <Text style={styles.text}>{props.text}</Text>,
  }),
};

async function start(log: (line: string) => void): Promise<A2UIEngine> {
  // 1. A signed catalog: Confetti's conference cards. Nothing about them is in this app.
  const session = await LiverySession.open({
    catalog: 'https://raw.githubusercontent.com/joreilly/Confetti/livery-templates/catalogs/confetti/',
    keys: [{ keyId: 'confetti', publicKey: 'q4tqwcXBW1Gy9NXBvF1Bn0Rxh+DVQozKE4TXoDnXQXc=' }],
    imageHosts: ['raw.githubusercontent.com'],
  });

  // 2. The app's own components, plus one for each of the catalog's contracts.
  const catalog = await liveryCatalog(session, {
    catalogId: CATALOG_ID,
    components,
    colorScheme: 'light',
    onProblem: (component, message) => log(`problem in ${component}: ${message}`),
  });

  // 3. The agent. Here it is a script: its messages are a file, and it answers one event.
  const engine = createA2UIEngine({
    catalogs: [catalog],
    onError: (error) => log(`problem: ${error.message}`),
    onAction: (event) => {
      log(`${event.name} ${JSON.stringify(event.context)}`);
      if (event.name === 'toggleBookmark') {
        // Only the data changes: the card on screen keeps playing and takes the new value.
        const path = event.context.path as string;
        const value = !read(engine.getSurface('chat')?.dataModel, path);
        engine.applyMessage({ version: 'v0.9', updateDataModel: { surfaceId: 'chat', path, value } });
      }
    },
  });
  engine.applyMessages(messages);
  return engine;
}

export default function App() {
  const [engine, setEngine] = useState<A2UIEngine>();
  const [lines, setLines] = useState<string[]>([]);
  useEffect(() => {
    const log = (line: string) => setLines((before) => [...before, line]);
    start(log).then(setEngine, (error) => log(`problem: ${error}`));
  }, []);

  // 4. Draw the surface.
  return (
    <ScrollView style={styles.screen} contentContainerStyle={styles.content}>
      {engine ? <A2UIRenderer engine={engine} /> : <Text style={styles.text}>Loading the catalog…</Text>}
      <Text style={styles.title}>What the agent received</Text>
      <Text style={styles.events}>{lines.length > 0 ? lines.join('\n') : 'Tap a card.'}</Text>
    </ScrollView>
  );
}

/** The value at a JSON pointer. */
function read(data: unknown, path: string): unknown {
  return path.slice(1).split('/').reduce((at, key) => (at as Record<string, unknown> | undefined)?.[key], data);
}

const styles = StyleSheet.create({
  screen: { backgroundColor: '#fef7ff' },
  content: { padding: 16, paddingVertical: 64, maxWidth: 412 },
  column: { gap: 8 },
  text: { fontSize: 16, color: '#1d1b20' },
  title: { fontSize: 22, marginVertical: 16, color: '#1d1b20' },
  events: { fontFamily: 'monospace', fontSize: 12, color: '#1d1b20' },
});
