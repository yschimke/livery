// An Expo config plugin: what an Android app needs to build with Livery. `plugins:
// ['@yschimke/livery-react-native']` in the app's config applies it.
// The app's Expo, also where this package is linked from outside the app.
const { withAppBuildGradle, withGradleProperties } = require(require.resolve('expo/config-plugins', { paths: [__dirname, process.cwd()] }));

const MIN_SDK = 26;
const COMPILE_SDK = 'compileSdk { version = release(37) { minorApiLevel = 1 } }';

module.exports = (config) =>
  withAppBuildGradle(
    withGradleProperties(config, (c) => {
      // Android 8, unless the app already asks for more.
      const key = 'android.minSdkVersion';
      const at = c.modResults.find((p) => p.type === 'property' && p.key === key);
      if (!at) c.modResults.push({ type: 'property', key, value: String(MIN_SDK) });
      else if (Number(at.value) < MIN_SDK) at.value = String(MIN_SDK);
      return c;
    }),
    (c) => {
      // Android 17.1's SDK, which Compose 1.13 needs; an app's compileSdkVersion can't name a minor version.
      c.modResults.contents = c.modResults.contents.replace(/^ *compileSdk rootProject\.ext\.compileSdkVersion$/m, `    ${COMPILE_SDK}`);
      if (!c.modResults.contents.includes(COMPILE_SDK)) throw new Error('@yschimke/livery-react-native could not set compileSdk 37.1 in android/app/build.gradle');
      return c;
    }
  );
