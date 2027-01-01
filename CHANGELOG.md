# Changelog

## [0.45.0](https://github.com/yschimke/livery/compare/v0.44.0...v0.45.0) (2027-01-01)


### Features

* Livery cards and A2UI components in React Native and Flutter ([#336](https://github.com/yschimke/livery/issues/336)) ([ee54dc6](https://github.com/yschimke/livery/commit/ee54dc60bed744d0012f82f89b94e8f7ee0156a8))
* **live:** templates that follow live data, on rc-players 5.1.0 ([#331](https://github.com/yschimke/livery/issues/331)) ([1ba7786](https://github.com/yschimke/livery/commit/1ba7786bc2768d2ee56fd0f0bf29ec8b7478ae6b))
* optional slots, where rules downloaded ahead say no, always or ask the server ([#334](https://github.com/yschimke/livery/issues/334)) ([8d98a0f](https://github.com/yschimke/livery/commit/8d98a0f111cb58d51a3f2451efb2d5288d779a10))


### Bug Fixes

* **catalog:** publish templates with a Skip whole, and refuse parts that can't be read ([#332](https://github.com/yschimke/livery/issues/332)) ([16b51f0](https://github.com/yschimke/livery/commit/16b51f073d6a818d55ce79e0d8bf00c4b31c3f90))
* **client:** check catalog signatures on Android before 17 ([#343](https://github.com/yschimke/livery/issues/343)) ([2a3b3ad](https://github.com/yschimke/livery/commit/2a3b3ad50aacf321c22f1680e1613269d8fcafe0))
* **deps:** update dependency react-native to v0.89.1 ([#341](https://github.com/yschimke/livery/issues/341)) ([25de229](https://github.com/yschimke/livery/commit/25de229920bf04bab6b8c7c1d965fe3c362ef766))
* **embed:** draw cards on Android 13 to 16, and build Flutter for the iPhone simulator ([#342](https://github.com/yschimke/livery/issues/342)) ([da1f4c3](https://github.com/yschimke/livery/commit/da1f4c36293bffec75f562332d7e9bbb119e3823))
* **render:** draw one template at a time ([#335](https://github.com/yschimke/livery/issues/335)) ([493815e](https://github.com/yschimke/livery/commit/493815e83722cce9dea16d86b1d1157b85430285))

## [0.44.0](https://github.com/yschimke/livery/compare/v0.43.0...v0.44.0) (2026-12-28)


### Features

* **a2ui:** draw Livery contracts in A2UI's SwiftUI renderer, with a sample app ([#307](https://github.com/yschimke/livery/issues/307)) ([713b18c](https://github.com/yschimke/livery/commit/713b18c07d64719ea938ec90be2701de1a380851))
* **car:** try car screens from a layout file ([#315](https://github.com/yschimke/livery/issues/315)) ([ea7e480](https://github.com/yschimke/livery/commit/ea7e480032c8b1e891db199862f300df8b9bfae2))
* **compose:** keep a picture no larger in memory than its template draws it ([#329](https://github.com/yschimke/livery/issues/329)) ([b9912d5](https://github.com/yschimke/livery/commit/b9912d565d6cc838ec6f60960f15479fdb051e6d))
* **review:** show what older apps draw, once each ([#317](https://github.com/yschimke/livery/issues/317)) ([881773f](https://github.com/yschimke/livery/commit/881773f1d5deec28dc97cb4228985d14315859ac))
* **web:** share one document between cards, photos included ([#320](https://github.com/yschimke/livery/issues/320)) ([d443ae8](https://github.com/yschimke/livery/commit/d443ae86bc51c748965edd329fb05a4508df06b8))


### Bug Fixes

* build the published libraries for Kotlin 2.2 ([#316](https://github.com/yschimke/livery/issues/316)) ([3b9124c](https://github.com/yschimke/livery/commit/3b9124c49e2b47dbb78e5f0f3b2b2a4d1db1bf6e))
* **client:** limit the fetched images an ImageResolver keeps in memory ([#328](https://github.com/yschimke/livery/issues/328)) ([98b5cc1](https://github.com/yschimke/livery/commit/98b5cc1a655d502ff74abbe03a49e16677aa314e))
* **deps:** update dependency androidx.core:core to v1.20.0 ([#308](https://github.com/yschimke/livery/issues/308)) ([7d24d55](https://github.com/yschimke/livery/commit/7d24d55b356efd929e562cb8dcfb93e9e76b2f40))
* **deps:** update rc-players to 4.21.2 ([#311](https://github.com/yschimke/livery/issues/311)) ([1412238](https://github.com/yschimke/livery/commit/1412238a6c18d3ea92d44cf3476ef719b9c38170))


### Performance Improvements

* **baseline-profile:** refresh Android baseline profiles ([#327](https://github.com/yschimke/livery/issues/327)) ([ed9e0a0](https://github.com/yschimke/livery/commit/ed9e0a05172ca608c8de52402961599b6063888c))
* **web:** draw a card once when it is shown ([#318](https://github.com/yschimke/livery/issues/318)) ([08927c6](https://github.com/yschimke/livery/commit/08927c61f7e461f0f63399805fc6898e5bfd6f99))

## [0.43.0](https://github.com/yschimke/livery/compare/v0.42.0...v0.43.0) (2026-12-23)


### Features

* **share:** share any card as a picture or a link ([#303](https://github.com/yschimke/livery/issues/303)) ([c1e6501](https://github.com/yschimke/livery/commit/c1e6501dbfdff6f7b5f35436ea6803dde9b75eeb))


### Bug Fixes

* **a2ui:** send resolved action values, draw JPEG photos and accept React 18 and 19 ([#302](https://github.com/yschimke/livery/issues/302)) ([3c2cb4d](https://github.com/yschimke/livery/commit/3c2cb4d6192d75878b770e798c1d099bdc2328e0))
* **web:** build the TypeScript player from rc-players' Maven artifact ([#304](https://github.com/yschimke/livery/issues/304)) ([ed7abbc](https://github.com/yschimke/livery/commit/ed7abbc4c71a69fa4cda28d7bcc74f96164c97c9))

## [0.42.0](https://github.com/yschimke/livery/compare/v0.41.0...v0.42.0) (2026-12-22)


### Features

* **review:** check Wear widgets in every watch container and at curved edges ([#295](https://github.com/yschimke/livery/issues/295)) ([74998d8](https://github.com/yschimke/livery/commit/74998d8a5d1db9294bfccd29fe3eca54b4d1f3ba))
* **review:** draw and check translations, and smoke test a widget on Wear emulators ([#299](https://github.com/yschimke/livery/issues/299)) ([eaf939b](https://github.com/yschimke/livery/commit/eaf939b5a8010bebf62a0ebf94f6e73e2cd6de1e))
* **review:** make check findings actionable, and optionally fail on new errors ([#297](https://github.com/yschimke/livery/issues/297)) ([ef4fe51](https://github.com/yschimke/livery/commit/ef4fe51a12751c33a88ac1b761af44630f5b3881))
* **wear:** ask to update the watch's renderer when it is too old for a widget ([#300](https://github.com/yschimke/livery/issues/300)) ([5d8f9da](https://github.com/yschimke/livery/commit/5d8f9da3a2d0ddeba7747f8a3a488024980a54b3))
* **wear:** capture a widget at the canvas its host draws, and check its first draw ([#298](https://github.com/yschimke/livery/issues/298)) ([bb70793](https://github.com/yschimke/livery/commit/bb70793b92718ad8b3762f10029b9ad3b948f4fa))

## [0.41.0](https://github.com/yschimke/livery/compare/v0.40.0...v0.41.0) (2026-12-21)


### Features

* explain catalog selection, review themes and enforce download budgets ([#292](https://github.com/yschimke/livery/issues/292)) ([e02afa1](https://github.com/yschimke/livery/commit/e02afa1f0f944f0c98b9274087acc26056d25cfe))
* **widgets:** render tappable snapshots on older launchers ([#294](https://github.com/yschimke/livery/issues/294)) ([3cf8b41](https://github.com/yschimke/livery/commit/3cf8b4164ba5ac9b7e5720143f03ebb29a4c5510))

## [0.40.0](https://github.com/yschimke/livery/compare/v0.39.0...v0.40.0) (2026-12-20)


### Features

* add LiveryMaterialTheme wrapper and LiveryThemeState to livery-compose-material3 ([#291](https://github.com/yschimke/livery/issues/291)) ([eeead37](https://github.com/yschimke/livery/commit/eeead3739633851e54d436cef6e4fece5625f270))
* seasonal Material 3 theme packs with shapes, typography, and font assets ([#290](https://github.com/yschimke/livery/issues/290)) ([349da7f](https://github.com/yschimke/livery/commit/349da7fe7a81b1bb28fd9d6ebf03a983aaad3b66))


### Bug Fixes

* normalize animated GIF frame canvas size and check placement arm experiment gates ([#288](https://github.com/yschimke/livery/issues/288)) ([6207edc](https://github.com/yschimke/livery/commit/6207edcb2361d5efc932b7aa635dc2ce215c34b4))

## [0.39.0](https://github.com/yschimke/livery/compare/v0.38.0...v0.39.0) (2026-12-20)


### Features

* **client:** add releaseMemory() to TemplateRepository ([#284](https://github.com/yschimke/livery/issues/284)) ([4e0c4ec](https://github.com/yschimke/livery/commit/4e0c4eca5010a85f20f1f2e3810ae868d4b8edad))
* variant-aware review diffs, seasonal variants, opt-out, and animated GIF previews ([#287](https://github.com/yschimke/livery/issues/287)) ([30f5859](https://github.com/yschimke/livery/commit/30f585970a143246cb4f02d37b16e1a90bf21948))


### Bug Fixes

* **deps:** update dependency ee.schimke.composeai:rc-players-bom to v4.18.1 ([#285](https://github.com/yschimke/livery/issues/285)) ([0c41856](https://github.com/yschimke/livery/commit/0c418567eb9e4d2102eb3e8c5a4b73aa5052dbd9))
* **security:** harden scoped trust keys, rollback checks, and key permissions ([#282](https://github.com/yschimke/livery/issues/282)) ([99f8292](https://github.com/yschimke/livery/commit/99f8292ed19c2447e38fbbad4c1bc6bccc114eee))


### Performance Improvements

* **baseline-profile:** refresh Android baseline profiles ([#286](https://github.com/yschimke/livery/issues/286)) ([c83af26](https://github.com/yschimke/livery/commit/c83af2620287836efc2218529dd372e3fedad7d2))
* **baseline-profile:** refresh profiles and schedule weekly updates ([#281](https://github.com/yschimke/livery/issues/281)) ([4098935](https://github.com/yschimke/livery/commit/40989351c8fe7c4764d102c34d31ed79c32e7304))

## [0.38.0](https://github.com/yschimke/livery/compare/v0.37.0...v0.38.0) (2026-12-19)


### Features

* **compose:** write a template's crash-guard marker when it is warmed ([#278](https://github.com/yschimke/livery/issues/278)) ([b593c83](https://github.com/yschimke/livery/commit/b593c83a861794ae645cc81aa8b72aede6a7d21e))

## [0.37.0](https://github.com/yschimke/livery/compare/v0.36.0...v0.37.0) (2026-12-19)


### Features

* **compose:** choose what a card does when its player stops drawing it ([#276](https://github.com/yschimke/livery/issues/276)) ([2703744](https://github.com/yschimke/livery/commit/2703744af277d5bf059779a5f7629fd39de72850))
* **compose:** quarantine a template that crashed the app as it drew ([#275](https://github.com/yschimke/livery/issues/275)) ([e16d63a](https://github.com/yschimke/livery/commit/e16d63aca7eac7468fec17e630b9e4b683c9b6cd))
* **contracts:** an input with a default doesn't raise a template's requiresMinor ([#270](https://github.com/yschimke/livery/issues/270)) ([9073d17](https://github.com/yschimke/livery/commit/9073d17e6002d5b2a7a46eeda276e780e40e1f95))


### Bug Fixes

* **deps:** update dependency androidx.activity:activity-compose to v1.13.1 ([#272](https://github.com/yschimke/livery/issues/272)) ([e95df7d](https://github.com/yschimke/livery/commit/e95df7d99e4d433c9335c1c6607bae5e7c4b9f45))
* **deps:** update dependency ee.schimke.composeai:remotecompose-json to v2.113.3 ([#277](https://github.com/yschimke/livery/issues/277)) ([76cf61e](https://github.com/yschimke/livery/commit/76cf61e4d6bd9b339313941f3c36224a4047a3b9))

## [0.36.0](https://github.com/yschimke/livery/compare/v0.35.0...v0.36.0) (2026-12-18)


### Features

* **review:** draw a design with the examples it names, and always the long one ([#268](https://github.com/yschimke/livery/issues/268)) ([e6679dd](https://github.com/yschimke/livery/commit/e6679ddd6a2f86719537d3f5ce735c35addd8611))

## [0.35.0](https://github.com/yschimke/livery/compare/v0.34.0...v0.35.0) (2026-12-18)


### Bug Fixes

* **render:** draw templates that grow to fit as tall as their content ([#266](https://github.com/yschimke/livery/issues/266)) ([0d574db](https://github.com/yschimke/livery/commit/0d574db3eb1cd79b5ddad18c7e6998c65866b994))

## [0.34.0](https://github.com/yschimke/livery/compare/v0.33.0...v0.34.0) (2026-12-17)


### Features

* **review:** optional template checks, starting with text-fit ([#254](https://github.com/yschimke/livery/issues/254)) ([4885500](https://github.com/yschimke/livery/commit/48855007376f107a23f1a260a1f1ec1739aefbe9))
* **review:** publish a channel only when the catalog changes, with one try-link comment ([#253](https://github.com/yschimke/livery/issues/253)) ([faa6b0d](https://github.com/yschimke/livery/commit/faa6b0d6038363f9d444a1df36cb188261616232))
* **review:** publish a pull request's catalog for apps to try ([#251](https://github.com/yschimke/livery/issues/251)) ([bd684eb](https://github.com/yschimke/livery/commit/bd684eb177e9dc8a0ce81210f91edb632ff63e32))


### Bug Fixes

* **deps:** update AndroidX Remote Compose to 1.0.0-alpha26 and Glance Wear to 1.0.0-alpha25 ([#264](https://github.com/yschimke/livery/issues/264)) ([c8f3b24](https://github.com/yschimke/livery/commit/c8f3b24c048f070db575bec3b2379353dce8d71a))
* **deps:** update androidx to v1.0.0-alpha25 ([#256](https://github.com/yschimke/livery/issues/256)) ([318d639](https://github.com/yschimke/livery/commit/318d6390ccbf7f36e135e0477f747f436375973c))
* **deps:** update angular monorepo to v21.2.28 ([#258](https://github.com/yschimke/livery/issues/258)) ([8153f3a](https://github.com/yschimke/livery/commit/8153f3a28e0a336697780fdf454ff52c0c9cbb65))
* **deps:** update dependency ee.schimke.composeai:rc-players-bom to v4.13.3 ([#259](https://github.com/yschimke/livery/issues/259)) ([bd5e776](https://github.com/yschimke/livery/commit/bd5e776f94eaf39909e4c075e1849d193ce71963))
* **deps:** update dependency ee.schimke.composeai:remotecompose-json to v2.111.0 ([#261](https://github.com/yschimke/livery/issues/261)) ([cd44a4a](https://github.com/yschimke/livery/commit/cd44a4acf0324cdc00906836d2462492814bb44c))
* **deps:** update dependency io.sentry:sentry-compose-android to v8.69.0 ([#263](https://github.com/yschimke/livery/issues/263)) ([575bbce](https://github.com/yschimke/livery/commit/575bbce71b11f0c7f97d180bdc2cef3b88cfa2f7))
* **deps:** update ktor to v3.6.3 ([#260](https://github.com/yschimke/livery/issues/260)) ([e727f81](https://github.com/yschimke/livery/commit/e727f819b70a108eace44b53761e6ed1c2dfe172))
* **deps:** update sentry ([#262](https://github.com/yschimke/livery/issues/262)) ([01aa853](https://github.com/yschimke/livery/commit/01aa853a93d282b4a282e66c03ce63dec7520e2c))

## [0.33.0](https://github.com/yschimke/livery/compare/v0.32.0...v0.33.0) (2026-12-14)


### Bug Fixes

* **deps:** update rc-players to 4.13.2, so a template's texts reach accessibility services ([#249](https://github.com/yschimke/livery/issues/249)) ([eb89339](https://github.com/yschimke/livery/commit/eb89339a96d6a73e12b1d316118d43846a5d994f))

## [0.32.0](https://github.com/yschimke/livery/compare/v0.31.0...v0.32.0) (2026-12-13)


### Bug Fixes

* **instantiate:** write a Wear widget's layout spacing as a literal for the watch ([#247](https://github.com/yschimke/livery/issues/247)) ([b6d1d78](https://github.com/yschimke/livery/commit/b6d1d78132293ec0c85c4c45de38f14dd9a54099))

## [0.31.0](https://github.com/yschimke/livery/compare/v0.30.0...v0.31.0) (2026-12-13)


### Features

* **client:** a development delay for background work, to make waits visible ([#241](https://github.com/yschimke/livery/issues/241)) ([0f90b38](https://github.com/yschimke/livery/commit/0f90b38722fbe978bfa3a12db18f3e2faa98026f))
* **client:** plan most-specific-first slots and experiment arms from memory ([#240](https://github.com/yschimke/livery/issues/240)) ([0347194](https://github.com/yschimke/livery/commit/0347194f65b14d04b5dfee7fb58c1b7b9a861a79))
* **client:** prepare every tagged design, so an item's own draws on its first frame ([#244](https://github.com/yschimke/livery/issues/244)) ([963f8eb](https://github.com/yschimke/livery/commit/963f8eb77f38bfb56b9752209dc27d8f9ca1a6a9))
* **compose:** warm a whole catalog, for a splash screen to wait on ([#245](https://github.com/yschimke/livery/issues/245)) ([b68b764](https://github.com/yschimke/livery/commit/b68b764bd1b213534d059f03f7562040f37f1d14))


### Bug Fixes

* **compose:** skip the development delay for an already-prepared template ([#243](https://github.com/yschimke/livery/issues/243)) ([9d922af](https://github.com/yschimke/livery/commit/9d922af22615098928f3e632ea601fde5ff2b479))

## [0.30.0](https://github.com/yschimke/livery/compare/v0.29.0...v0.30.0) (2026-12-11)


### Features

* add a published development key ([#232](https://github.com/yschimke/livery/issues/232)) ([ed924b2](https://github.com/yschimke/livery/commit/ed924b24b6ed5a885c2fedea29f084be617f70ff))
* projections, CEL that draws data an app was released without ([#237](https://github.com/yschimke/livery/issues/237)) ([4de114c](https://github.com/yschimke/livery/commit/4de114ca0fb804f91b8ded7aa0eccf90b7260931))
* **review:** skip the pull request comment when the catalog is unchanged ([#236](https://github.com/yschimke/livery/issues/236)) ([bb47623](https://github.com/yschimke/livery/commit/bb47623eca4e50c8ba18655fa0dd9bbdd1ca4799))


### Bug Fixes

* **deps:** update dependency com.datadoghq:dd-sdk-android-rum to v3.17.0 ([#227](https://github.com/yschimke/livery/issues/227)) ([dfcf1d7](https://github.com/yschimke/livery/commit/dfcf1d7d424143bad983bb03adfc5e16fb37ac20))
* **deps:** update dependency com.google.firebase:firebase-bom to v35.3.0 ([#233](https://github.com/yschimke/livery/issues/233)) ([fbcc52d](https://github.com/yschimke/livery/commit/fbcc52df12ff56cba72b8a0c1386ff7f2e3fc5f4))
* **deps:** update dependency ee.schimke.composeai:remotecompose-json to v2.109.2 ([#230](https://github.com/yschimke/livery/issues/230)) ([2b260b7](https://github.com/yschimke/livery/commit/2b260b72152159bfaec9cda70166e82521ed941d))

## [0.29.0](https://github.com/yschimke/livery/compare/v0.28.0...v0.29.0) (2026-12-07)


### Bug Fixes

* **deps:** update androidx ([#214](https://github.com/yschimke/livery/issues/214)) ([81dec84](https://github.com/yschimke/livery/commit/81dec84ad678a8e57bd275c8eb9bf0cef209ddb3))
* **deps:** update androidx-compose-remote to v1.0.0-alpha25 ([#215](https://github.com/yschimke/livery/issues/215)) ([860109a](https://github.com/yschimke/livery/commit/860109a10bf1af97ce5cc256d12a059576cf4f8c))
* **deps:** update angular monorepo to v21.2.27 ([#216](https://github.com/yschimke/livery/issues/216)) ([a080142](https://github.com/yschimke/livery/commit/a080142c720adff0a5da00cb2867f5f136864d3e))
* **deps:** update dependency ee.schimke.composeai:remotecompose-json to v2.109.0 ([#222](https://github.com/yschimke/livery/issues/222)) ([b381ae2](https://github.com/yschimke/livery/commit/b381ae27959832301830f78ccebf32386f778402))
* **deps:** update dependency ee.schimke.composeai:remotecompose-json to v2.109.1 ([#225](https://github.com/yschimke/livery/issues/225)) ([e04b2d9](https://github.com/yschimke/livery/commit/e04b2d9cccb7cc5b7725516497ad98842b701ba0))
* **deps:** update dependency org.jetbrains.compose.material3:material3 to v1.13.0 ([#218](https://github.com/yschimke/livery/issues/218)) ([36c4a68](https://github.com/yschimke/livery/commit/36c4a68b22b87399cdf3100499f4a01613fc98e9))
* **deps:** update dependency org.jetbrains.compose.ui:ui-test to v1.13.0 ([#212](https://github.com/yschimke/livery/issues/212)) ([da0126b](https://github.com/yschimke/livery/commit/da0126b57a15df9a1ec3516749b3c98c0db88554))
* **deps:** update rc-players to 4.7.0 ([#226](https://github.com/yschimke/livery/issues/226)) ([6e59d36](https://github.com/yschimke/livery/commit/6e59d36deb00d4d2003556780bf151bf89182325))
* **deps:** update sentry to v8.67.0 ([#220](https://github.com/yschimke/livery/issues/220)) ([8aba33f](https://github.com/yschimke/livery/commit/8aba33fe8317f9fb384fa267eab385a62efb7344))

## [0.28.0](https://github.com/yschimke/livery/compare/v0.27.0...v0.28.0) (2026-12-01)


### Bug Fixes

* **deps:** update dependency ee.schimke.composeai:remotecompose-json to v2.105.0 ([#205](https://github.com/yschimke/livery/issues/205)) ([6e3e9bd](https://github.com/yschimke/livery/commit/6e3e9bd4f8c4b508229301c160f732e9dba6cca3))

## [0.27.0](https://github.com/yschimke/livery/compare/v0.26.0...v0.27.0) (2026-11-28)


### Features

* **swift:** add LiveryRcNativePlayer, LiveryHost, Bundle support and LiveryCapture ([#199](https://github.com/yschimke/livery/issues/199)) ([da891b8](https://github.com/yschimke/livery/commit/da891b855505cd6b3e07f18b72688b35116daa91))
* **swift:** add pure-Swift bundled catalog builder and LiveryCatalogPlugin ([#200](https://github.com/yschimke/livery/issues/200)) ([a0ee3f5](https://github.com/yschimke/livery/commit/a0ee3f575b02318863a67e353fa4514cfd43fe86))
* **swift:** default LiveryRcNativePlayer to wrapContent sizing and Apple font compat ([#204](https://github.com/yschimke/livery/issues/204)) ([0a36a35](https://github.com/yschimke/livery/commit/0a36a358e219527dd90ff1eb2b495f1c541f7c8d))


### Bug Fixes

* **deps:** update agp to v9.5.3 ([#195](https://github.com/yschimke/livery/issues/195)) ([517f20b](https://github.com/yschimke/livery/commit/517f20b3cb344eb76e7a5d393759e8c933107631))
* **deps:** update dependency com.amplitude:analytics-android to v1.37.2 ([#192](https://github.com/yschimke/livery/issues/192)) ([58fca2e](https://github.com/yschimke/livery/commit/58fca2e9819f5a1408fc3a1352cbc91dab0062bf))
* **deps:** update dependency ee.schimke.composeai:remotecompose-json to v2.104.0 ([#189](https://github.com/yschimke/livery/issues/189)) ([dcdeccd](https://github.com/yschimke/livery/commit/dcdeccd8d3c0c4f579ba8a726ee3384bbca0e149))
* **deps:** update dependency org.robolectric:robolectric to v4.18.1 ([#193](https://github.com/yschimke/livery/issues/193)) ([55b8c0f](https://github.com/yschimke/livery/commit/55b8c0f5f07ecaa974419e5fc0f3e60e0b499052))
* **deps:** update ktor to v3.6.2 ([#196](https://github.com/yschimke/livery/issues/196)) ([a285d53](https://github.com/yschimke/livery/commit/a285d530f51e47987cde9e7d8d619c5de796f2f9))
* **deps:** update sentry to v8.66.0 ([#197](https://github.com/yschimke/livery/issues/197)) ([5e9a087](https://github.com/yschimke/livery/commit/5e9a0876c059ae0c17fff8885af06e6affebeb4d))
* **swift:** default androidCompatibility to .disabled and fix applyTask retry race ([#202](https://github.com/yschimke/livery/issues/202)) ([098357f](https://github.com/yschimke/livery/commit/098357f2cb22ac9086015ced9f101434ff4fbda9))
* **swift:** retry deferred initial values, add sizeThatFits and themeBindings ([#201](https://github.com/yschimke/livery/issues/201)) ([53172a5](https://github.com/yschimke/livery/commit/53172a53263c8183d36540c44505a5f64ba6d1a4))
* **swift:** track loadGeneration when clearing active applyTask ([#203](https://github.com/yschimke/livery/issues/203)) ([853c499](https://github.com/yschimke/livery/commit/853c4993f4ab3c5f99abaf5c5fc790f85139735b))

## [0.26.0](https://github.com/yschimke/livery/compare/v0.25.0...v0.26.0) (2026-11-24)


### Features

* add standalone livery-host module ([#186](https://github.com/yschimke/livery/issues/186)) ([b327e27](https://github.com/yschimke/livery/commit/b327e2751108e8bcad36052beb7d2465b288e5f9))


### Bug Fixes

* **deps:** update dependency ee.schimke.composeai:rc-players-bom to v3.12.1 ([#177](https://github.com/yschimke/livery/issues/177)) ([5ccb401](https://github.com/yschimke/livery/commit/5ccb4016696cb22fa22d936f521f451702379a3c))
* **deps:** update sentry to v8.65.1 ([#178](https://github.com/yschimke/livery/issues/178)) ([f2c530a](https://github.com/yschimke/livery/commit/f2c530a250831ce471505509283832e4a6994c03))

## [0.25.0](https://github.com/yschimke/livery/compare/v0.24.0...v0.25.0) (2026-11-23)


### Bug Fixes

* **catalog:** make defaultAnimations optional with a default on BuildLiveryCatalog ([#175](https://github.com/yschimke/livery/issues/175)) ([6e1c72a](https://github.com/yschimke/livery/commit/6e1c72a2531bf778c1edf3d52a735bfa9ebb48a1))
* **catalog:** make defaultAnimations optional with a default on BuildLiveryCatalog ([#175](https://github.com/yschimke/livery/issues/175)) ([b1cb2fe](https://github.com/yschimke/livery/commit/b1cb2fefe21c36488b52171e1046d8e9508e9be4))

## [0.24.0](https://github.com/yschimke/livery/compare/v0.23.0...v0.24.0) (2026-11-22)


### Features

* **sessions:** a session kind's tools can return images ([#172](https://github.com/yschimke/livery/issues/172)) ([1d71060](https://github.com/yschimke/livery/commit/1d7106063ffc604e4bb6345652c89df07d1653d5))

## [0.23.0](https://github.com/yschimke/livery/compare/v0.22.0...v0.23.0) (2026-11-22)


### Features

* **selection:** design audiences, chosen by the facts of what a slot draws ([#165](https://github.com/yschimke/livery/issues/165)) ([e67c495](https://github.com/yschimke/livery/commit/e67c495591eb607eb4e60adc4d451726e12c4968))


### Bug Fixes

* **deps:** pin dependencies ([#140](https://github.com/yschimke/livery/issues/140)) ([17b432a](https://github.com/yschimke/livery/commit/17b432aea9eb5983d6cf23a9b117adb924cfbac7))
* **deps:** update agp to v9.5.2 ([#141](https://github.com/yschimke/livery/issues/141)) ([001a531](https://github.com/yschimke/livery/commit/001a5318f613e77984b56678a17da09f509d7af2))
* **deps:** update androidx ([#149](https://github.com/yschimke/livery/issues/149)) ([9619e3a](https://github.com/yschimke/livery/commit/9619e3a4bb5588223acddbaea5124339a166ff9c))
* **deps:** update androidx-compose ([#142](https://github.com/yschimke/livery/issues/142)) ([96455fb](https://github.com/yschimke/livery/commit/96455fbf8351858f26cecdb2fe812319415bf40f))
* **deps:** update dependency @js-joda/core to v6 ([#160](https://github.com/yschimke/livery/issues/160)) ([10b5809](https://github.com/yschimke/livery/commit/10b58095794187148fac76a2f5c52d94d6c0740e))
* **deps:** update dependency com.amplitude:analytics-android to v1.37.1 ([#150](https://github.com/yschimke/livery/issues/150)) ([4872995](https://github.com/yschimke/livery/commit/487299593d2fe50f135b21305013b76f9059e51f))
* **deps:** update dependency com.datadoghq:dd-sdk-android-rum to v3.16.0 ([#151](https://github.com/yschimke/livery/issues/151)) ([279a465](https://github.com/yschimke/livery/commit/279a4658d8fc0547627137de6a243e035e2e3d30))
* **deps:** update dependency com.google.firebase:firebase-bom to v35.2.0 ([#152](https://github.com/yschimke/livery/issues/152)) ([0bee1f0](https://github.com/yschimke/livery/commit/0bee1f05de97a3b59d95d1344ca75efe21d1a6c6))
* **deps:** update dependency ee.schimke.composeai:remotecompose-json to v2.103.0 ([#153](https://github.com/yschimke/livery/issues/153)) ([9db6af0](https://github.com/yschimke/livery/commit/9db6af0fd8292670f7cd3c105624dae1a2ef27a4))
* **deps:** update dependency org.jetbrains.kotlinx:kotlinx-serialization-json to v1.13.0 ([#154](https://github.com/yschimke/livery/issues/154)) ([c2f18a7](https://github.com/yschimke/livery/commit/c2f18a78e0ad45bfff493315a9d8a998b3c98fbc))
* **deps:** update sentry to v8.65.0 ([#155](https://github.com/yschimke/livery/issues/155)) ([1ee3426](https://github.com/yschimke/livery/commit/1ee342658a880d1db71fc626de618998849e4875))

## [0.22.0](https://github.com/yschimke/livery/compare/v0.21.0...v0.22.0) (2026-11-21)


### Features

* **sessions:** a kind's submit gets the draft's summary too ([#136](https://github.com/yschimke/livery/issues/136)) ([9981629](https://github.com/yschimke/livery/commit/9981629d39d1696224744f4bcb7165b151c078f8))
* **sessions:** livery-sessions-server, agent sessions over HTTP with app-registered kinds ([#133](https://github.com/yschimke/livery/issues/133)) ([8ffbbde](https://github.com/yschimke/livery/commit/8ffbbde253a3dd516eae062516d6b9102784e583))
* **sessions:** the template kind, agents drafting Livery templates held to the unsigned-document gate ([#135](https://github.com/yschimke/livery/issues/135)) ([5eb21d7](https://github.com/yschimke/livery/commit/5eb21d71df8f25fa89db6f921e8005ae30f72fd3))

## [0.21.0](https://github.com/yschimke/livery/compare/v0.20.0...v0.21.0) (2026-11-21)


### Features

* **kobento:** import Kobento documents as templates, checked for the target's player ([#128](https://github.com/yschimke/livery/issues/128)) ([e000e3f](https://github.com/yschimke/livery/commit/e000e3f7c7bfa3596982e07e340bd30a7c1bced7))
* **kobento:** publish livery-kobento as a library ([#130](https://github.com/yschimke/livery/issues/130)) ([9f02279](https://github.com/yschimke/livery/commit/9f02279c2e7aa69f45ad2107dec1436b7cfe64ec))

## [0.20.0](https://github.com/yschimke/livery/compare/v0.19.0...v0.20.0) (2026-11-16)


### ⚠ BREAKING CHANGES

* **compose:** remove LiveryHost.deferLayoutAnimations ([#123](https://github.com/yschimke/livery/issues/123))

### Features

* **compose:** a slot draws new data from memory in the frame it arrives in ([#126](https://github.com/yschimke/livery/issues/126)) ([eb5d6b1](https://github.com/yschimke/livery/commit/eb5d6b19723add14315c462b02eed57ed6ddaedf))
* **compose:** remove LiveryHost.deferLayoutAnimations ([#123](https://github.com/yschimke/livery/issues/123)) ([18d417e](https://github.com/yschimke/livery/commit/18d417ed7d593429d10d9d776a78d0aec16d1e86))

## [0.19.0](https://github.com/yschimke/livery/compare/v0.18.0...v0.19.0) (2026-11-16)


### Features

* **capture:** typed contract authoring: lists, images, handles in LiveryValues, capture fonts ([#117](https://github.com/yschimke/livery/issues/117)) ([f8d8505](https://github.com/yschimke/livery/commit/f8d850549ee0f38dfb19407dc09e2a3a7e69800d))
* **catalog:** CatalogSource writes a tree's generated part; livery build checks theme packs ([#118](https://github.com/yschimke/livery/issues/118)) ([280d5aa](https://github.com/yschimke/livery/commit/280d5aaed47e14cfeb3eff140068a7a945f8bced))
* **compose:** LiverySlot(item, data): new data keeps the card, another item starts fresh ([#122](https://github.com/yschimke/livery/issues/122)) ([1327f93](https://github.com/yschimke/livery/commit/1327f932a5b93df26ae720d28440163dceb6e684))
* **gradle:** several catalogs in one module, each built, bundled and previewed on its own ([#119](https://github.com/yschimke/livery/issues/119)) ([78d678e](https://github.com/yschimke/livery/commit/78d678e758d9ab5a169ed29dbb6eb86dcceaf2d2))
* **render:** catalog previews draw Wear widgets in each host's container, and take the caller's own modes ([#116](https://github.com/yschimke/livery/issues/116)) ([c7cef03](https://github.com/yschimke/livery/commit/c7cef034d5ffbb6cdb8e0a73cdd9f533651a0bcd))


### Bug Fixes

* **capture:** a dynamic action argument is always sent as a JSON object ([#120](https://github.com/yschimke/livery/issues/120)) ([c7a0159](https://github.com/yschimke/livery/commit/c7a0159f91a59f4fbd5e6b545999eabf170a0c36))

## [0.18.0](https://github.com/yschimke/livery/compare/v0.17.0...v0.18.0) (2026-11-16)


### Performance Improvements

* **compose:** a card's new values reach its player as it composes ([#112](https://github.com/yschimke/livery/issues/112)) ([0c7eddc](https://github.com/yschimke/livery/commit/0c7eddc8414d498a367642c4a13613c2b2c3f935))
* **compose:** layout animations are no longer deferred by default ([#114](https://github.com/yschimke/livery/issues/114)) ([736da29](https://github.com/yschimke/livery/commit/736da29af87a07f0b774be6a4aa0a0172e0e37b6))

## [0.17.0](https://github.com/yschimke/livery/compare/v0.16.0...v0.17.0) (2026-11-15)


### Bug Fixes

* **deps:** rc-players 3.6.0, the release the benchmark page measured ([#109](https://github.com/yschimke/livery/issues/109)) ([6b6efba](https://github.com/yschimke/livery/commit/6b6efbac5d80453a7df6f3babf99b9e6a4857d49))

## [0.16.0](https://github.com/yschimke/livery/compare/v0.15.0...v0.16.0) (2026-11-15)


### Features

* **catalog-review:** compare a generated catalog with its base, and name each review ([#103](https://github.com/yschimke/livery/issues/103)) ([9db0831](https://github.com/yschimke/livery/commit/9db083184527401f4640214df8fc3d0ecacd74bb))
* **catalog:** templates animate only what their author asked for, unless a catalog says otherwise ([#102](https://github.com/yschimke/livery/issues/102)) ([dfc60da](https://github.com/yschimke/livery/commit/dfc60da5e7285da8bb839d90a2e1ebce45d6c94a))
* **compose-material3:** ColorScheme.withLiveryTheme, the inverse of toLiveryTheme ([#99](https://github.com/yschimke/livery/issues/99)) ([625e22e](https://github.com/yschimke/livery/commit/625e22e91524e6a2492f7d75081415594c560ac8))


### Bug Fixes

* **compose:** a data update no longer recomposes the whole player from its slot ([#101](https://github.com/yschimke/livery/issues/101)) ([7352d3f](https://github.com/yschimke/livery/commit/7352d3fe000971a258e5ee895c58ccce9a7e1204))
* **publish:** livery build honours SOURCE_DATE_EPOCH, and a check that captures are reproducible ([#104](https://github.com/yschimke/livery/issues/104)) ([88113a2](https://github.com/yschimke/livery/commit/88113a28fdfd5e84f171991017ca8aeb31e76125))
* **review:** a target no preview can draw is reported, not thrown ([#106](https://github.com/yschimke/livery/issues/106)) ([be4a34d](https://github.com/yschimke/livery/commit/be4a34da97ccaea537c9a21974321a418a3ef4b8))

## [0.15.0](https://github.com/yschimke/livery/compare/v0.14.0...v0.15.0) (2026-11-15)


### Features

* **compose:** a LiveryPlayer seam, and the AndroidX embedded and View players, benchmarked ([#94](https://github.com/yschimke/livery/issues/94)) ([bd31614](https://github.com/yschimke/livery/commit/bd316143bad9c3500ab8a063c46e663bcfdaaa2a))
* **compose:** LiveryPrepareAhead for lazy and paged feeds, with an androidx Paging demo ([#95](https://github.com/yschimke/livery/issues/95)) ([5d06872](https://github.com/yschimke/livery/commit/5d068723819a28351924a881f589eec342f52b99))


### Bug Fixes

* **compose:** a slot with new data keeps its card until the new answer is ready ([#96](https://github.com/yschimke/livery/issues/96)) ([f66bb82](https://github.com/yschimke/livery/commit/f66bb82af6e3ecbef1c83f954bda9066e122a9fa))


### Performance Improvements

* **compose:** start up off the main thread, and read the bundled catalog when first used ([#91](https://github.com/yschimke/livery/issues/91)) ([3269754](https://github.com/yschimke/livery/commit/32697542b9988b0b684aa0196560dc0579d5ce87))

## [0.14.0](https://github.com/yschimke/livery/compare/v0.13.0...v0.14.0) (2026-11-14)


### ⚠ BREAKING CHANGES

* **client:** okio ByteString for template, blob, asset and image bytes ([#88](https://github.com/yschimke/livery/issues/88))

### Features

* **client:** okio ByteString for template, blob, asset and image bytes ([#88](https://github.com/yschimke/livery/issues/88)) ([c6d027a](https://github.com/yschimke/livery/commit/c6d027a258cdf324e9319fa510f9b23a1947620f))


### Bug Fixes

* **deps:** rc-players 3.5.1 ([#90](https://github.com/yschimke/livery/issues/90)) ([bfd6b50](https://github.com/yschimke/livery/commit/bfd6b50b9607c5c72c183e81068375522a56458e))

## [0.13.0](https://github.com/yschimke/livery/compare/v0.12.0...v0.13.0) (2026-11-14)


### Features

* **client:** trace sections for Livery's phases, and where its cold start goes ([#84](https://github.com/yschimke/livery/issues/84)) ([6d204fc](https://github.com/yschimke/livery/commit/6d204fc3c631fc2459b5486bbdfc7ac0c1813c04))
* **compose:** a first-frame budget and placeholders, so a first frame is never blank ([#81](https://github.com/yschimke/livery/issues/81)) ([f578aa3](https://github.com/yschimke/livery/commit/f578aa3e07dc48c0b7afa8bba16339e7a582430c))


### Bug Fixes

* **deps:** rc-players 3.5.0 ([#87](https://github.com/yschimke/livery/issues/87)) ([89f9973](https://github.com/yschimke/livery/commit/89f99733bf72943ee2213d1f323eaecac7b37297))


### Performance Improvements

* **client:** keep a template's bytes in memory so a slot does not replan to a different answer ([#86](https://github.com/yschimke/livery/issues/86)) ([d568d1a](https://github.com/yschimke/livery/commit/d568d1a557548bf3044574a800ac6412db3ef28d))

## [0.12.0](https://github.com/yschimke/livery/compare/v0.11.0...v0.12.0) (2026-11-14)


### Features

* **benchmark:** full-screen document lanes and a benchmark plan ([#72](https://github.com/yschimke/livery/issues/72)) ([ad65179](https://github.com/yschimke/livery/commit/ad6517940db755fd373afcea7e933932220295dc))
* **compose:** defer layout animations and flatten plain components by default (rc-players 3.3.0) ([#71](https://github.com/yschimke/livery/issues/71)) ([3f8aaa0](https://github.com/yschimke/livery/commit/3f8aaa0584fd23cb325e9c6ab0e2543d703095c6))
* **compose:** prepare templates off the main thread through the player's background strategy ([#70](https://github.com/yschimke/livery/issues/70)) ([b33866f](https://github.com/yschimke/livery/commit/b33866f66615ec4448f65b367cb8c8380c67bfd5))
* make the pull request comment a ten-second read ([#67](https://github.com/yschimke/livery/issues/67)) ([8da7a63](https://github.com/yschimke/livery/commit/8da7a63bbbcb807c2d81b29d96de6db81202c091))
* **site:** publish the docs to livery.coo.ee, redirect GitHub Pages there ([#75](https://github.com/yschimke/livery/issues/75)) ([d579bc2](https://github.com/yschimke/livery/commit/d579bc2dda54f836710fa3d4f56b96d62ba794ed))


### Bug Fixes

* **release:** publish the release once Maven and the CLIs are out, without waiting on npm ([#69](https://github.com/yschimke/livery/issues/69)) ([70df6a2](https://github.com/yschimke/livery/commit/70df6a2b43f1e3ddb04dd8217ce60402ca54e23d))

## [0.11.0](https://github.com/yschimke/livery/compare/v0.10.0...v0.11.0) (2026-11-13)


### Features

* **capture-cmp:** capture under rc-players' capture Profile instead of rewriting afterwards ([#65](https://github.com/yschimke/livery/issues/65)) ([9ccedd5](https://github.com/yschimke/livery/commit/9ccedd5393a1c9a4967d8c4ee515c7afe6374ea1))

## [0.10.0](https://github.com/yschimke/livery/compare/v0.9.0...v0.10.0) (2026-11-11)


### Features

* **capture:** capture with rc-players' Compose Multiplatform creation API, beside AndroidX's ([#64](https://github.com/yschimke/livery/issues/64)) ([ebdbda2](https://github.com/yschimke/livery/commit/ebdbda2e0ccdd6b41a3e53117683ab00e6d00d1a))
* **gradle:** preview every template in a catalog with renderLiveryPreviews ([#60](https://github.com/yschimke/livery/issues/60)) ([b33df86](https://github.com/yschimke/livery/commit/b33df868fa508d61410a399def63a99b2e7c4f04))
* **render:** also export the preview matrix in compose-preview's shared shape ([#63](https://github.com/yschimke/livery/issues/63)) ([7890f9e](https://github.com/yschimke/livery/commit/7890f9eb2f05f914f862998d6b771b4adc116d76))
* **render:** export the preview matrix as cases any renderer can play ([#62](https://github.com/yschimke/livery/issues/62)) ([30bc87d](https://github.com/yschimke/livery/commit/30bc87d07a9a8d06d9b03d949d861651572c6698))

## [0.9.0](https://github.com/yschimke/livery/compare/v0.8.0...v0.9.0) (2026-11-10)


### Features

* **gradle:** capture a catalog's templates from Kotlin at build time ([#59](https://github.com/yschimke/livery/issues/59)) ([c428c99](https://github.com/yschimke/livery/commit/c428c991c416da8812d46d4a9c225fb2c37810d0))


### Bug Fixes

* draw host-density templates on the platform's widget player ([#57](https://github.com/yschimke/livery/issues/57)) ([b7dd0f2](https://github.com/yschimke/livery/commit/b7dd0f2951041293abc700284747ccb1b026c110))
* **notifications:** wrap notification bodies so Android 17 can nest them ([#53](https://github.com/yschimke/livery/issues/53)) ([226e4fc](https://github.com/yschimke/livery/commit/226e4fc0ccaba49f7a9d96427bc187ee33024605))
* **npm:** publish Livery packages under the yschimke scope ([#58](https://github.com/yschimke/livery/issues/58)) ([3635537](https://github.com/yschimke/livery/commit/3635537626ebdfa2cda7d4566365d0faa9a5be71))

## [0.8.0](https://github.com/yschimke/livery/compare/v0.7.0...v0.8.0) (2026-11-09)


### Features

* **build:** livery-bom, and publish only the modules a release changed ([#51](https://github.com/yschimke/livery/issues/51)) ([14761c1](https://github.com/yschimke/livery/commit/14761c1df9886de0463bd7471b9bea9ab5b951e6))
* **compose:** draw every card on its first frame, splash-screen startup hook, rc-players 2.30 ([#47](https://github.com/yschimke/livery/issues/47)) ([1cab479](https://github.com/yschimke/livery/commit/1cab479d14fb190fd420b1aa2ec85ce8256f5a48))
* **compose:** share one prepared document between every card of a template ([#50](https://github.com/yschimke/livery/issues/50)) ([9b31d7a](https://github.com/yschimke/livery/commit/9b31d7aa98fac968a14eccaae8f30853504a5afe))
* distribute shareable component previews and Dokka embeds ([#48](https://github.com/yschimke/livery/issues/48)) ([db1222f](https://github.com/yschimke/livery/commit/db1222f7fc0ddb146b576956bb5d9de6a59802b2))
* **server:** extract reusable component publication hosting ([#52](https://github.com/yschimke/livery/issues/52)) ([e0ed587](https://github.com/yschimke/livery/commit/e0ed587800f0a92d4355d936f7818b13e594f971))

## [0.7.0](https://github.com/yschimke/livery/compare/v0.6.0...v0.7.0) (2026-11-09)


### Features

* **a2ui:** support contract queries and Compose template forms ([#43](https://github.com/yschimke/livery/issues/43)) ([10cef3a](https://github.com/yschimke/livery/commit/10cef3a6ae6c2958d64d4530a6e05bd804557711))
* **client:** plan a slot from queries, most specific first ([#45](https://github.com/yschimke/livery/issues/45)) ([d3cad67](https://github.com/yschimke/livery/commit/d3cad670c946f933d2ebd24a3da576422faa0634))
* **web:** add an in-page Compose Multiplatform player ([#41](https://github.com/yschimke/livery/issues/41)) ([922ca08](https://github.com/yschimke/livery/commit/922ca0879cc92b6724b082ea0d4bbc1326caec02))
* **web:** add renderer adapters caching optimized Wasm and measured height ([#42](https://github.com/yschimke/livery/issues/42)) ([9578d39](https://github.com/yschimke/livery/commit/9578d3952faa18df1e136220b9db313007bf01a4))
* **web:** add standalone Remote Compose component previews ([#46](https://github.com/yschimke/livery/issues/46)) ([de03ef5](https://github.com/yschimke/livery/commit/de03ef56801d4d1a0d6c4bbb05a614193addf02e))
* **web:** an A2UI template named by sha256, from a trusted catalog or signed by url ([#39](https://github.com/yschimke/livery/issues/39)) ([743b22d](https://github.com/yschimke/livery/commit/743b22d37d2276ee96fd099ae63166a80cf44569))


### Bug Fixes

* preserve catalog retry and trust guarantees during refresh ([#44](https://github.com/yschimke/livery/issues/44)) ([676d988](https://github.com/yschimke/livery/commit/676d9886b879a694ec909c7a49d1f69eb5f6cf53))

## [0.6.0](https://github.com/yschimke/livery/compare/v0.5.0...v0.6.0) (2026-11-08)


### Features

* livery check notes a template that gains a risky feature ([#34](https://github.com/yschimke/livery/issues/34)) ([8eb0d02](https://github.com/yschimke/livery/commit/8eb0d02da2980a16e80aa991574a7a353ecd6963))
* **web:** a surface's createSurface primaryColor colours its Livery templates ([#37](https://github.com/yschimke/livery/issues/37)) ([8423978](https://github.com/yschimke/livery/commit/8423978bb17f0ed7c37529a3b457e79be0b5da79))
* **web:** an A2UI component the page gives no height takes its template's ([#38](https://github.com/yschimke/livery/issues/38)) ([9d5f783](https://github.com/yschimke/livery/commit/9d5f783e3940e35df603619718bad25553422140))
* **web:** events from an A2UI component carry its a2ui:&lt;surface&gt;/&lt;component&gt; decision id ([#36](https://github.com/yschimke/livery/issues/36)) ([af32e4c](https://github.com/yschimke/livery/commit/af32e4c729bc1c799660842cdb6509414cd447a8))

## [0.5.0](https://github.com/yschimke/livery/compare/v0.4.0...v0.5.0) (2026-11-07)


### Features

* @livery/a2ui, Livery components in A2UI's web renderer, over livery-web (Wasm) ([#31](https://github.com/yschimke/livery/issues/31)) ([9b5c1e6](https://github.com/yschimke/livery/commit/9b5c1e6b84d5b2148f01e05d1b450ef4f6d7d1b2))
* livery-a2ui, the contract-to-A2UI projection, pinned by conformance/a2ui.json ([#26](https://github.com/yschimke/livery/issues/26)) ([1b8fc17](https://github.com/yschimke/livery/commit/1b8fc1727edf95c48cf22a2b7eae48814d43779d))
* livery-catalog, the catalog build and checks in common Kotlin ([#27](https://github.com/yschimke/livery/issues/27)) ([4101000](https://github.com/yschimke/livery/commit/4101000afcd788c9f6b235fe477eabab28b7f241))
* livery-mcp-core, the agent tools as a common, transport-free MCP server ([#29](https://github.com/yschimke/livery/issues/29)) ([5f65477](https://github.com/yschimke/livery/commit/5f65477c8e11437059c09b96a286ee106c71fbcf))
* suspend MCP calls, and livery-uibuilder in common Kotlin ([#30](https://github.com/yschimke/livery/issues/30)) ([a5c4e4d](https://github.com/yschimke/livery/commit/a5c4e4d8a39e47c65ed808c1cf645f4473f5457f))
* validate_a2ui and a2ui_component_schema, and an A2UI message validator for agents ([#32](https://github.com/yschimke/livery/issues/32)) ([f492e15](https://github.com/yschimke/livery/commit/f492e1512b804afd2fca06e0f317c91b83f8e0e9))


### Bug Fixes

* a malformed A2UI signature is refused, and a replaced document never plays on ([#24](https://github.com/yschimke/livery/issues/24)) ([dc9c240](https://github.com/yschimke/livery/commit/dc9c240f9ca378efead8d28444b60519cdad8fb5))

## [0.4.0](https://github.com/yschimke/livery/compare/v0.3.0...v0.4.0) (2026-11-07)


### Features

* concise review comments with before/after pictures, kept preview data, and fail on Android 16 widget crashes ([#19](https://github.com/yschimke/livery/issues/19)) ([816f8b5](https://github.com/yschimke/livery/commit/816f8b5c5d93505002fbe4a92b798f11e8a6c5b4))
* Livery contracts as A2UI components, set actions for two-way binding, and a livery-a2ui-compose prototype ([#22](https://github.com/yschimke/livery/issues/22)) ([704712d](https://github.com/yschimke/livery/commit/704712dcff14b7741873123ef798be8856d66acc))
* livery play, a template played as this release of Livery plays it ([#20](https://github.com/yschimke/livery/issues/20)) ([7db8cc5](https://github.com/yschimke/livery/commit/7db8cc5efc8eb4d1a058a0ff2d445f75255f6011))
* risky features for documents: template signatures, an agent-bytes policy, and catalog gating (protocol level 8) ([#23](https://github.com/yschimke/livery/issues/23)) ([7500f34](https://github.com/yschimke/livery/commit/7500f349ae043107cb093c15f63ab6278a1eeb9b))

## [0.3.0](https://github.com/yschimke/livery/compare/v0.2.0...v0.3.0) (2026-11-06)


### Features

* designs that aren't automatic, so a season's design draws only in its season ([#18](https://github.com/yschimke/livery/issues/18)) ([9182b9c](https://github.com/yschimke/livery/commit/9182b9cf01bd540868f3b9560e7c4b2748efd8af))
* repository mode: seasons, a review report for pull requests, and reusable catalog workflows ([#17](https://github.com/yschimke/livery/issues/17)) ([2849894](https://github.com/yschimke/livery/commit/28498945d2434beb64d7a6ffef4d6f706fc2555c))
* secondary screens: interstitials, dialogs, sheets and full screens, one level deep ([#15](https://github.com/yschimke/livery/issues/15)) ([1223f5b](https://github.com/yschimke/livery/commit/1223f5b5ba68c55855efc0fe09c60a157d6d94d1))

## [0.2.0](https://github.com/yschimke/livery/compare/v0.1.1...v0.2.0) (2026-11-06)


### Features

* contract minors, template compatibility checks and livery check ([#11](https://github.com/yschimke/livery/issues/11)) ([2b2c744](https://github.com/yschimke/livery/commit/2b2c744400aa5605fe06eb6e86a26c12cbe0f6fd))

## 0.1.1 (2026-11-05)


### Features

* agent tools, previews, template history, UI Builder source, Maven Central publishing and baked catalogs ([#5](https://github.com/yschimke/livery/issues/5)) ([3892d3d](https://github.com/yschimke/livery/commit/3892d3dbf63cff53fa7a752e15215849ab06aae2))
* Compose Multiplatform and Swift clients, resources, and the protocol spec with signing ([#2](https://github.com/yschimke/livery/issues/2)) ([a80e479](https://github.com/yschimke/livery/commit/a80e47975378410608d0bfc49a7dd1958b4b7a96))
* launcher and Wear widgets, and a documentation site ([#4](https://github.com/yschimke/livery/issues/4)) ([2c7ce0b](https://github.com/yschimke/livery/commit/2c7ce0b8c0bfa212e9693c44a46af0abd4d2284b))
* livery-instantiate, writing a slot's values into templates for widget hosts ([#3](https://github.com/yschimke/livery/issues/3)) ([b02a9f4](https://github.com/yschimke/livery/commit/b02a9f49f873939bf3100f2adfc3a2c51fb42ce3))
* notification bodies from Livery templates, and release-please releases ([#7](https://github.com/yschimke/livery/issues/7)) ([fd58d67](https://github.com/yschimke/livery/commit/fd58d6754a46ffeed58d005acb6d3be66063b503))
* protocol, client core, publisher CLI and sample catalog ([#1](https://github.com/yschimke/livery/issues/1)) ([b89edce](https://github.com/yschimke/livery/commit/b89edce70acf310aef183028edb448f8049f0300))


### Bug Fixes

* publish under ee.schimke.composeai, the namespace Maven Central verified ([#6](https://github.com/yschimke/livery/issues/6)) ([b97c047](https://github.com/yschimke/livery/commit/b97c0470c74f6c31700c80c23e9491158a84fda2))
