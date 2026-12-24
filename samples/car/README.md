# Car controls

An experiment, not a published module: one contract's data (`contracts/controls.json`) on a car
screen, arranged by whichever file in `layouts/` is chosen. The app is `:samples-car`, on
[`livery-car`](../../livery-car); the format is in
[the cars page](../../site/pages/use-cases/cars.md).

```sh
./gradlew :samples-car:assembleDebug
android-simulator start --form-factor car samples/car/app/build/outputs/apk/debug/samples-car-debug.apk
```

- **Tap a control** to turn it on or off. The data is made up, and kept in memory.
- **Tap Layout** to move to the next file in `layouts/`.
- **To try an idea**, add a layout there and build again. No code changes.

Android Simulator 1.28.0 and older show section headings without their items
([fix](https://github.com/yschimke/android-simulator/pull/803)). It draws grid items as rows and
leaves icons out. Nobody has yet run this on Android Auto, its Desktop Head Unit or a car.
