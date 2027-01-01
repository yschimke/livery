`components.json` is what `livery-embed` answers to `components` for the sample catalog's quantity
stepper. `LiveryEmbedTest` fails when it is out of date (`./gradlew :livery-embed:jvmTest
-Plivery.components.update=true` writes it), and the React Native and Flutter packages' tests read it.
