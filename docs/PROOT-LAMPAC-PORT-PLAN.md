# План встроенного Lampac для HAKU K3 Ultra Max

Статус: технический аудит выполнен; перенос runtime ещё не начат.

## Подтверждено на целевом проекторе

- Android 9 / API 28.
- Android userspace: `armeabi-v7a` (32-bit).
- Процесс ADB shell работает как `uid=2000(shell)`; root-доступа нет.
- Установленное приложение Jacket: `app.jacket.mobile`, versionName `3.0.88`, versionCode `113`.
- В процессах наблюдался `proot`; в журнале есть сообщения от `libproot.so` и `TorrServer-linux`.
- Эти данные подтверждают работоспособность PRoot-подхода на устройстве, но не доказывают, что текущая сборка Lampac уже исправна или что все её компоненты совместимы.

## Целевая архитектура Lamppp

1. Android-приложение содержит PRoot engine и нативные библиотеки для ABI устройства.
2. PRoot и loader запускаются из `ApplicationInfo.nativeLibraryDir`. Не скачивать исполняемые файлы в `filesDir`: на Android действует ограничение W^X.
3. Rootfs, конфигурация Lampac и данные хранятся в приватном каталоге приложения. Первый запуск создаёт среду; последующие используют готовую rootfs.
4. Lampac запускается отдельным foreground service по явному действию пользователя. Закрытие WebView не должно останавливать сервер.
5. При открытии UI приложение проверяет локальный health endpoint `http://127.0.0.1:9118`; если сервер уже жив — подключается, не создавая второй процесс.
6. Остановка и перезапуск выполняются через единый владеющий процессом service с защитой от дублирующих команд.
7. Не использовать Termux, root, Docker или сервер на ПК/NAS.

## Совместимость ABI и runtime

Jacket-Android содержит отдельный PRoot engine с ABI `arm64-v8a` и `armeabi-v7a`, host/bootstrap для приватных путей, runtime installer и foreground service. В его документации описаны Debian ARMv7 Trixie (`armhf`) и отдельный Linux ARM .NET runtime.

Для этого проектора должен выбираться именно 32-битный процесс ARMv7. Наличие ARMv8 CPU не делает ARM64-бинарники совместимыми с 32-битным Android userspace.

Совместимость Lampac NextGen, ASP.NET Core Runtime, Node.js, Chromium и нативных библиотек на конкретном HAKU должна проверяться сборкой и запуском на самом устройстве. Успешная работа PRoot/TorrServer не является доказательством совместимости всего стека Lampac.

## Что переносить из Jacket-Android после проверки лицензий

- PRoot engine и его необходимые нативные библиотеки для ARMv7.
- Host/bootstrap: приватные каталоги, ссылки на native executables, ABI detection.
- Runtime installer: загрузка по HTTPS, проверка контрольных сумм, безопасная распаковка, атомарная активация rootfs.
- Foreground service и контроль жизненного цикла процесса.
- Health-check и диагностика запуска.

Не переносить целиком UI, Lampa-клиент, VPN/ByeDPI, плагины и посторонние функции Jacket. Сначала проверить лицензии всех сторонних компонентов и сохранить уведомления/исходные лицензии в Lamppp.

## План этапов

### Этап 1 — PRoot bootstrap
- Проверить лицензии и происхождение PRoot engine.
- Добавить ARMv7 ABI и минимальный тест запуска `id`, `uname -m`, запись в /tmp.
- Собрать debug APK и проверить на HAKU.

### Этап 2 — Linux rootfs
- Подобрать и зафиксировать ARMHF rootfs.
- Установить runtime и проверить архитектуру каждого ELF-файла.
- Сохранять rootfs между перезапусками; не распаковывать повторно без повреждения/смены версии.

### Этап 3 — Lampac service
- Установить Lampac и конфигурацию.
- Запускать как foreground service.
- Добавить health-check, журнал, stop/restart без дублирования процесса.

### Этап 4 — ускорение запуска
- Разделить холодный первый запуск и быстрый повторный.
- Не выполнять apt/dpkg и распаковку при каждом старте.
- Проверять маркер готовности и контрольные суммы только изменившихся артефактов.
- Измерить время PRoot bootstrap, старта .NET и готовности HTTP endpoint.

## Критерии готовности

- APK устанавливается на Android 9 ARMv7.
- PRoot preflight проходит на реальном проекторе без root и Termux.
- Lampac слушает только loopback по умолчанию.
- Повторное открытие UI не запускает второй сервер.
- Закрытие UI не завершает foreground service.
- Повторный запуск после остановки не переустанавливает rootfs.
- В README отдельно указаны результаты реальных тестов и непроверенные ограничения.

## Текущая граница

На этом этапе Lamppp всё ещё является WebView-клиентом. Этот документ фиксирует подтверждённую архитектуру и порядок реализации; он не означает, что PRoot или Lampac уже добавлены в APK.


## Аудит исходного PRoot engine (2026-12-07)

Проверен исходный проект `Dmitrixx/Jacket-Android`, ветка `projector`, и его git submodule `oonid/pr`.

Зафиксированные ревизии:
- PRoot engine source: `oonid/pr` commit `ff60a1204b4b3466e2bc8a2b8cd0a621aef598d1`.
- Lampac source submodule в Jacket: `lampac-nextgen/lampac` commit `7941d27e02d1ddcab242baaae92577fbd6140521`.

### Лицензии PRoot

Файл `LICENSE` в ревизии `oonid/pr` содержит карту:
- `android/` — MIT.
- `src/proot/` — GPL-2.0-or-later.
- `src/pr-cli/` — GPL-3.0-or-later.
- `src/proot-integration-test/` — MIT.
- `libproot.so` собирается из PRoot и talloc; upstream notice указывает GPL-2.0-or-later для PRoot и GPL-3.0 как итоговую лицензию с учётом LGPL-3.0-or-later talloc.
- `libproot-loader.so` — GPL-2.0-or-later.
- `libpr-cli.so` — GPL-3.0-or-later.
- Вендорные каталоги имеют отдельные лицензии; notices и тексты должны сопровождать распространение.

Upstream license map: https://github.com/oonid/pr/blob/ff60a1204b4b3466e2bc8a2b8cd0a621aef598d1/LICENSE

### Что найдено в Jacket

- Отдельный Android library module `:proot-engine`: Kotlin API `ProotHost`, `ProotLauncher`, JNI PTY и CMake.
- Host/bootstrap использует `ApplicationInfo.nativeLibraryDir` для ELF и приватные каталоги приложения для prefix/home/cache.
- Есть ARM32 build script `tools/build-proot-arm32.sh`; он требует Android NDK r27c, Rust target `armv7-linux-androideabi` и специальные патчи для ARMv7/Android 9 loader, TLS и syscall compatibility.
- В зафиксированной ревизии PRoot submodule в дереве найдены готовые JNI-библиотеки ARM64; ARM32 артефакты создаются отдельным build script, а не представлены готовым комплектом в этой ревизии.

### Ограничения текущего Lamppp

- Приложение пока Java-only WebView shell; Kotlin plugin и PRoot library module не подключены.
- Текущий `minSdk 23`; upstream `:proot-engine` объявляет `minSdk 28`. Это соответствует Android 9/API 28 целевого HAKU, но требует поднять минимум приложения либо отдельно сохранить удалённый режим на старых Android.
- Текущий GitHub Actions workflow только запускает `assembleDebug`; он не инициализирует submodules, не устанавливает NDK r27c/Rust и не собирает ARMv7 PRoot.
- Нельзя считать PRoot перенесённым, пока git submodule, Gradle module, ARMv7 native build и runtime preflight не включены в Lamppp и не пройдены на устройстве.

### Следующая реализация

1. Добавить upstream PRoot как зафиксированный git submodule и сохранить LICENSE/vendor notices.
2. Подключить Kotlin Android plugin и отдельный `:proot-engine` module, не копируя Jacket UI.
3. Перенести только минимальные host/bootstrap/command runner и foreground-service lifecycle.
4. Перенести ARM32 build scripts и необходимые патчи с сохранением авторства/лицензий; настроить CI на NDK r27c + Rust.
5. Сначала собрать ARMv7 APK и пройти PRoot preflight на HAKU; только затем добавлять Debian rootfs и Lampac installer.

Статус после аудита: upstream источник и лицензии идентифицированы; код PRoot в Lamppp ещё не интегрирован, ARMv7 APK не собран.
