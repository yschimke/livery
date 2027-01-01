// Set LIVERY_LOCAL=1 to build with this checkout's livery-embed from ~/.m2 (README.md).
const local = process.env.LIVERY_LOCAL && { extraMavenRepos: [`${require('node:os').homedir()}/.m2/repository`] };

module.exports = {
  name: 'Livery in A2UI',
  slug: 'livery-a2ui-sample',
  userInterfaceStyle: 'light',
  android: { package: 'ee.schimke.livery.samples.a2ui.reactnative' },
  ios: { bundleIdentifier: 'ee.schimke.livery.samples.a2ui.reactnative' },
  plugins: [
    // What Android needs to build with Livery.
    '@yschimke/livery-react-native',
    ...(local ? [['expo-build-properties', { android: local }]] : []),
  ],
};
