// Livery templates as components of an A2UI surface, in Flutter.
import 'dart:convert';

import 'package:a2ui_core/a2ui_core.dart';
import 'package:a2ui_flutter/a2ui_flutter.dart';
import 'package:a2ui_flutter/v0_9/basic_catalog.dart';
import 'package:flutter/services.dart';
import 'package:livery_flutter/livery_flutter.dart';
import 'package:livery_flutter_a2ui/livery_flutter_a2ui.dart';
import 'package:material_ui/material_ui.dart';

const catalogId = 'https://livery.coo.ee/samples/a2ui/catalog/v1';

void main() => runApp(const SampleApp());

typedef Processor = MessageProcessor<ComponentImplementation>;

Future<Processor> start(void Function(String line) log) async {
  // 1. A signed catalog: Confetti's conference cards. Nothing about them is in this app.
  final session = await LiverySession.open(
    const LiveryConfig(
      catalog:
          'https://raw.githubusercontent.com/joreilly/Confetti/livery-templates/catalogs/confetti/',
      keys: [
        LiveryKey(keyId: 'confetti', publicKey: 'q4tqwcXBW1Gy9NXBvF1Bn0Rxh+DVQozKE4TXoDnXQXc='),
      ],
      imageHosts: ['raw.githubusercontent.com'],
    ),
  );

  // 2. A2UI's basic components, plus one for each of the catalog's contracts.
  final catalog = await liveryCatalog(
    session,
    base: basicCatalog(),
    catalogId: catalogId,
    options: LiveryA2uiOptions(
      brightness: Brightness.light,
      onProblem: (component, message) => log('problem in $component: $message'),
    ),
  );

  // 3. The agent. Here it is a script: its messages are a file, and it answers one event.
  final processor = Processor(catalogs: [catalog]);
  processor.model.onError.subscribe((error) => log('problem: ${error.message}'));
  processor.model.onAction.subscribe((event) {
    log('${event.name} ${jsonEncode(event.context)}');
    if (event.name != 'toggleBookmark') return;
    // Only the data changes: the card on screen keeps playing and takes the new value.
    final path = event.context['path']! as String;
    final bookmarked = processor.model.getSurface('chat')?.dataModel.get(path) == true;
    processor.processMessages([
      {
        'version': 'v0.9',
        'updateDataModel': {'surfaceId': 'chat', 'path': path, 'value': !bookmarked},
      },
    ]);
  });
  final messages = jsonDecode(await rootBundle.loadString('assets/messages.json')) as List;
  processor.processMessages(messages.cast());
  return processor;
}

class SampleApp extends StatefulWidget {
  const SampleApp({super.key});

  @override
  State<SampleApp> createState() => _SampleAppState();
}

class _SampleAppState extends State<SampleApp> {
  final List<String> _lines = [];
  Processor? _processor;

  void _log(String line) => setState(() => _lines.add(line));

  @override
  void initState() {
    super.initState();
    start(_log).then(
      (processor) => setState(() => _processor = processor),
      onError: (Object error) => _log('problem: $error'),
    );
  }

  @override
  Widget build(BuildContext context) {
    final surface = _processor?.model.getSurface('chat');
    return MaterialApp(
      title: 'Livery in A2UI',
      home: Scaffold(
        body: SafeArea(
          child: SingleChildScrollView(
            padding: const EdgeInsets.all(16),
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                // 4. Draw the surface.
                if (surface != null)
                  A2uiSurface(surface: surface)
                else
                  const Text('Loading the catalog…'),
                const SizedBox(height: 16),
                Text('What the agent received', style: Theme.of(context).textTheme.titleLarge),
                const SizedBox(height: 16),
                Text(
                  _lines.isEmpty ? 'Tap a card.' : _lines.join('\n'),
                  style: const TextStyle(fontFamily: 'monospace', fontSize: 12),
                ),
              ],
            ),
          ),
        ),
      ),
    );
  }
}
