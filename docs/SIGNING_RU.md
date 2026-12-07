# Постоянная подпись APK Lampac

## 1. Создать ключ один раз

На компьютере с JDK (команда `keytool` входит в JDK) выполните:

```bash
keytool -genkeypair -v -keystore lampac-release.jks -alias lampac-release -keyalg RSA -keysize 4096 -validity 10000
```

Запомните пароль хранилища и пароль ключа. Для простоты можно задать одинаковые, но используйте надёжный пароль. Не теряйте файл `lampac-release.jks`: все будущие обновления приложения должны подписываться именно этим ключом.

## 2. Добавить секреты в GitHub

Откройте репозиторий **Dmitrixx/Lamppp** → **Settings** → **Secrets and variables** → **Actions** → **New repository secret**.

Создайте четыре секрета:

| Имя секрета | Значение |
|---|---|
| `LAMPAC_KEYSTORE_BASE64` | содержимое файла ключа в Base64 |
| `LAMPAC_KEYSTORE_PASSWORD` | пароль хранилища |
| `LAMPAC_KEY_ALIAS` | `lampac-release` |
| `LAMPAC_KEY_PASSWORD` | пароль ключа |

Получить Base64:

**Windows PowerShell**
```powershell
[Convert]::ToBase64String([IO.File]::ReadAllBytes("lampac-release.jks")) | Set-Clipboard
```
Затем вставьте из буфера обмена в секрет `LAMPAC_KEYSTORE_BASE64`.

**Linux**
```bash
base64 -w 0 lampac-release.jks
```
Скопируйте всю выведенную строку в секрет.

## 3. Собрать APK

После добавления секретов откройте **Actions** → **Android APK** → **Run workflow** → ветка `projector` → **Run workflow**.

В успешном запуске появятся два артефакта:
- `haku-lampac-debug-apk` — отладочная сборка;
- `haku-lampac-signed-release-apk` — постоянная подписанная сборка для установки и обновлений.

Если секреты не добавлены, workflow соберёт только debug APK.

## Важно

- Создайте ключ один раз и храните две резервные копии в безопасных местах.
- Не добавляйте `.jks` в Git и не отправляйте пароли в чат.
- Потеря ключа означает, что обычное обновление уже установленного приложения этой подписью будет невозможно.
- Если на проекторе сейчас установлена debug-сборка из GitHub Actions, новая release-сборка может не обновиться поверх неё: подписи могут отличаться. **Не удаляйте приложение и не очищайте данные**, пока не сохранена папка данных Lampac/PRoot. Сначала проверьте установку; при сообщении о конфликте подписи остановитесь.
