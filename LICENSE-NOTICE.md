# Лицензионные сведения

Lampac NextGen — отдельный проект `lampac-nextgen/lampac`, лицензия AGPL-3.0. Этот стартовый комплект не содержит копии его исходников и не заявляет авторство на Lampac или Lampa.

Перед публикацией модификаций или распространением бинарных файлов соблюдайте лицензии и уведомления соответствующих проектов. APK в комплекте — минимальная самостоятельная оболочка WebView; это не официальный бинарный файл Lampa.

## PRoot runtime

- Upstream: https://github.com/oonid/pr
- Pinned source commit: `ff60a1204b4b3466e2bc8a2b8cd0a621aef598d1`
- Source is included as the `third_party/oonid-pr` Git submodule.
- This is a multi-license project. The upstream `LICENSE` maps `src/proot/` to GPL-2.0-or-later, `src/pr-cli/` to GPL-3.0-or-later, and the Android engine and build scripts to MIT. Vendor components retain their own licences.
- The build creates separate ARM64 and ARMv7 executables. PRoot and pr-cli are separate native programs; the Android engine is linked as an Android library.
- Full upstream licence texts and vendor notices are retained in the pinned submodule. Review the corresponding GPL source-offer and notice obligations before distributing APKs.

## Bundled Lampac module compatibility source

`android/app/src/main/assets/lampac-patches/TorrServer/ModInit.cs` is a modified compatibility copy of the Lampac NextGen TorrServer module source. It selects TorrServer binaries using the actual .NET process architecture and includes Android ARMv7 handling. It is distributed under AGPL-3.0-or-later; the full license text is included at `android/app/src/main/assets/lampac-patches/LICENSE-AGPL-3.0`. Lampac NextGen and this derived module source remain separate third-party works.
