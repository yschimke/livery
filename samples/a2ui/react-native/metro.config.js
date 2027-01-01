const { getDefaultConfig } = require('expo/metro-config');
const path = require('node:path');

const config = getDefaultConfig(__dirname);
const livery = path.resolve(__dirname, '../../../packages/react-native');
const modules = path.resolve(__dirname, 'node_modules');

// Only for this checkout: the agent's messages and the package are outside the app's folder, and the
// package's own development copies of React must not be bundled beside the app's.
config.watchFolders = [path.resolve(__dirname, '..'), livery];
config.resolver.nodeModulesPaths = [modules];
config.resolver.blockList = [new RegExp(`^${livery}/node_modules/`), new RegExp(`^${path.resolve(__dirname, '../web')}/`)];

module.exports = config;
