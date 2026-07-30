# Convertor — публикация релизов / Release guide

[Русский](#русский) · [English](#english)

> Для большинства пользователей всегда прикладывайте и рекомендуйте файл **`Convertor-vX.Y.Z-universal.apk`**.

---

## Русский

### 1. Схема версий

Используйте формат `MAJOR.MINOR.PATCH`:

- `PATCH` — исправления без новых крупных функций: `1.0.0 → 1.0.1`;
- `MINOR` — новые совместимые функции: `1.0.1 → 1.1.0`;
- `MAJOR` — крупная несовместимая переработка: `1.1.0 → 2.0.0`;
- `-alpha.N`, `-beta.N`, `-rc.N` — предварительные сборки.

Примеры:

| Стадия | Tag | Название GitHub Release |
|---|---|---|
| Alpha | `v0.1.0-alpha.1` | `Convertor v0.1.0-alpha.1 — Alpha / Альфа` |
| Beta | `v0.1.0-beta.1` | `Convertor v0.1.0-beta.1 — Public Beta / Публичная бета` |
| Release candidate | `v1.0.0-rc.1` | `Convertor v1.0.0-rc.1 — Release Candidate` |
| Первый стабильный выпуск | `v1.0.0` | `Convertor v1.0.0 — First Public Release / Первый публичный выпуск` |
| Исправления | `v1.0.1` | `Convertor v1.0.1 — Stability Update / Обновление стабильности` |
| Новые функции | `v1.1.0` | `Convertor v1.1.0 — New Features / Новые возможности` |
| Крупное обновление | `v2.0.0` | `Convertor v2.0.0 — Major Update / Крупное обновление` |

Перед каждой публикацией:

1. Измените `versionName` в `app/build.gradle.kts`.
2. Увеличьте `versionCode`. Он не должен повторяться ни в одном выпуске.
3. Tag должен соответствовать `versionName`: версия `1.1.0` → tag `v1.1.0`.
4. Не изменяйте уже опубликованный APK. Любое исправление выпускайте новой версией.

Текущая конфигурация проекта: `versionName = "1.0.0"`, `versionCode = 1`.

### 2. Подготовка APK

Соберите подписанный release:

```powershell
.\gradlew.bat assembleRelease
```

Результаты:

```text
app/build/outputs/apk/release/app-universal-release.apk
app/build/outputs/apk/release/app-arm64-v8a-release.apk
app/build/outputs/apk/release/app-armeabi-v7a-release.apk
app/build/outputs/apk/release/app-x86_64-release.apk
```

Переименуйте перед загрузкой:

```text
Convertor-v1.0.0-universal.apk
Convertor-v1.0.0-arm64-v8a.apk
Convertor-v1.0.0-armeabi-v7a.apk
Convertor-v1.0.0-x86_64.apk
```

Назначение:

| Файл | Назначение |
|---|---|
| **`universal`** | **Главный и рекомендуемый вариант для большинства пользователей** |
| `arm64-v8a` | Большинство современных телефонов; меньше размер |
| `armeabi-v7a` | Старые 32-битные устройства |
| `x86_64` | Эмуляторы Android |

Рассчитайте контрольную сумму:

```powershell
Get-FileHash .\Convertor-v1.0.0-universal.apk -Algorithm SHA256
```

Никогда не загружайте в GitHub:

- `convertor-release.jks`;
- `keystore.properties`;
- пароли или секретные ключи;
- debug APK вместо release APK.

### 3. Создание GitHub Release

1. Откройте репозиторий: <https://github.com/Renamekk/Android-Dokument-Loader>.
2. Справа откройте **Releases**.
3. Нажмите **Draft a new release**.
4. В **Choose a tag** создайте tag, совпадающий с версией, например `v1.0.0`.
5. В качестве target выберите commit, из которого собран APK.
6. Вставьте название и описание из шаблона ниже.
7. Добавьте APK в **Assets**.
8. Сначала сохраните выпуск как draft и ещё раз проверьте файлы.
9. Для непроверенной версии включите **Set as a pre-release**.
10. Для готовой версии включите **Set as latest release** и нажмите **Publish release**.

### 4. Готовое описание текущего `v1.0.0`

Название:

```text
Convertor v1.0.0 — First Public Release / Первый публичный выпуск
```

Описание:

```markdown
## Русский

Первый публичный выпуск Convertor — офлайн-редактора PDF и DOCX со сканером документов для Android.

### Возможности

- единый редактор PDF и DOCX с редактированием логических абзацев;
- создание PDF и DOCX;
- просмотр, поиск, масштабирование и навигация по PDF;
- преобразование PDF ↔ DOCX;
- сканирование камерой и импорт изображений;
- автоматическая обрезка, коррекция перспективы и фильтры;
- автономное распознавание русского и английского текста;
- экспорт в обычный PDF, PDF с поиском или редактируемый DOCX;
- адаптивный интерфейс с цветными векторными иконками;
- полностью локальная работа без отправки документов в интернет.

### Загрузка

**Для большинства телефонов скачивайте `Convertor-v1.0.0-universal.apk` — это рекомендуемая версия.**

- `arm64-v8a` — уменьшенная сборка для большинства современных телефонов;
- `armeabi-v7a` — для старых 32-битных устройств;
- `x86_64` — главным образом для эмуляторов.

После загрузки Android может попросить разрешить установку приложений из браузера или файлового менеджера.

> Перед редактированием важных документов сохраняйте резервную копию. Преобразование PDF со сложной вёрсткой может иметь ограничения.

## English

The first public release of Convertor — an offline PDF and DOCX editor with a document scanner for Android.

### Features

- a shared PDF and DOCX editor with logical paragraph editing;
- PDF and DOCX creation;
- PDF viewing, search, zoom, and page navigation;
- PDF ↔ DOCX conversion;
- camera scanning and gallery import;
- automatic crop, perspective correction, and filters;
- offline Russian and English OCR;
- export to regular PDF, searchable PDF, or editable DOCX;
- adaptive UI with colorful vector icons;
- fully local processing with no document uploads.

### Download

**Download `Convertor-v1.0.0-universal.apk` for most phones — this is the recommended build.**

- `arm64-v8a` — smaller build for most modern phones;
- `armeabi-v7a` — older 32-bit devices;
- `x86_64` — primarily Android emulators.

Android may ask you to allow app installation from your browser or file manager.

> Keep a backup before editing important documents. Complex PDF layouts may have conversion limitations.

### Contacts

- Telegram: https://t.me/ne7ay
- GitHub: https://github.com/Renamekk
```

### 5. Шаблон следующих выпусков

```markdown
## Русский

### Что нового
- ...

### Исправлено
- ...

### Известные ограничения
- ...

### Загрузка
**Для большинства пользователей рекомендуется `Convertor-vX.Y.Z-universal.apk`.**

## English

### What's new
- ...

### Fixed
- ...

### Known limitations
- ...

### Download
**`Convertor-vX.Y.Z-universal.apk` is recommended for most users.**
```

---

## English

### Release checklist

1. Update `versionName` and increment `versionCode` in `app/build.gradle.kts`.
2. Build a signed release with `.\gradlew.bat assembleRelease`.
3. Rename the APK files to include the version.
4. Calculate and record the SHA-256 checksum.
5. Create a matching tag such as `v1.0.0`.
6. Create a draft GitHub Release and attach all APK files.
7. Make **`Convertor-vX.Y.Z-universal.apk`** the recommended download.
8. Mark unverified builds as pre-releases.
9. Never upload the keystore, `keystore.properties`, or passwords.

Version rules:

- patch release: bug fixes, for example `1.0.0 → 1.0.1`;
- minor release: new compatible functionality, for example `1.0.1 → 1.1.0`;
- major release: a major incompatible change, for example `1.1.0 → 2.0.0`;
- use `-alpha.N`, `-beta.N`, or `-rc.N` for preview builds.

The full ready-to-paste bilingual description for `v1.0.0` is provided in the Russian section above.

### Official references

- [GitHub: Managing releases](https://docs.github.com/en/repositories/releasing-projects-on-github/managing-releases-in-a-repository)
- [Android: Build multiple APKs](https://developer.android.com/build/configure-apk-splits)
- [Semantic Versioning 2.0.0](https://semver.org/)
