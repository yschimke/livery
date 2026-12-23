// Livery templates as components of an A2UI surface, in A2UI's Lit renderer.
import '@a2ui/lit/v0_9';
import { MessageProcessor } from '@a2ui/web_core/v0_9';
import { LiverySession, liveryCatalog } from '@yschimke/livery-a2ui';

// 1. A signed catalog: Confetti's conference cards. Nothing about them is in this page.
const session = await LiverySession.open({
  catalog: 'https://raw.githubusercontent.com/joreilly/Confetti/livery-templates/catalogs/confetti/',
  keys: [{ keyId: 'confetti', publicKey: 'q4tqwcXBW1Gy9NXBvF1Bn0Rxh+DVQozKE4TXoDnXQXc=' }],
  imageHosts: ['raw.githubusercontent.com'],
});

// 2. A2UI's basic components, plus one for each of the catalog's contracts.
const { catalog } = await liveryCatalog(session, {
  catalogId: 'https://livery.coo.ee/samples/a2ui/catalog/v1',
  onProblem: (component, message) => log(`problem in ${component}: ${message}`),
});

// 3. The agent. Here it is a script: its messages are a file, and it answers one event.
const processor = new MessageProcessor([catalog], (event) => {
  log(`${event.name} ${JSON.stringify(event.context)}`);
  if (event.name === 'toggleBookmark') {
    // Only the data changes: the card on screen keeps playing and takes the new value.
    const { path } = event.context;
    const value = !surface().dataModel.get(path);
    processor.processMessages([{ version: 'v0.9', updateDataModel: { surfaceId: 'chat', path, value } }]);
  }
});
const surface = () => processor.model.getSurface('chat');
processor.processMessages(await (await fetch('./messages.json')).json());

// 4. Draw the surface.
const element = document.createElement('a2ui-surface');
element.surface = surface();
document.getElementById('surface').replaceChildren(element);

function log(line) {
  const events = document.getElementById('events');
  if (events.firstElementChild === null) events.textContent = '';
  events.append(Object.assign(document.createElement('div'), { textContent: line }));
}
