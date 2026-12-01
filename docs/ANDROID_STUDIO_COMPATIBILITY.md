# Android Studio: совместимость 0.15.14

Общие исходники и ZIP для Android Studio 2025.1.4 (AI-251.27812.49.2514.14217341) и IntelliJ IDEA 2025.3 (IU-253.28294.334). Диапазон дескриптора: 251–253.*. Остальные версии внутри диапазона отдельно не проверялись. Java 21; Codex CLI устанавливается и настраивается отдельно.

## Сборка и проверка

Используйте корень установки IDE, а не launcher `bin/studio`. Путь машины не записывается в конфигурацию проекта:

```bash
JAVA_HOME=/path/to/jdk-21 ./gradlew -PlocalIdePath=/path/to/android-studio test buildPlugin verifyPluginStructure
JAVA_HOME=/path/to/jdk-21 ./gradlew -PlocalIdePath=/path/to/android-studio -PverifyIdePath=/path/to/intellij-idea verifyPlugin
JAVA_HOME=/path/to/jdk-21 ./gradlew -PlocalIdePath=/path/to/android-studio runIde
```

Второй вызов проверяет один и тот же ZIP на обеих IDE. `runIde` запускает отдельную sandbox и не устанавливает плагин в рабочую Studio. Для CI вместо локального пути можно использовать `-PandroidStudioVersion=2025.1.4.8`; при наличии обоих свойств побеждает `localIdePath`. По умолчанию SDK сборки остаётся IDEA 2025.3. Версия compiler-инструментов выбирается Gradle-плагином по целевому SDK.

## Различия платформ

- В 251 внешняя перезагрузка документа определяется по write action `ExternalChangeAction.ExternalDocumentChange`, в 253 — через `ExternalChangeActionUtil`. Адаптер выбирает доступный API один раз; при неизвестном API изменение консервативно считается пользовательским, чтобы не разрешить откат поверх правок.
- JCEF 251 и 253 вызывают разные перегрузки `onRenderProcessTerminated`. Обе переводят ленту на существующий механизм обработки отказа браузера.
- Android API не используются, обязательная зависимость на Android plugin не добавлена. Для чата, файлового контекста и diff Android SDK не требуется. Logcat, ADB, выбор устройства и build variant не реализованы.

## JCEF и Swing

В JBR проверенной локальной Android Studio нет `libcef.so` и `libjcef.so`; `JBCefApp.isSupported()` возвращает `false`. Поэтому в ней используется существующая Swing-лента, включая Markdown и локальные миниатюры. Опциональная браузерная проверка `-PjcefSmoke=true` требует отдельного совместимого JBR с JCEF и на штатном JBR этой Studio не проходит. Это не требует установки браузерных библиотек для обычной работы плагина.

## Ручная приёмка в Studio

После установки ZIP и перезапуска проверить на тестовом Android-проекте:

1. Настройки, открытие чата, модель, отправку, потоковый ответ и остановку Codex.
2. Java/Kotlin/XML и Gradle Kotlin DSL: выделение, актуальный несохранённый документ, ссылки на файл и строку.
3. Вставку изображения, предпросмотр в редакторе и чате; вопросы в режиме планирования с изменением размера окна.
4. Просмотр diff и защиту пользовательских правок при внешнем изменении файла.
5. Доступность чата во время индексации и Gradle Sync, восстановление истории после перезапуска.

Автоматические тесты платформы не заменяют эту ручную приёмку.

## Результаты 26 ноября 2026, Linux

- Полный прогон на Android Studio: 267 тестов, 258 выполнены, 9 пропущены, без ошибок. XML-отчёты: `build/reports/android-studio-full/`.
- Полный контрольный прогон на IntelliJ IDEA: 267 тестов, 258 выполнены, 9 пропущены, без ошибок. XML-отчёты: `build/reports/idea-full/`.
- На финальных исходниках дополнительно прошли 20 тестов отображения чата и 2 теста адаптеров. Опциональный JCEF smoke не прошёл проверку наличия JCEF в штатном JBR Studio; причина описана выше. Отчёты: `build/reports/android-studio-final-ui/`.
- `buildPlugin` и `verifyPluginStructure` на Android Studio: успешно.
- Один ZIP `agty-ai-assistant-0.15.14.zip` проверен Plugin Verifier 1.411 на обеих IDE: Compatible, без ошибок совместимости. На каждой отмечено 25 использований экспериментальных API, в IDEA также одно deprecated API (`Application.hasWriteAction`, используемое только на старой платформе). Отчёты: `build/reports/pluginVerifier/`.
- Интерактивная проверка на Android-проекте, реальные запросы Codex в Studio и запуск GitHub CI в рамках этой локальной проверки не выполнялись.

